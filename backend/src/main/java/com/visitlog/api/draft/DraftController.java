package com.visitlog.api.draft;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.draft.DraftDtos.ConfirmDraftRequest;
import com.visitlog.api.draft.DraftDtos.ConfirmResult;
import com.visitlog.api.draft.DraftDtos.DraftDto;
import com.visitlog.api.draft.DraftDtos.MovePhotosRequest;
import com.visitlog.api.draft.DraftDtos.UpdateDraftRequest;
import com.visitlog.api.visit.VisitDto;

@RestController
public class DraftController {

    private final DraftService drafts;

    public DraftController(DraftService drafts) {
        this.drafts = drafts;
    }

    @GetMapping("/api/v1/uploads/{batchId}/drafts")
    public List<DraftDto> list(CurrentUser user, @PathVariable("batchId") long batchId) {
        return drafts.listDrafts(user, batchId);
    }

    @PostMapping("/api/v1/uploads/{batchId}/drafts")
    public ResponseEntity<DraftDto> create(CurrentUser user, @PathVariable("batchId") long batchId,
                                           @RequestBody(required = false) Map<String, Object> ignored) {
        return ResponseEntity.status(HttpStatus.CREATED).body(drafts.createDraft(user, batchId));
    }

    @PostMapping("/api/v1/uploads/{batchId}/drafts/move")
    public List<DraftDto> move(CurrentUser user, @PathVariable("batchId") long batchId,
                               @RequestBody(required = false) MovePhotosRequest request) {
        return drafts.movePhotos(user, batchId, request);
    }

    @PatchMapping("/api/v1/drafts/{draftId}")
    public DraftDto update(CurrentUser user, @PathVariable("draftId") long draftId,
                           @RequestBody(required = false) UpdateDraftRequest request) {
        return drafts.updateDraft(user, draftId, request);
    }

    @DeleteMapping("/api/v1/drafts/{draftId}")
    public ResponseEntity<Void> delete(CurrentUser user, @PathVariable("draftId") long draftId) {
        drafts.deleteDraft(user, draftId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/drafts/{draftId}/confirm")
    public ResponseEntity<VisitDto> confirm(CurrentUser user, @PathVariable("draftId") long draftId,
                                            @RequestBody(required = false) ConfirmDraftRequest request) {
        ConfirmResult result = drafts.confirm(user, draftId, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.visit());
    }
}
