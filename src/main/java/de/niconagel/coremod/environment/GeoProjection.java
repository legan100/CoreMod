package de.niconagel.coremod.environment;

/**
 * Maps Minecraft world coordinates {@code (x, z)} to real-world WGS84 latitude/longitude.
 * <p>
 * Minecraft {@code (0, 0)} corresponds to {@code (49.47039465651776, 10.988334421420598)}
 * with 1 block = 1 metre, standard Minecraft orientation ({@code -Z} = North, {@code +X} = East).
 */
public final class GeoProjection {

    public static final double ORIGIN_LAT = 49.47039465651776;
    public static final double ORIGIN_LON = 10.988334421420598;

    private static final double WGS84_A = 6_378_137.0;
    private static final double WGS84_E2 = 0.00669437999014;
    private static final double MIN_LAT = -89.9;
    private static final double MAX_LAT = 89.9;

    private GeoProjection() {
    }

    public record LatLon(double lat, double lon) {
    }

    /**
     * Converts Minecraft block coordinates {@code (x, z)} to real-world {@link LatLon} using the default origin.
     */
    public static LatLon toLatLon(double x, double z) {
        return toLatLon(x, z, ORIGIN_LAT, ORIGIN_LON);
    }

    /**
     * Converts Minecraft block coordinates {@code (x, z)} to real-world {@link LatLon} relative to a custom origin.
     * Uses WGS84 meridional and prime-vertical radii of curvature so 1 block equals 1 real metre.
     */
    public static LatLon toLatLon(double x, double z, double originLat, double originLon) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || !Double.isFinite(originLat) || !Double.isFinite(originLon)) {
            return new LatLon(ORIGIN_LAT, ORIGIN_LON);
        }
        double safeOriginLat = Math.clamp(originLat, MIN_LAT, MAX_LAT);
        double originLatRad = Math.toRadians(safeOriginLat);
        double sinLat = Math.sin(originLatRad);
        double denom = 1.0 - WGS84_E2 * sinLat * sinLat;
        double meridionalRadius = WGS84_A * (1.0 - WGS84_E2) / Math.pow(denom, 1.5);

        double northMetres = -z;
        double eastMetres = x;

        double lat = Math.clamp(safeOriginLat + Math.toDegrees(northMetres / meridionalRadius), MIN_LAT, MAX_LAT);

        double midLatRad = Math.toRadians(0.5 * (safeOriginLat + lat));
        double sinMid = Math.sin(midLatRad);
        double primeVerticalRadius = WGS84_A / Math.sqrt(1.0 - WGS84_E2 * sinMid * sinMid);
        double parallelRadius = Math.max(1.0, primeVerticalRadius * Math.cos(midLatRad));

        double lon = normalizeLongitude(originLon + Math.toDegrees(eastMetres / parallelRadius));
        return new LatLon(lat, lon);
    }

    private static double normalizeLongitude(double lon) {
        double wrapped = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return wrapped == -180.0 && lon > 0 ? 180.0 : wrapped;
    }
}
