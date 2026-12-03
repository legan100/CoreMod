package de.niconagel.coremod.client.environment;

/**
 * Client-side WGS84 projection matching {@code GeoProjection} on the server:
 * Minecraft {@code (0, 0)} = {@code (49.47039465651776, 10.988334421420598)}, 1 block = 1 metre,
 * {@code -Z} = North, {@code +X} = East.
 */
public final class ClientGeoProjection {

    public static final double DEFAULT_ORIGIN_LAT = 49.47039465651776;
    public static final double DEFAULT_ORIGIN_LON = 10.988334421420598;

    private static final double WGS84_A = 6_378_137.0;
    private static final double WGS84_E2 = 0.00669437999014;
    private static final double MIN_LAT = -89.9;
    private static final double MAX_LAT = 89.9;

    private ClientGeoProjection() {
    }

    public record LatLon(double lat, double lon) {
    }

    public static LatLon toLatLon(double x, double z, double originLat, double originLon) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || !Double.isFinite(originLat) || !Double.isFinite(originLon)) {
            return new LatLon(DEFAULT_ORIGIN_LAT, DEFAULT_ORIGIN_LON);
        }
        double safeOriginLat = Math.clamp(originLat, MIN_LAT, MAX_LAT);
        double originLatRad = Math.toRadians(safeOriginLat);
        double sinLat = Math.sin(originLatRad);
        double denom = 1.0 - WGS84_E2 * sinLat * sinLat;
        double meridionalRadius = WGS84_A * (1.0 - WGS84_E2) / Math.pow(denom, 1.5);

        double lat = Math.clamp(safeOriginLat + Math.toDegrees(-z / meridionalRadius), MIN_LAT, MAX_LAT);

        double midLatRad = Math.toRadians(0.5 * (safeOriginLat + lat));
        double sinMid = Math.sin(midLatRad);
        double primeVerticalRadius = WGS84_A / Math.sqrt(1.0 - WGS84_E2 * sinMid * sinMid);
        double parallelRadius = Math.max(1.0, primeVerticalRadius * Math.cos(midLatRad));

        double lon = ((originLon + Math.toDegrees(x / parallelRadius) + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return new LatLon(lat, lon);
    }
}
