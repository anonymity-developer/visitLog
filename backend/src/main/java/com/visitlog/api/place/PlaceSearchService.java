package com.visitlog.api.place;

import java.util.Comparator;
import java.util.LinkedHashMap;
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
            case "suggest" -> List.of(); // Filled below together with the user's own nearby places.
            case "nearby" -> {
                if (base == null) throw ApiException.validation("촬영 위치가 없어요. 장소 이름이나 주소로 찾아 주세요.");
                String code = category == null ? null : CATEGORIES.get(category);
                if (code == null) throw ApiException.validation("장소 종류를 골라 주세요.");
                yield kakao.nearby(code, base);
            }
            default -> throw ApiException.validation("장소 검색 방식을 확인해 주세요.");
        };
        if ("suggest".equals(mode)) {
            if (base == null) {
                return new SearchResult(List.of(), null, List.of());
            }
            List<NearbyPlace> mine = mySavedPlacesNear(user.id(), base);
            // A Kakao place the user already saved is offered once, as their own place.
            java.util.Set<String> savedUrls = mine.stream().map(n -> n.place().providerUrl())
                    .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
            List<Candidate> kakaoItems = suggestions(base).stream()
                    .filter(c -> c.providerUrl() == null || !savedUrls.contains(c.providerUrl())).toList();
            return new SearchResult(kakaoItems, base, mine);
        }
        return new SearchResult(items, base, null);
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

    /** Nearby places a draft photo was probably taken at: the closest of these Kakao groups, within the radius. */
    static final List<String> SUGGEST_GROUPS = List.of("FD6", "CE7", "AT4", "CT1", "AC5", "SW8", "AD5");
    static final int MINE_LIMIT = 3;
    static final int SUGGEST_RADIUS_METERS = 300;
    static final int SUGGEST_LIMIT = 5;
    private static final long SUGGEST_TTL_MILLIS = 10 * 60 * 1000L;

    private record CachedSuggestions(List<Candidate> items, long expiresAt) {
    }

    private final Map<String, CachedSuggestions> suggestionCache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CachedSuggestions> eldest) {
            return size() > 200;
        }
    };

    /**
     * The {@link #SUGGEST_LIMIT} closest restaurants, cafes, attractions and cultural places within
     * {@link #SUGGEST_RADIUS_METERS} of the photo. One Kakao call per group; answers are cached for ten minutes per
     * ~10m cell, so showing a draft again and importing a suggestion (which repeats the search) do not call again.
     * A failed group is skipped rather than failing the suggestions.
     */
    private List<Candidate> suggestions(Coordinates base) {
        String key = String.format(java.util.Locale.ROOT, "%.4f,%.4f", base.latitude(), base.longitude());
        long now = System.currentTimeMillis();
        synchronized (suggestionCache) {
            CachedSuggestions hit = suggestionCache.get(key);
            if (hit != null && hit.expiresAt() > now) {
                return hit.items();
            }
        }
        Map<String, Candidate> byId = new LinkedHashMap<>();
        ApiException failure = null;
        for (String group : SUGGEST_GROUPS) {
            try {
                for (Candidate candidate : kakao.nearby(group, base)) {
                    if (candidate.providerPlaceId() != null && candidate.distanceMeters() != null
                            && candidate.distanceMeters() <= SUGGEST_RADIUS_METERS) {
                        byId.putIfAbsent(candidate.providerPlaceId(), candidate);
                    }
                }
            } catch (ApiException e) {
                if ("PLACE_SEARCH_DISABLED".equals(e.code())) {
                    throw e;
                }
                failure = e;
            }
        }
        if (byId.isEmpty() && failure != null) {
            throw failure; // Every group failed: let the caller show the error instead of "nothing nearby".
        }
        List<Candidate> items = byId.values().stream()
                .sorted(Comparator.comparingInt(Candidate::distanceMeters))
                .limit(SUGGEST_LIMIT)
                .toList();
        synchronized (suggestionCache) {
            suggestionCache.put(key, new CachedSuggestions(items, now + SUGGEST_TTL_MILLIS));
        }
        return items;
    }

    /**
     * The user's saved places (not temporary photo pins) within {@link #SUGGEST_RADIUS_METERS} of the photo, closest
     * first. People often go back to places they recorded, and some places have no Kakao category group, so a
     * category search cannot find them (for example "교육,학문 > 교육단체").
     */
    private List<NearbyPlace> mySavedPlacesNear(long userId, Coordinates base) {
        return jdbc.sql("SELECT " + PlaceDto.COLUMNS
                        + " FROM place WHERE user_id = :u AND saved = TRUE AND latitude IS NOT NULL AND longitude IS NOT NULL")
                .param("u", userId)
                .query((rs, n) -> PlaceDto.mapLinked(rs)).list().stream()
                .map(place -> new NearbyPlace(place, (int) Math.round(meters(base, place.latitude(), place.longitude()))))
                .filter(n -> n.distanceMeters() <= SUGGEST_RADIUS_METERS)
                .sorted(Comparator.comparingInt(NearbyPlace::distanceMeters))
                .limit(MINE_LIMIT)
                .toList();
    }

    /** Great-circle distance in meters (haversine). */
    static double meters(Coordinates a, double latitude, double longitude) {
        double dLat = Math.toRadians(latitude - a.latitude());
        double dLon = Math.toRadians(longitude - a.longitude());
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(a.latitude()))
                * Math.cos(Math.toRadians(latitude)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * 6_371_000 * Math.asin(Math.min(1, Math.sqrt(h)));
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

    /** {@code mine} is set only for {@code mode=suggest}: the user's saved places near the photo. */
    record SearchResult(List<Candidate> items, Coordinates center, List<NearbyPlace> mine) {}

    record NearbyPlace(PlaceDto place, int distanceMeters) {}

    record ImportRequest(String providerPlaceId, String mode, String q, Long draftId, boolean wide, String category,
                         String name, Double latitude, Double longitude) {}
}
