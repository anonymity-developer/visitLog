package com.visitlog.api.ratings;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class GoogleRatingsTest {
    @Test
    void onlyUsesAnUnambiguousNearbyBusinessName() throws Exception {
        var place = new GoogleRatingsController.OwnedPlace("샘플 카페", 37.5, 127.0);
        var json = new ObjectMapper();
        var result = json.readTree("""
                {"places":[{"id":"sample","displayName":{"text":"샘플카페"},
                "location":{"latitude":37.5001,"longitude":127.0001},"rating":4.4,"userRatingCount":21}]}
                """);
        assertThat(GoogleRatingsController.uniqueMatch(place, result)).hasValueSatisfying(rating -> {
            assertThat(rating.rating()).isEqualTo(4.4);
            assertThat(rating.count()).isEqualTo(21);
        });
        assertThat(GoogleRatingsController.uniqueMatch(new GoogleRatingsController.OwnedPlace(
                "샘플 카페", 37.7, 127.0), result)).isEmpty();
        var candidates = (com.fasterxml.jackson.databind.node.ArrayNode) result.path("places");
        candidates.add(candidates.get(0).deepCopy());
        assertThat(GoogleRatingsController.uniqueMatch(place, result)).isEmpty();
    }
}
