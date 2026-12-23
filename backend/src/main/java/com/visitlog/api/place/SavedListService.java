package com.visitlog.api.place;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.Db;
import com.visitlog.api.common.Inputs;

/** Saved lists (찜 폴더). Lists and places of other users answer 404. */
@Service
public class SavedListService {
    static final Set<String> COLORS = Set.of("red", "orange", "yellow", "green", "blue", "purple", "pink", "gray");
    private static final int NAME_MAX = 30;
    private static final int LIST_LIMIT = 50;

    private final JdbcClient jdbc;
    private final PlaceService places;

    public SavedListService(JdbcClient jdbc, PlaceService places) {
        this.jdbc = jdbc;
        this.places = places;
    }

    public record SavedList(long id, String name, String color, int placeCount) {}

    public record ListRequest(String name, String color) {}

    public record SavedPlace(PlaceDto place, List<Long> listIds, LocalDateTime savedAt) {}

    public record PlaceDetail(PlaceDto place, List<Long> listIds) {}

    public record MembershipRequest(List<Long> listIds) {}

    public List<SavedList> lists(CurrentUser user) {
        return jdbc.sql("""
                SELECT l.id, l.name, l.color, COUNT(lp.place_id) AS place_count
                FROM saved_list l LEFT JOIN saved_list_place lp ON lp.list_id = l.id
                WHERE l.user_id = :u GROUP BY l.id, l.name, l.color ORDER BY l.id
                """).param("u", user.id())
                .query((rs, n) -> new SavedList(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4)))
                .list();
    }

    @Transactional
    public SavedList create(CurrentUser user, ListRequest request) {
        String name = name(request);
        String color = color(request);
        // Lock the user's row so two creates cannot both pass the limit.
        jdbc.sql("SELECT id FROM app_user WHERE id = :u FOR UPDATE").param("u", user.id()).query(Long.class).optional();
        long count = jdbc.sql("SELECT COUNT(*) FROM saved_list WHERE user_id = :u").param("u", user.id())
                .query(Long.class).single();
        if (count >= LIST_LIMIT) {
            throw ApiException.validation("폴더는 " + LIST_LIMIT + "개까지 만들 수 있어요.");
        }
        long id = Db.insert(jdbc.sql("""
                INSERT INTO saved_list (user_id, name, color, created_at) VALUES (:u, :name, :color, :now)
                """).param("u", user.id()).param("name", name).param("color", color).param("now", Inputs.nowUtc()));
        return new SavedList(id, name, color, 0);
    }

    @Transactional
    public SavedList update(CurrentUser user, long listId, ListRequest request) {
        String name = name(request);
        String color = color(request);
        int updated = jdbc.sql("UPDATE saved_list SET name = :name, color = :color WHERE id = :id AND user_id = :u")
                .param("name", name).param("color", color).param("id", listId).param("u", user.id()).update();
        if (updated == 0) {
            throw ApiException.notFound();
        }
        return lists(user).stream().filter(list -> list.id() == listId).findFirst().orElseThrow(ApiException::notFound);
    }

    @Transactional
    public void delete(CurrentUser user, long listId) {
        requireOwnedList(user, listId);
        jdbc.sql("DELETE FROM saved_list_place WHERE list_id = :id").param("id", listId).update();
        jdbc.sql("DELETE FROM saved_list WHERE id = :id AND user_id = :u").param("id", listId).param("u", user.id()).update();
    }

    /** Every place in any of the user's lists, most recently saved first. */
    public List<SavedPlace> savedPlaces(CurrentUser user) {
        record Row(long placeId, long listId, LocalDateTime savedAt) {}
        List<Row> rows = jdbc.sql("""
                SELECT lp.place_id, lp.list_id, lp.created_at FROM saved_list_place lp
                JOIN saved_list l ON l.id = lp.list_id
                WHERE l.user_id = :u ORDER BY lp.created_at DESC, lp.place_id, lp.list_id
                """).param("u", user.id())
                .query((rs, n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDateTime.class)))
                .list();
        Map<Long, List<Long>> listIds = new LinkedHashMap<>();
        Map<Long, LocalDateTime> savedAt = new LinkedHashMap<>();
        for (Row row : rows) {
            listIds.computeIfAbsent(row.placeId(), id -> new ArrayList<>()).add(row.listId());
            savedAt.putIfAbsent(row.placeId(), row.savedAt());
        }
        Map<Long, PlaceDto> found = places.findOwned(user.id(), listIds.keySet());
        List<SavedPlace> result = new ArrayList<>();
        listIds.forEach((placeId, ids) -> {
            PlaceDto place = found.get(placeId);
            if (place != null) {
                result.add(new SavedPlace(place, ids.stream().sorted().toList(), savedAt.get(placeId)));
            }
        });
        return result;
    }

    public PlaceDetail place(CurrentUser user, long placeId) {
        return new PlaceDetail(places.requireOwned(user.id(), placeId), listIdsOf(user, placeId));
    }

    /** Replaces the lists holding the place. Saving a place also shows it in the user's places again. */
    @Transactional
    public PlaceDetail setLists(CurrentUser user, long placeId, MembershipRequest request) {
        PlaceDto place = places.requireOwned(user.id(), placeId);
        if (request == null || request.listIds() == null) {
            throw ApiException.validation("listIds가 필요합니다.");
        }
        Set<Long> wanted = new HashSet<>(request.listIds());
        if (wanted.contains(null)) {
            throw ApiException.validation("listIds를 확인해 주세요.");
        }
        if (!wanted.isEmpty()) {
            long owned = jdbc.sql("SELECT COUNT(*) FROM saved_list WHERE user_id = :u AND id IN (:ids)")
                    .param("u", user.id()).param("ids", wanted).query(Long.class).single();
            if (owned != wanted.size()) {
                throw ApiException.notFound();
            }
        }
        Set<Long> current = new HashSet<>(listIdsOf(user, placeId));
        for (Long listId : current) {
            if (!wanted.contains(listId)) {
                jdbc.sql("DELETE FROM saved_list_place WHERE list_id = :l AND place_id = :p")
                        .param("l", listId).param("p", placeId).update();
            }
        }
        for (Long listId : wanted) {
            if (!current.contains(listId)) {
                // Idempotent against a concurrent request that added the same entry.
                jdbc.sql("""
                        INSERT INTO saved_list_place (list_id, place_id, created_at)
                        SELECT :l, :p, :now FROM app_user WHERE id = :u AND NOT EXISTS (
                            SELECT 1 FROM saved_list_place WHERE list_id = :l AND place_id = :p)
                        """).param("l", listId).param("p", placeId).param("u", user.id())
                        .param("now", Inputs.nowUtc()).update();
            }
        }
        if (!wanted.isEmpty()) {
            jdbc.sql("UPDATE place SET saved = TRUE WHERE id = :id AND user_id = :u")
                    .param("id", placeId).param("u", user.id()).update();
        }
        return new PlaceDetail(place, listIdsOf(user, placeId));
    }

    private List<Long> listIdsOf(CurrentUser user, long placeId) {
        return jdbc.sql("""
                SELECT lp.list_id FROM saved_list_place lp JOIN saved_list l ON l.id = lp.list_id
                WHERE l.user_id = :u AND lp.place_id = :p ORDER BY lp.list_id
                """).param("u", user.id()).param("p", placeId).query(Long.class).list();
    }

    private void requireOwnedList(CurrentUser user, long listId) {
        jdbc.sql("SELECT id FROM saved_list WHERE id = :id AND user_id = :u").param("id", listId).param("u", user.id())
                .query(Long.class).optional().orElseThrow(ApiException::notFound);
    }

    private static String name(ListRequest request) {
        if (request == null) {
            throw ApiException.validation("요청 본문이 필요합니다.");
        }
        String name = Inputs.optionalText(request.name(), NAME_MAX, "name");
        if (name == null) {
            throw ApiException.validation("폴더 이름은 1~" + NAME_MAX + "자여야 해요.");
        }
        return name;
    }

    private static String color(ListRequest request) {
        if (request.color() == null || !COLORS.contains(request.color())) {
            throw ApiException.validation("폴더 색을 골라 주세요.");
        }
        return request.color();
    }
}
