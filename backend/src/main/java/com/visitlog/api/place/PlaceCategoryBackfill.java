package com.visitlog.api.place;

import java.math.BigDecimal;
import java.sql.Types;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.place.KakaoPlaceClient.Coordinates;

/**
 * Fills the Kakao category of places linked before categories were stored. Kakao has no lookup by place id,
 * so the place is searched again by its name near its pin and matched by id. A place that is not found
 * (e.g. renamed by the user) is marked checked with an empty code so it is not searched again. A place saved
 * before addresses were stored also gets Kakao's address.
 */
@Service
public class PlaceCategoryBackfill {
    private static final Logger log = LoggerFactory.getLogger(PlaceCategoryBackfill.class);
    private final JdbcClient jdbc;
    private final KakaoPlaceClient kakao;

    public PlaceCategoryBackfill(JdbcClient jdbc, KakaoPlaceClient kakao) {
        this.jdbc = jdbc;
        this.kakao = kakao;
    }

    private record Pending(long id, String name, String providerPlaceId, BigDecimal latitude, BigDecimal longitude) {}

    /** Checks up to {@code limit} places; returns how many were checked. Stops at the first provider error. */
    public int fillBatch(int limit) {
        if (!kakao.enabled()) {
            return 0;
        }
        var pending = jdbc.sql("""
                SELECT id, name, provider_place_id, latitude, longitude FROM place
                WHERE provider = 'KAKAO' AND category_code IS NULL ORDER BY id LIMIT :limit
                """).param("limit", limit)
                .query((rs, n) -> new Pending(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getBigDecimal(4), rs.getBigDecimal(5)))
                .list();
        int checked = 0;
        for (Pending place : pending) {
            Coordinates center = place.latitude() == null || place.longitude() == null ? null
                    : new Coordinates(place.latitude().doubleValue(), place.longitude().doubleValue());
            KakaoPlaceClient.Candidate match;
            try {
                match = kakao.keyword(place.name(), center).stream()
                        .filter(candidate -> place.providerPlaceId().equals(candidate.providerPlaceId()))
                        .findFirst().orElse(null);
            } catch (ApiException unavailable) {
                // Try again on the next run. No place details in the log.
                log.warn("Place category backfill paused after a provider error.");
                break;
            }
            jdbc.sql("""
                    UPDATE place SET category_code = :code, category_name = :category,
                        address = COALESCE(address, :address) WHERE id = :id
                    """)
                    .param("code", match == null || match.categoryCode() == null ? "" : match.categoryCode())
                    .param("category", match == null ? null : PlaceService.category(match.category()), Types.VARCHAR)
                    .param("address", match == null ? null : PlaceService.address(match.address()), Types.VARCHAR)
                    .param("id", place.id()).update();
            checked++;
        }
        return checked;
    }
}
