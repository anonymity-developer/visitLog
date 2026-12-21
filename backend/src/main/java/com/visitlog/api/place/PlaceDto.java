package com.visitlog.api.place;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;

public record PlaceDto(long id, String name, Double latitude, Double longitude) {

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
}
