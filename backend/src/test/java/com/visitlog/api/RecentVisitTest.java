package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

class RecentVisitTest extends ApiTestSupport {

    @Test
    void showsNewestDatedVisitsAndOnlyCoversOwnedByTheUser() throws Exception {
        JsonNode earlier = confirmedVisit(USER_A, "recent-old", 1, "2026-05-01", "23:00", null);
        JsonNode timeless = confirmedVisit(USER_A, "recent-no-time", 1, "2026-05-02", null, null);
        JsonNode latest = confirmedVisit(USER_A, "recent-new", 2, "2026-05-02", "09:00", null);
        confirmedVisit(USER_A, "recent-no-date", 1, null, null, null);
        confirmedVisit(USER_B, "recent-other", 1, "2026-05-03", "09:00", null);

        JsonNode recent = json(getAs(USER_A, "/api/v1/visits/recent").andExpect(status().isOk()));
        assertThat(ids(recent)).containsExactly(latest.get("id").asLong(), timeless.get("id").asLong(),
                earlier.get("id").asLong());
        assertThat(recent.get(0).get("coverThumbnailUrl").asText())
                .isEqualTo(latest.get("photos").get(0).get("thumbnailUrl").asText());
        assertThat(json(getAs(USER_A, "/api/v1/visits/recent?limit=1").andExpect(status().isOk()))).hasSize(1);
        getAs(USER_A, "/api/v1/visits/recent?limit=9").andExpect(status().isBadRequest());
    }
}
