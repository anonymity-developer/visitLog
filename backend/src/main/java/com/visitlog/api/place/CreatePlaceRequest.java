package com.visitlog.api.place;

/** {@code address} is optional and only shown under the name. */
public record CreatePlaceRequest(String name, Double latitude, Double longitude, String address) {

    public CreatePlaceRequest(String name, Double latitude, Double longitude) {
        this(name, latitude, longitude, null);
    }
}
