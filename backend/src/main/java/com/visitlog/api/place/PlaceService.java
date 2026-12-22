package com.visitlog.api.place;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.Db;
import com.visitlog.api.common.Inputs;

@Service
public class PlaceService {

    private static final int NAME_MAX = 100;

    private final JdbcClient jdbc;

    public PlaceService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<PlaceDto> list(CurrentUser user) {
        return jdbc.sql("SELECT id, name, latitude, longitude, provider, provider_place_id FROM place WHERE user_id = :u ORDER BY name, id")
                .param("u", user.id())
                .query((rs, n) -> PlaceDto.mapLinked(rs))
                .list();
    }

    public PlaceDto create(CurrentUser user, CreatePlaceRequest request) {
        return insert(user, request, null);
    }

    PlaceDto createLinked(CurrentUser user, CreatePlaceRequest request, String providerPlaceId) {
        try {
            return insert(user, request, providerPlaceId);
        } catch (DuplicateKeyException race) {
            // Already linked: keep its name and any coordinates, but fill coordinates that were never set.
            BigDecimal[] coordinates = coordinates(request);
            if (coordinates[0] != null) {
                jdbc.sql("""
                        UPDATE place SET latitude = :lat, longitude = :lng
                        WHERE user_id = :u AND provider = 'KAKAO' AND provider_place_id = :providerId
                          AND latitude IS NULL AND longitude IS NULL
                        """).param("lat", coordinates[0], Types.DECIMAL).param("lng", coordinates[1], Types.DECIMAL)
                        .param("u", user.id()).param("providerId", providerPlaceId).update();
            }
            return jdbc.sql("""
                    SELECT id, name, latitude, longitude, provider, provider_place_id FROM place
                    WHERE user_id = :u AND provider = 'KAKAO' AND provider_place_id = :providerId
                    """).param("u", user.id()).param("providerId", providerPlaceId)
                    .query((rs, n) -> PlaceDto.mapLinked(rs)).optional().orElseThrow(() -> race);
        }
    }

    private PlaceDto insert(CurrentUser user, CreatePlaceRequest request, String providerPlaceId) {
        if (request == null) {
            throw ApiException.validation("요청 본문이 필요합니다.");
        }
        String name = Inputs.optionalText(request.name(), NAME_MAX, "name");
        if (name == null) {
            throw ApiException.validation("name은 1~100자여야 합니다.");
        }
        BigDecimal[] coordinates = coordinates(request);
        BigDecimal latValue = coordinates[0];
        BigDecimal lngValue = coordinates[1];
        long id = Db.insert(jdbc.sql("""
                        INSERT INTO place (user_id, name, latitude, longitude, provider, provider_place_id, created_at)
                        VALUES (:u, :name, :lat, :lng, :provider, :providerId, :now)
                        """)
                .param("u", user.id())
                .param("name", name)
                .param("lat", latValue, Types.DECIMAL)
                .param("lng", lngValue, Types.DECIMAL)
                .param("provider", providerPlaceId == null ? null : "KAKAO", Types.VARCHAR)
                .param("providerId", providerPlaceId, Types.VARCHAR)
                .param("now", Inputs.nowUtc()));
        return new PlaceDto(id, name,
                latValue == null ? null : latValue.doubleValue(),
                lngValue == null ? null : lngValue.doubleValue(), KakaoPlaceClient.providerUrl(providerPlaceId));
    }

    /** Validated {latitude, longitude} rounded to 6 places, or {null, null}. */
    private static BigDecimal[] coordinates(CreatePlaceRequest request) {
        if (request == null) {
            throw ApiException.validation("요청 본문이 필요합니다.");
        }
        Double lat = request.latitude();
        Double lng = request.longitude();
        if ((lat == null) != (lng == null)) {
            throw ApiException.validation("latitude와 longitude는 둘 다 있거나 둘 다 비어 있어야 합니다.");
        }
        if (lat == null) {
            return new BigDecimal[] {null, null};
        }
        if (!Double.isFinite(lat) || lat < -90 || lat > 90) {
            throw ApiException.validation("latitude는 -90~90 범위여야 합니다.");
        }
        if (!Double.isFinite(lng) || lng < -180 || lng > 180) {
            throw ApiException.validation("longitude는 -180~180 범위여야 합니다.");
        }
        return new BigDecimal[] {BigDecimal.valueOf(lat).setScale(6, RoundingMode.HALF_UP),
                BigDecimal.valueOf(lng).setScale(6, RoundingMode.HALF_UP)};
    }

    /** Throws 404 unless the place exists and belongs to the user. */
    public PlaceDto requireOwned(long userId, long placeId) {
        return jdbc.sql("SELECT id, name, latitude, longitude, provider, provider_place_id FROM place WHERE id = :id AND user_id = :u")
                .param("id", placeId)
                .param("u", userId)
                .query((rs, n) -> PlaceDto.mapLinked(rs))
                .optional()
                .orElseThrow(ApiException::notFound);
    }

    /** Owned places by id; ids of other users are silently absent. */
    public Map<Long, PlaceDto> findOwned(long userId, Collection<Long> placeIds) {
        Map<Long, PlaceDto> result = new HashMap<>();
        if (placeIds.isEmpty()) {
            return result;
        }
        jdbc.sql("SELECT id, name, latitude, longitude, provider, provider_place_id FROM place WHERE user_id = :u AND id IN (:ids)")
                .param("u", userId)
                .param("ids", placeIds)
                .query((rs, n) -> PlaceDto.mapLinked(rs))
                .list()
                .forEach(place -> result.put(place.id(), place));
        return result;
    }
}
