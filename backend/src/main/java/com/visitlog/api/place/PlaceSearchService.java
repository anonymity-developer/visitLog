package com.visitlog.api.place;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.Inputs;
import com.visitlog.api.place.KakaoPlaceClient.Candidate;
import com.visitlog.api.place.KakaoPlaceClient.Coordinates;

@Service
public class PlaceSearchService {
    private static final Map<String, String> CATEGORIES = Map.of(
            "food", "FD6", "cafe", "CE7", "tourism", "AT4", "culture", "CT1");
    private final JdbcClient jdbc;
    private final KakaoPlaceClient kakao;
    private final PlaceService places;

    public PlaceSearchService(JdbcClient jdbc, KakaoPlaceClient kakao, PlaceService places) {
        this.jdbc = jdbc;
        this.kakao = kakao;
        this.places = places;
    }

    SearchResult search(CurrentUser user, String mode, String query, Long draftId, boolean wide, String category) {
        Coordinates base = draftId == null ? null : photoLocation(user.id(), draftId);
        Coordinates center = wide ? null : base;
        List<Candidate> items = switch (mode) {
            case "keyword" -> kakao.keyword(requiredQuery(query), center);
            case "address" -> kakao.address(requiredQuery(query));
            case "nearby" -> {
                if (base == null) throw ApiException.validation("촬영 위치가 없어요. 장소 이름이나 주소로 찾아 주세요.");
                String code = category == null ? null : CATEGORIES.get(category);
                if (code == null) throw ApiException.validation("장소 종류를 골라 주세요.");
                yield kakao.nearby(code, base);
            }
            default -> throw ApiException.validation("장소 검색 방식을 확인해 주세요.");
        };
        return new SearchResult(items, base);
    }

    PlaceDto importPlace(CurrentUser user, ImportRequest request) {
        if (request == null || request.mode() == null || KakaoPlaceClient.providerUrl(request.providerPlaceId()) == null) {
            throw ApiException.validation("선택한 장소 정보를 확인해 주세요.");
        }
        Candidate chosen = search(user, request.mode(), request.q(), request.draftId(), request.wide(),
                request.category()).items().stream()
                .filter(candidate -> request.providerPlaceId().equals(candidate.providerPlaceId()))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "PLACE_RESULT_CHANGED",
                        "검색 결과가 달라졌어요. 다시 골라 주세요.", null));
        return places.createLinked(user, new CreatePlaceRequest(request.name(), request.latitude(), request.longitude(),
                chosen.address()), request.providerPlaceId(), chosen.categoryCode(), chosen.category());
    }

    private Coordinates photoLocation(long userId, long draftId) {
        jdbc.sql("SELECT id FROM visit_draft WHERE id = :id AND user_id = :u")
                .param("id", draftId).param("u", userId).query(Long.class).optional().orElseThrow(ApiException::notFound);
        return jdbc.sql("""
                SELECT p.latitude, p.longitude FROM draft_photo dp JOIN photo p ON p.id = dp.photo_id
                WHERE dp.draft_id = :id AND p.user_id = :u AND p.latitude IS NOT NULL AND p.longitude IS NOT NULL
                ORDER BY dp.display_order, p.id LIMIT 1
                """).param("id", draftId).param("u", userId)
                .query((rs, n) -> new Coordinates(rs.getDouble("latitude"), rs.getDouble("longitude")))
                .optional().orElse(null);
    }

    private static String requiredQuery(String query) {
        String normalized = Inputs.optionalText(query, 100, "q");
        if (normalized == null) throw ApiException.validation("검색어를 입력해 주세요.");
        return normalized;
    }

    record SearchResult(List<Candidate> items, Coordinates center) {}

    record ImportRequest(String providerPlaceId, String mode, String q, Long draftId, boolean wide, String category,
                         String name, Double latitude, Double longitude) {}
}
