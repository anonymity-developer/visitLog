package com.visitlog.api.photo;

import java.time.Duration;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.QueryUserAllowed;

@RestController
public class PhotoController {

    private final JdbcClient jdbc;
    private final PhotoStorage storage;

    public PhotoController(JdbcClient jdbc, PhotoStorage storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    @QueryUserAllowed
    @GetMapping("/api/v1/photos/{photoId}/thumbnail")
    public ResponseEntity<byte[]> thumbnail(CurrentUser user, @PathVariable("photoId") long photoId) {
        String key = jdbc.sql("SELECT thumbnail_key FROM photo WHERE id = :id AND user_id = :u")
                .param("id", photoId)
                .param("u", user.id())
                .query(String.class)
                .optional()
                .orElseThrow(ApiException::notFound);
        byte[] body = storage.read(key).orElseThrow(ApiException::notFound);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .body(body);
    }
}
