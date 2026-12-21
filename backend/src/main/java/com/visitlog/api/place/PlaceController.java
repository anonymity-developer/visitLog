package com.visitlog.api.place;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;

@RestController
@RequestMapping("/api/v1/places")
public class PlaceController {

    private final PlaceService places;
    private final PlaceSearchService search;

    public PlaceController(PlaceService places, PlaceSearchService search) {
        this.places = places;
        this.search = search;
    }

    @GetMapping
    public List<PlaceDto> list(CurrentUser user) {
        return places.list(user);
    }

    @PostMapping
    public ResponseEntity<PlaceDto> create(CurrentUser user, @RequestBody(required = false) CreatePlaceRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(places.create(user, request));
    }

    @GetMapping("/search")
    public PlaceSearchService.SearchResult search(CurrentUser user, @RequestParam String mode,
            @RequestParam(required = false) String q, @RequestParam(required = false) Long draftId,
            @RequestParam(defaultValue = "false") boolean wide, @RequestParam(required = false) String category) {
        return search.search(user, mode, q, draftId, wide, category);
    }

    @PostMapping("/import")
    public PlaceDto importPlace(CurrentUser user,
            @RequestBody(required = false) PlaceSearchService.ImportRequest request) {
        return search.importPlace(user, request);
    }
}
