package com.visitlog.api.place;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;

@RestController
@RequestMapping("/api/v1/places")
public class PlaceController {

    private final PlaceService places;

    public PlaceController(PlaceService places) {
        this.places = places;
    }

    @GetMapping
    public List<PlaceDto> list(CurrentUser user) {
        return places.list(user);
    }

    @PostMapping
    public ResponseEntity<PlaceDto> create(CurrentUser user, @RequestBody(required = false) CreatePlaceRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(places.create(user, request));
    }
}
