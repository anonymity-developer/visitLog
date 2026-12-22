package com.visitlog.api.place;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;

public record PlaceDto(long id, String name, Double latitude, Double longitude, String providerUrl, String address) {

    /** Columns every place query selects so {@link #mapLinked} can read them. */
    public static final String COLUMNS = "id, name, latitude, longitude, provider, provider_place_id, address";

    public PlaceDto(long id, String name, Double latitude, Double longitude) {
        this(id, name, latitude, longitude, null, null);
    }

    /** Maps columns {@code <prefix>id, <prefix>name, <prefix>latitude, <prefix>longitude}. */
    public static PlaceDto map(ResultSet rs, String prefix) throws SQLException {
        BigDecimal lat = rs.getBigDecimal(prefix + "latitude");
        BigDecimal lng = rs.getBigDecimal(prefix + "longitude");
        return new PlaceDto(rs.getLong(prefix + "id"), rs.getString(prefix + "name"),
                lat == null ? null : lat.doubleValue(), lng == null ? null : lng.doubleValue());
    }

    public boolean hasCoordinates() {
        return latitude != null && longitude != null;
    }

    static PlaceDto mapLinked(ResultSet rs) throws SQLException {
        return mapLinked(rs, "");
    }

    /** Like {@link #map} plus {@code <prefix>provider, <prefix>provider_place_id, <prefix>address}. */
    public static PlaceDto mapLinked(ResultSet rs, String prefix) throws SQLException {
        PlaceDto place = map(rs, prefix);
        String url = "KAKAO".equals(rs.getString(prefix + "provider"))
                ? KakaoPlaceClient.providerUrl(rs.getString(prefix + "provider_place_id")) : null;
        return new PlaceDto(place.id(), place.name(), place.latitude(), place.longitude(), url,
                rs.getString(prefix + "address"));
    }
}
