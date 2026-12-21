package com.visitlog.api.analysis;

import java.util.List;

/** Distances on a spherical earth; accurate enough for limits of tens to hundreds of meters. */
final class Geo {

    private static final double EARTH_RADIUS_METERS = 6_371_008.8;

    record Point(double latitude, double longitude) {
        static Point of(PhotoMetadata photo) {
            return new Point(photo.latitude(), photo.longitude());
        }
    }

    private Geo() {
    }

    static double meters(Point a, Point b) {
        double dLat = Math.toRadians(b.latitude() - a.latitude());
        double dLon = Math.toRadians(b.longitude() - a.longitude());
        double h = Math.pow(Math.sin(dLat / 2), 2) + Math.cos(Math.toRadians(a.latitude()))
                * Math.cos(Math.toRadians(b.latitude())) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    /** Largest distance from the mean position to any of the points. */
    static double radius(List<Point> points) {
        Point origin = points.get(0);
        double latitude = 0;
        double longitude = 0;
        for (Point point : points) {
            latitude += point.latitude() - origin.latitude();
            // Shortest way around, so points on both sides of the 180 degree meridian average correctly.
            longitude += Math.IEEEremainder(point.longitude() - origin.longitude(), 360);
        }
        Point center = new Point(origin.latitude() + latitude / points.size(),
                origin.longitude() + longitude / points.size());
        return points.stream().mapToDouble(point -> meters(center, point)).max().orElse(0);
    }
}
