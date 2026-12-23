package com.visitlog.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.visitlog.api.analysis.AnalysisJobs;
import com.visitlog.api.analysis.AnalysisProcessor;

/** Shared MockMvc helpers. All images are synthetic and generated in memory. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class ApiTestSupport {

    protected static final long USER_A = 1L;
    protected static final long USER_B = 2L;

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected ObjectMapper objectMapper;
    @Autowired
    protected JdbcClient jdbc;
    @Autowired
    protected AnalysisJobs analysisJobs;
    @Autowired
    protected AnalysisProcessor analysisProcessor;

    @BeforeEach
    void cleanDatabase() {
        for (String table : List.of("user_session", "search_interpretation", "visit_search_tag", "visit_search_doc", "visit_tagging", "visit_photo", "visit", "draft_photo", "visit_draft", "photo", "place",
                "analysis_job", "upload_batch")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
    }

    // ------------------------------------------------------------- images

    protected static byte[] jpeg(int width, int height, Color color) {
        return encode(width, height, color, "jpg", BufferedImage.TYPE_INT_RGB);
    }

    protected static byte[] png(int width, int height, Color color) {
        return encode(width, height, color, "png", BufferedImage.TYPE_INT_ARGB);
    }

    private static byte[] encode(int width, int height, Color color, String format, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D g = image.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, width, height);
        g.setColor(Color.BLACK);
        g.drawLine(0, 0, width - 1, height - 1);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(image, format, out)) {
                throw new IllegalStateException("No writer for " + format);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    protected static MockMultipartFile photo(String name, byte[] content) {
        return new MockMultipartFile("photos", name, "image/jpeg", content);
    }

    protected static MockMultipartFile[] jpegs(String prefix, int count) {
        MockMultipartFile[] files = new MockMultipartFile[count];
        for (int i = 0; i < count; i++) {
            files[i] = photo(prefix + i + ".jpg", jpeg(640 + i, 480, new Color(40 * i % 255, 120, 200)));
        }
        return files;
    }

    // ------------------------------------------------------------- requests

    protected ResultActions uploadRaw(long userId, String key, MockMultipartFile... files) throws Exception {
        MockMultipartHttpServletRequestBuilder builder = multipart("/api/v1/uploads");
        for (MockMultipartFile file : files) {
            builder.file(file);
        }
        builder.header("X-User-Id", String.valueOf(userId));
        if (key != null) {
            builder.header("Idempotency-Key", key);
        }
        return mvc.perform(builder);
    }

    protected JsonNode upload(long userId, String key, MockMultipartFile... files) throws Exception {
        JsonNode receipt = json(uploadRaw(userId, key, files).andExpect(status().isAccepted()));
        analysisProcessor.process(analysisJobs.claim().orElseThrow());
        ObjectNode completed = (ObjectNode) json(uploadRaw(userId, key, files).andExpect(status().isOk()));
        completed.set("rejected", receipt.get("rejected"));
        return completed;
    }

    protected static MockHttpServletRequestBuilder as(long userId, MockHttpServletRequestBuilder builder) {
        return builder.header("X-User-Id", String.valueOf(userId));
    }

    protected ResultActions getAs(long userId, String path) throws Exception {
        return mvc.perform(as(userId, get(path)));
    }

    protected ResultActions postJson(long userId, String path, Object body) throws Exception {
        return mvc.perform(as(userId, post(path))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    protected ResultActions patchJson(long userId, String path, Object body) throws Exception {
        return mvc.perform(as(userId, patch(path))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    protected ResultActions deleteVisit(long userId, long visitId, int version) throws Exception {
        return mvc.perform(as(userId, delete("/api/v1/visits/" + visitId).param("version", String.valueOf(version))));
    }

    protected JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    protected JsonNode json(ResultActions actions) throws Exception {
        return json(actions.andReturn());
    }

    // ------------------------------------------------------------- flow helpers

    protected static List<Long> ids(JsonNode array) {
        List<Long> ids = new ArrayList<>();
        array.forEach(node -> ids.add(node.has("id") ? node.get("id").asLong() : node.asLong()));
        return ids;
    }

    /** PATCH body with every editable field, as the contract requires. */
    protected static Map<String, Object> draftEdit(int version, String localDate, String localTime, Long placeId,
                                                   String companion, String note) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version);
        body.put("localDate", localDate);
        body.put("localTime", localTime);
        body.put("placeId", placeId);
        body.put("companion", companion);
        body.put("note", note);
        return body;
    }

    /** Uploads {@code photoCount} synthetic photos and confirms them as one visit (version 0). */
    protected JsonNode confirmedVisit(long userId, String key, int photoCount, String localDate, String localTime,
                                      Long placeId) throws Exception {
        long draftId = upload(userId, key, jpegs(key + "-", photoCount)).get("draftIds").get(0).asLong();
        patchJson(userId, "/api/v1/drafts/" + draftId, draftEdit(0, localDate == null ? "2026-01-01" : localDate, localTime, placeId, null, null))
                .andExpect(status().isOk());
        JsonNode visit = json(postJson(userId, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", 1))
                .andExpect(status().isCreated()));
        if (localDate != null) {
            return visit;
        }
        // Simulate a legacy visit created before dates became required for confirmation.
        long visitId = visit.get("id").asLong();
        jdbc.sql("UPDATE visit SET local_date = NULL WHERE id = :id").param("id", visitId).update();
        return json(getAs(userId, "/api/v1/visits/" + visitId).andExpect(status().isOk()));
    }

    protected JsonNode createPlace(long userId, String name, Double latitude, Double longitude) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("latitude", latitude);
        body.put("longitude", longitude);
        return json(postJson(userId, "/api/v1/places", body).andExpect(status().isCreated()));
    }

    protected long countRows(String sql) {
        Long count = jdbc.sql(sql).query(Long.class).single();
        return count == null ? 0 : count;
    }
}
