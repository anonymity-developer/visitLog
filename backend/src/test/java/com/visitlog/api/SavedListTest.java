package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class SavedListTest extends ApiTestSupport {

    private ResultActions putJson(long userId, String path, Object body) throws Exception {
        return mvc.perform(as(userId, put(path).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body))));
    }

    private long createList(long userId, String name, String color) throws Exception {
        return json(postJson(userId, "/api/v1/lists", Map.of("name", name, "color", color))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    @Test
    void savesPlacesIntoListsAndKeepsPlacesWhenAListIsDeleted() throws Exception {
        long place = createPlace(USER_A, "가고 싶은 카페", 37.5, 127.0).path("id").asLong();
        long wish = createList(USER_A, "가고 싶은 곳", "red");
        long date = createList(USER_A, "데이트", "blue");

        var saved = json(putJson(USER_A, "/api/v1/places/" + place + "/lists", Map.of("listIds", List.of(wish, date)))
                .andExpect(status().isOk()));
        assertThat(longs(saved.path("listIds"))).containsExactly(wish, date);

        var lists = json(getAs(USER_A, "/api/v1/lists").andExpect(status().isOk()));
        lists.forEach(list -> {
            if (list.path("id").asLong() == wish) assertThat(list.path("placeCount").asInt()).isEqualTo(1);
        });
        assertThat(savedPlaceIds()).contains(place);

        // Same request twice is idempotent; then one list is dropped.
        putJson(USER_A, "/api/v1/places/" + place + "/lists", Map.of("listIds", List.of(wish, date))).andExpect(status().isOk());
        var single = json(putJson(USER_A, "/api/v1/places/" + place + "/lists", Map.of("listIds", List.of(date)))
                .andExpect(status().isOk()));
        assertThat(single.path("listIds").get(0).asLong()).isEqualTo(date);
        assertThat(single.path("listIds").size()).isEqualTo(1);

        mvc.perform(as(USER_A, delete("/api/v1/lists/" + date))).andExpect(status().isNoContent());
        assertThat(savedPlaceIds()).doesNotContain(place);
        var detail = json(getAs(USER_A, "/api/v1/places/" + place).andExpect(status().isOk()));
        assertThat(detail.at("/place/name").asText()).isEqualTo("가고 싶은 카페");
        assertThat(detail.path("listIds").size()).isZero();
    }

    @Test
    void listsAndPlacesOfOtherUsersAnswerNotFound() throws Exception {
        long placeA = createPlace(USER_A, "A의 장소", null, null).path("id").asLong();
        long listA = createList(USER_A, "A 폴더", "green");
        long listB = createList(USER_B, "B 폴더", "pink");

        getAs(USER_B, "/api/v1/places/" + placeA).andExpect(status().isNotFound());
        putJson(USER_B, "/api/v1/places/" + placeA + "/lists", Map.of("listIds", List.of(listB))).andExpect(status().isNotFound());
        putJson(USER_A, "/api/v1/places/" + placeA + "/lists", Map.of("listIds", List.of(listB))).andExpect(status().isNotFound());
        patchJson(USER_B, "/api/v1/lists/" + listA, Map.of("name", "남의 폴더", "color", "red")).andExpect(status().isNotFound());
        mvc.perform(as(USER_B, delete("/api/v1/lists/" + listA))).andExpect(status().isNotFound());
        assertThat(json(getAs(USER_B, "/api/v1/lists").andExpect(status().isOk())).findValuesAsText("name"))
                .doesNotContain("A 폴더");
    }

    @Test
    void validatesNameAndColor() throws Exception {
        postJson(USER_A, "/api/v1/lists", Map.of("name", " ", "color", "red")).andExpect(status().isBadRequest());
        postJson(USER_A, "/api/v1/lists", Map.of("name", "가".repeat(31), "color", "red")).andExpect(status().isBadRequest());
        postJson(USER_A, "/api/v1/lists", Map.of("name", "폴더", "color", "#ff0000")).andExpect(status().isBadRequest());
        long list = createList(USER_A, "이름", "gray");
        var renamed = json(patchJson(USER_A, "/api/v1/lists/" + list, Map.of("name", "새 이름", "color", "yellow"))
                .andExpect(status().isOk()));
        assertThat(renamed.path("name").asText()).isEqualTo("새 이름");
        assertThat(renamed.path("color").asText()).isEqualTo("yellow");
    }

    private static List<Long> longs(com.fasterxml.jackson.databind.JsonNode array) {
        var result = new java.util.ArrayList<Long>();
        array.forEach(node -> result.add(node.asLong()));
        return result;
    }

    private List<Long> savedPlaceIds() throws Exception {
        var result = new java.util.ArrayList<Long>();
        json(getAs(USER_A, "/api/v1/lists/places").andExpect(status().isOk()))
                .forEach(saved -> result.add(saved.at("/place/id").asLong()));
        return result;
    }
}
