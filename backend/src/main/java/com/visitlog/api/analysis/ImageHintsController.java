package com.visitlog.api.analysis;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;

@RestController
class ImageHintsController {
    private final JdbcClient jdbc;
    private final ImageHintClient images;

    ImageHintsController(JdbcClient jdbc, ImageHintClient images) {
        this.jdbc = jdbc;
        this.images = images;
    }

    record ImageHint(long photoId, String name, String category) {
    }

    @GetMapping("/api/v1/analysis/capabilities")
    Map<String, Boolean> capabilities(CurrentUser user) {
        return Map.of("imageHints", images.available());
    }

    @GetMapping("/api/v1/drafts/{draftId}/image-hints")
    List<ImageHint> hints(CurrentUser user, @PathVariable("draftId") long draftId) {
        jdbc.sql("SELECT id FROM visit_draft WHERE id = :d AND user_id = :u")
                .param("d", draftId).param("u", user.id()).query(Long.class).optional()
                .orElseThrow(ApiException::notFound);
        return jdbc.sql("""
                SELECT p.id, h.place_name, h.category FROM draft_photo dp
                JOIN photo p ON p.id = dp.photo_id AND p.user_id = :u
                JOIN photo_image_hint h ON h.photo_id = p.id
                WHERE dp.draft_id = :d ORDER BY dp.display_order
                """).param("u", user.id()).param("d", draftId)
                .query((rs, n) -> new ImageHint(rs.getLong(1), rs.getString(2), rs.getString(3))).list();
    }
}
