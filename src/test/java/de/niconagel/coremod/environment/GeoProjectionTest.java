package de.niconagel.coremod.environment;

import de.niconagel.coremod.client.environment.ClientGeoProjection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GeoProjectionTest {

    @Test
    void originMapsExactlyToProvidedCoordinates() {
        GeoProjection.LatLon origin = GeoProjection.toLatLon(0.0, 0.0);
        assertEquals(49.47039465651776, origin.lat(), 1e-12);
        assertEquals(10.988334421420598, origin.lon(), 1e-12);

        ClientGeoProjection.LatLon clientOrigin = ClientGeoProjection.toLatLon(
                0.0, 0.0, ClientGeoProjection.DEFAULT_ORIGIN_LAT, ClientGeoProjection.DEFAULT_ORIGIN_LON);
        assertEquals(origin.lat(), clientOrigin.lat(), 1e-12);
        assertEquals(origin.lon(), clientOrigin.lon(), 1e-12);
    }

    @Test
    void oneBlockEqualsOneMetreNorthSouthAndEastWest() {
        GeoProjection.LatLon origin = GeoProjection.toLatLon(0.0, 0.0);
        // 1000 blocks North (-Z)
        GeoProjection.LatLon north = GeoProjection.toLatLon(0.0, -1000.0);
        assertEquals(1000.0, wgs84LocalMetres(origin.lat(), origin.lon(), north.lat(), north.lon()), 0.1);

        // 1000 blocks East (+X)
        GeoProjection.LatLon east = GeoProjection.toLatLon(1000.0, 0.0);
        assertEquals(1000.0, wgs84LocalMetres(origin.lat(), origin.lon(), east.lat(), east.lon()), 0.1);

        // Diagonal 50 km (30 km E, 40 km N)
        GeoProjection.LatLon diagonal = GeoProjection.toLatLon(30_000.0, -40_000.0);
        assertEquals(50_000.0, wgs84LocalMetres(origin.lat(), origin.lon(), diagonal.lat(), diagonal.lon()), 5.0);
    }

    private static double wgs84LocalMetres(double lat1, double lon1, double lat2, double lon2) {
        double a = 6_378_137.0;
        double e2 = 0.00669437999014;
        double midLat = Math.toRadians(0.5 * (lat1 + lat2));
        double sinMid = Math.sin(midLat);
        double denom = 1.0 - e2 * sinMid * sinMid;
        double m = a * (1.0 - e2) / Math.pow(denom, 1.5);
        double n = a / Math.sqrt(denom);

        double northM = Math.toRadians(lat2 - lat1) * m;
        double eastM = Math.toRadians(lon2 - lon1) * n * Math.cos(midLat);
        return Math.hypot(eastM, northM);
    }
}
