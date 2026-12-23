package com.visitlog.api.upload;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.upload.UploadDtos.BatchDto;
import com.visitlog.api.upload.UploadDtos.OpenBatchDto;
import com.visitlog.api.upload.UploadDtos.UploadResponse;
import com.visitlog.api.upload.UploadDtos.UploadResult;

@RestController
@RequestMapping("/api/v1/uploads")
public class UploadController {

    private final UploadService uploads;

    public UploadController(UploadService uploads) {
        this.uploads = uploads;
    }

    @PostMapping
    public ResponseEntity<UploadResponse> upload(CurrentUser user,
                                                 @RequestHeader(name = "Idempotency-Key", required = false) String key,
                                                 @RequestParam(name = "photos", required = false) List<MultipartFile> photos,
                                                 @RequestParam(name = "imageAnalysis", defaultValue = "false") boolean imageAnalysis) {
        UploadResult result = uploads.upload(user, key, photos, imageAnalysis);
        return ResponseEntity.status(result.created() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(result.response());
    }

    @GetMapping
    public List<OpenBatchDto> listOpen(CurrentUser user) {
        return uploads.listOpen(user);
    }

    @PostMapping("/{batchId}/analysis")
    public ResponseEntity<BatchDto> requestAnalysis(CurrentUser user, @PathVariable("batchId") long batchId) {
        return ResponseEntity.accepted().body(uploads.requestAnalysis(user, batchId));
    }

    @GetMapping("/{batchId}/photos")
    public List<PhotoDto> listPhotos(CurrentUser user, @PathVariable("batchId") long batchId) {
        return uploads.listPhotos(user, batchId);
    }

    @PostMapping("/{batchId}/photos")
    public ResponseEntity<UploadResponse> appendPhotos(CurrentUser user, @PathVariable("batchId") long batchId,
                                                       @RequestParam(name = "photos", required = false) List<MultipartFile> photos) {
        return ResponseEntity.accepted().body(uploads.appendPhotos(user, batchId, photos));
    }

    @DeleteMapping("/{batchId}/photos/{photoId}")
    public ResponseEntity<Void> deletePhoto(CurrentUser user, @PathVariable("batchId") long batchId,
                                             @PathVariable("photoId") long photoId) {
        uploads.deletePhoto(user, batchId, photoId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{batchId}")
    public ResponseEntity<Void> discard(CurrentUser user, @PathVariable("batchId") long batchId) {
        uploads.discard(user, batchId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{batchId}")
    public BatchDto get(CurrentUser user, @PathVariable("batchId") long batchId) {
        return uploads.getBatch(user, batchId);
    }
}
