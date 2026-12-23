package com.visitlog.api.place;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.place.SavedListService.ListRequest;
import com.visitlog.api.place.SavedListService.MembershipRequest;
import com.visitlog.api.place.SavedListService.PlaceDetail;
import com.visitlog.api.place.SavedListService.SavedList;
import com.visitlog.api.place.SavedListService.SavedPlace;

@RestController
public class SavedListController {
    private final SavedListService lists;

    public SavedListController(SavedListService lists) {
        this.lists = lists;
    }

    @GetMapping("/api/v1/lists")
    public List<SavedList> lists(CurrentUser user) {
        return lists.lists(user);
    }

    @PostMapping("/api/v1/lists")
    public ResponseEntity<SavedList> create(CurrentUser user, @RequestBody(required = false) ListRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(lists.create(user, request));
    }

    @PatchMapping("/api/v1/lists/{listId}")
    public SavedList update(CurrentUser user, @PathVariable long listId,
            @RequestBody(required = false) ListRequest request) {
        return lists.update(user, listId, request);
    }

    @DeleteMapping("/api/v1/lists/{listId}")
    public ResponseEntity<Void> delete(CurrentUser user, @PathVariable long listId) {
        lists.delete(user, listId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/lists/places")
    public List<SavedPlace> savedPlaces(CurrentUser user) {
        return lists.savedPlaces(user);
    }

    @GetMapping("/api/v1/places/{placeId:\\d+}")
    public PlaceDetail place(CurrentUser user, @PathVariable long placeId) {
        return lists.place(user, placeId);
    }

    @PutMapping("/api/v1/places/{placeId:\\d+}/lists")
    public PlaceDetail setLists(CurrentUser user, @PathVariable long placeId,
            @RequestBody(required = false) MembershipRequest request) {
        return lists.setLists(user, placeId, request);
    }
}
