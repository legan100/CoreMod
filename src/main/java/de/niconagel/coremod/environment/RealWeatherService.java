package de.niconagel.coremod.environment;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Asynchronous per-coordinate real-world weather service with spatial grid caching and bilinear interpolation.
 * <p>
 * Provider chain:
 * <ol>
 *     <li>BrightSky (DWD open radar/station data, ideal for Germany) and Open-Meteo (global WMO data),
 *     ordered by {@link WeatherConfig.Config#providerOrder()} with automatic fallback from one to the other.</li>
 *     <li>Stale cached value (up to {@code staleFallbackMinutes}) if external APIs are temporarily unreachable.</li>
 *     <li>Deterministic, seasonal, coordinate-dependent {@link #localFallback(double, double, Instant)} if no live/cached data exists.</li>
 * </ol>
 */
public final class RealWeatherService {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(4);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(6);
    private static final long PROVIDER_COOLDOWN_MS = 60_000L;
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    private static final int MAX_CACHE_ENTRIES = 2048;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "CoreMod-WeatherFetch");
        t.setDaemon(true);
        return t;
    });

    public record GridKey(int latIdx, int lonIdx) {
    }

    private record CacheEntry(WeatherSnapshot snapshot, long fetchedAtMs) {
    }

    private final Map<GridKey, CacheEntry> cache = new ConcurrentHashMap<>();
    private final Set<GridKey> inFlight = ConcurrentHashMap.newKeySet();
    private final AtomicLong brightSkyCooldownUntil = new AtomicLong();
    private final AtomicLong openMeteoCooldownUntil = new AtomicLong();
    private final ProviderFetcher fetcher;

    @FunctionalInterface
    public interface ProviderFetcher {
        WeatherSnapshot fetch(double lat, double lon, String providerOrder) throws IOException, InterruptedException;
    }

    private static final RealWeatherService INSTANCE = new RealWeatherService();

    private RealWeatherService() {
        this.fetcher = this::fetchFromProviders;
    }

    RealWeatherService(ProviderFetcher fetcher) {
        this.fetcher = fetcher;
    }

    public static RealWeatherService getInstance() {
        return INSTANCE;
    }

    /**
     * Non-blocking lookup for the player's current real-world position.
     * Triggers async refreshes for stale/missing surrounding grid cells and returns a spatially interpolated snapshot
     * (falling back to stale cache or {@link #localFallback} until network data arrives).
     */
    public WeatherSnapshot sample(double lat, double lon, Instant now, WeatherConfig.Config config) {
        if (!Double.isFinite(lat) || !Double.isFinite(lon)) {
            return WeatherSnapshot.CLEAR;
        }
        long nowMs = now.toEpochMilli();
        double step = config.gridStepDeg();
        long ttlMs = config.cacheTtlMinutes() * 60_000L;
        long staleMs = config.staleFallbackMinutes() * 60_000L;

        double yExact = lat / step - 0.5;
        double xExact = lon / step - 0.5;
        int i0 = (int) Math.floor(yExact);
        int j0 = (int) Math.floor(xExact);
        double fy = yExact - i0;
        double fx = xExact - j0;

        GridKey[] keys = new GridKey[]{
                new GridKey(i0, j0),
                new GridKey(i0, j0 + 1),
                new GridKey(i0 + 1, j0),
                new GridKey(i0 + 1, j0 + 1)
        };
        double[] weights = new double[]{
                (1.0 - fx) * (1.0 - fy),
                fx * (1.0 - fy),
                (1.0 - fx) * fy,
                fx * fy
        };

        WeatherSnapshot[] corners = new WeatherSnapshot[4];
        for (int k = 0; k < 4; k++) {
            GridKey key = keys[k];
            CacheEntry entry = cache.get(key);
            boolean expired = entry == null || (nowMs - entry.fetchedAtMs()) > ttlMs;
            if (expired) {
                scheduleFetch(key, step, config.providerOrder());
            }
            if (entry != null && (nowMs - entry.fetchedAtMs()) <= staleMs) {
                corners[k] = entry.snapshot();
            }
        }

        boolean anyLive = false;
        for (WeatherSnapshot c : corners) {
            if (c != null) {
                anyLive = true;
                break;
            }
        }
        if (anyLive) {
            return WeatherSnapshot.blend(corners, weights);
        }
        return localFallback(lat, lon, now);
    }

    private void scheduleFetch(GridKey key, double step, String providerOrder) {
        if (!inFlight.add(key)) {
            return;
        }
        double cellLat = Math.clamp((key.latIdx() + 0.5) * step, -89.5, 89.5);
        double cellLon = ((key.lonIdx() + 0.5) * step + 180.0) % 360.0;
        if (cellLon < 0) cellLon += 360.0;
        cellLon -= 180.0;
        final double targetLat = cellLat;
        final double targetLon = cellLon;

        EXECUTOR.execute(() -> {
            try {
                WeatherSnapshot result = fetcher.fetch(targetLat, targetLon, providerOrder);
                if (result != null) {
                    evictIfNeeded(System.currentTimeMillis());
                    cache.put(key, new CacheEntry(result.clamped(), System.currentTimeMillis()));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                LOGGER.debug("[CoreMod] Wetterabruf fehlgeschlagen für ({}, {}): {}", targetLat, targetLon, e.getMessage());
            } finally {
                inFlight.remove(key);
            }
        });
    }

    private void evictIfNeeded(long nowMs) {
        if (cache.size() < MAX_CACHE_ENTRIES) {
            return;
        }
        long maxAgeMs = 360L * 60_000L;
        cache.entrySet().removeIf(entry -> (nowMs - entry.getValue().fetchedAtMs()) > maxAgeMs);
        if (cache.size() >= MAX_CACHE_ENTRIES) {
            Iterator<GridKey> it = cache.keySet().iterator();
            int toRemove = Math.max(1, cache.size() / 4);
            while (it.hasNext() && toRemove-- > 0) {
                it.next();
                it.remove();
            }
        }
    }

    private WeatherSnapshot fetchFromProviders(double lat, double lon, String providerOrder) throws IOException, InterruptedException {
        boolean openMeteoFirst = "open-meteo-first".equalsIgnoreCase(providerOrder);
        if (openMeteoFirst) {
            WeatherSnapshot first = tryOpenMeteo(lat, lon);
            if (first != null) return first;
            WeatherSnapshot second = tryBrightSky(lat, lon);
            if (second != null) return second;
        } else {
            WeatherSnapshot first = tryBrightSky(lat, lon);
            if (first != null) return first;
            WeatherSnapshot second = tryOpenMeteo(lat, lon);
            if (second != null) return second;
        }
        return null;
    }

    private WeatherSnapshot tryBrightSky(double lat, double lon) throws InterruptedException {
        long nowMs = System.currentTimeMillis();
        if (nowMs < brightSkyCooldownUntil.get()) {
            return null;
        }
        String url = String.format(Locale.ROOT,
                "https://api.brightsky.dev/current_weather?lat=%.5f&lon=%.5f", lat, lon);
        try {
            HttpResponse<InputStream> response = HTTP.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(REQUEST_TIMEOUT).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream()
            );
            String body = readBoundedBody(response);
            if (response.statusCode() == 404) {
                // Out of DWD coverage (e.g. outside Germany) -> fall back to Open-Meteo without global cooldown
                return null;
            }
            if (response.statusCode() != 200) {
                brightSkyCooldownUntil.set(nowMs + PROVIDER_COOLDOWN_MS);
                return null;
            }
            return parseBrightSky(body);
        } catch (IOException | RuntimeException e) {
            brightSkyCooldownUntil.set(nowMs + PROVIDER_COOLDOWN_MS);
            LOGGER.debug("[CoreMod] BrightSky nicht erreichbar: {}", e.getMessage());
            return null;
        }
    }

    private WeatherSnapshot tryOpenMeteo(double lat, double lon) throws InterruptedException {
        long nowMs = System.currentTimeMillis();
        if (nowMs < openMeteoCooldownUntil.get()) {
            return null;
        }
        String url = String.format(Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,precipitation,rain,showers,snowfall,weather_code,cloud_cover,visibility",
                lat, lon);
        try {
            HttpResponse<InputStream> response = HTTP.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(REQUEST_TIMEOUT).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream()
            );
            String body = readBoundedBody(response);
            if (response.statusCode() != 200) {
                openMeteoCooldownUntil.set(nowMs + PROVIDER_COOLDOWN_MS);
                return null;
            }
            return parseOpenMeteo(body);
        } catch (IOException | RuntimeException e) {
            openMeteoCooldownUntil.set(nowMs + PROVIDER_COOLDOWN_MS);
            LOGGER.debug("[CoreMod] Open-Meteo nicht erreichbar: {}", e.getMessage());
            return null;
        }
    }

    private static String readBoundedBody(HttpResponse<InputStream> response) throws IOException {
        try (InputStream in = response.body()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_RESPONSE_BYTES) {
                    throw new IOException("Weather API response exceeded " + MAX_RESPONSE_BYTES + " bytes");
                }
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    /** Parses BrightSky {@code /current_weather} JSON into a {@link WeatherSnapshot}. */
    public static WeatherSnapshot parseBrightSky(String json) {
        JsonElement parsed = JsonParser.parseString(json);
        if (!parsed.isJsonObject()) return null;
        JsonObject root = parsed.getAsJsonObject();
        JsonElement weatherEl = root.get("weather");
        if (weatherEl == null || !weatherEl.isJsonObject()) return null;
        JsonObject w = weatherEl.getAsJsonObject();

        String condition = str(w, "condition", "dry");
        float temp = flt(w, "temperature", 12.0f);
        float cloudCover = Math.clamp(flt(w, "cloud_cover", conditionFallbackClouds(condition)) / 100.0f, 0.0f, 1.0f);
        float visibilityM = flt(w, "visibility", 20000.0f);

        float precipMm10 = flt(w, "precipitation_10", Float.NaN);
        float precipMm60 = Float.isNaN(precipMm10)
                ? flt(w, "precipitation_60", 0.0f)
                : precipMm10 * 6.0f;

        float rainLevel = precipitationRateToLevel(precipMm60);
        float thunderLevel = 0.0f;
        WeatherSnapshot.PrecipitationType precipType = WeatherSnapshot.PrecipitationType.NONE;

        switch (condition.toLowerCase(Locale.ROOT)) {
            case "thunderstorm" -> {
                rainLevel = Math.max(rainLevel, 0.75f);
                thunderLevel = 0.95f;
                cloudCover = Math.max(cloudCover, 0.85f);
                precipType = temp <= 0.5f ? WeatherSnapshot.PrecipitationType.SNOW : WeatherSnapshot.PrecipitationType.RAIN;
            }
            case "rain", "hail" -> {
                rainLevel = Math.max(rainLevel, 0.40f);
                cloudCover = Math.max(cloudCover, 0.65f);
                precipType = WeatherSnapshot.PrecipitationType.RAIN;
            }
            case "sleet" -> {
                rainLevel = Math.max(rainLevel, 0.40f);
                cloudCover = Math.max(cloudCover, 0.70f);
                precipType = WeatherSnapshot.PrecipitationType.SLEET;
            }
            case "snow" -> {
                rainLevel = Math.max(rainLevel, 0.40f);
                cloudCover = Math.max(cloudCover, 0.70f);
                precipType = WeatherSnapshot.PrecipitationType.SNOW;
            }
            case "fog" -> {
                visibilityM = Math.min(visibilityM, 600.0f);
                cloudCover = Math.max(cloudCover, 0.75f);
            }
            default -> {
                if (rainLevel > 0.05f) {
                    precipType = temp <= 0.5f ? WeatherSnapshot.PrecipitationType.SNOW
                            : (temp <= 2.0f ? WeatherSnapshot.PrecipitationType.SLEET : WeatherSnapshot.PrecipitationType.RAIN);
                }
            }
        }

        float fogDensity = visibilityToFogDensity(visibilityM, "fog".equalsIgnoreCase(condition));
        String label = formatConditionLabel(condition, precipType, cloudCover, fogDensity);
        return new WeatherSnapshot(rainLevel, thunderLevel, cloudCover, fogDensity, precipType, temp, "brightsky", label).clamped();
    }

    /** Parses Open-Meteo {@code /v1/forecast?current=...} JSON into a {@link WeatherSnapshot}. */
    public static WeatherSnapshot parseOpenMeteo(String json) {
        JsonElement parsed = JsonParser.parseString(json);
        if (!parsed.isJsonObject()) return null;
        JsonObject root = parsed.getAsJsonObject();
        JsonElement curEl = root.get("current");
        if (curEl == null || !curEl.isJsonObject()) return null;
        JsonObject cur = curEl.getAsJsonObject();

        int wmo = (cur.has("weather_code") && cur.get("weather_code").isJsonPrimitive()) ? cur.get("weather_code").getAsInt() : 0;
        float temp = flt(cur, "temperature_2m", 12.0f);
        float cloudCover = Math.clamp(flt(cur, "cloud_cover", wmoFallbackClouds(wmo)) / 100.0f, 0.0f, 1.0f);
        float visibilityM = flt(cur, "visibility", 20000.0f);
        float precipMm = flt(cur, "precipitation", 0.0f);
        float rainMm = flt(cur, "rain", 0.0f) + flt(cur, "showers", 0.0f);
        float snowCm = flt(cur, "snowfall", 0.0f);

        float rainLevel = precipitationRateToLevel(Math.max(precipMm, rainMm + snowCm * 7.0f));
        float thunderLevel = 0.0f;
        WeatherSnapshot.PrecipitationType precipType = WeatherSnapshot.PrecipitationType.NONE;

        if (wmo >= 95) {
            rainLevel = Math.max(rainLevel, wmo >= 96 ? 0.90f : 0.70f);
            thunderLevel = wmo >= 96 ? 1.0f : 0.85f;
            cloudCover = Math.max(cloudCover, 0.85f);
            precipType = snowCm > rainMm ? WeatherSnapshot.PrecipitationType.SNOW : WeatherSnapshot.PrecipitationType.RAIN;
        } else if (wmo == 71 || wmo == 73 || wmo == 75 || wmo == 77 || wmo == 85 || wmo == 86) {
            float base = (wmo == 75 || wmo == 86) ? 0.85f : (wmo == 73 ? 0.55f : 0.35f);
            rainLevel = Math.max(rainLevel, base);
            precipType = WeatherSnapshot.PrecipitationType.SNOW;
        } else if (wmo == 56 || wmo == 57 || wmo == 66 || wmo == 67) {
            rainLevel = Math.max(rainLevel, 0.45f);
            precipType = WeatherSnapshot.PrecipitationType.SLEET;
        } else if ((wmo >= 51 && wmo <= 65) || (wmo >= 80 && wmo <= 82)) {
            float base = (wmo == 65 || wmo == 82) ? 0.90f : (wmo == 63 || wmo == 81 || wmo == 55 ? 0.60f : 0.32f);
            rainLevel = Math.max(rainLevel, base);
            precipType = WeatherSnapshot.PrecipitationType.RAIN;
        } else if (wmo == 45 || wmo == 48) {
            visibilityM = Math.min(visibilityM, 500.0f);
            cloudCover = Math.max(cloudCover, 0.75f);
        } else if (rainLevel > 0.05f) {
            if (snowCm > 0.0f && rainMm <= 0.0f) precipType = WeatherSnapshot.PrecipitationType.SNOW;
            else if (snowCm > 0.0f && rainMm > 0.0f) precipType = WeatherSnapshot.PrecipitationType.SLEET;
            else precipType = WeatherSnapshot.PrecipitationType.RAIN;
        }

        float fogDensity = visibilityToFogDensity(visibilityM, wmo == 45 || wmo == 48);
        String label = formatConditionLabel("wmo-" + wmo, precipType, cloudCover, fogDensity);
        return new WeatherSnapshot(rainLevel, thunderLevel, cloudCover, fogDensity, precipType, temp, "open-meteo", label).clamped();
    }

    /**
     * Deterministic, spatially smooth, seasonally-aware local fallback when both external APIs fail
     * and no cached data is available.
     */
    public static WeatherSnapshot localFallback(double lat, double lon, Instant instant) {
        ZonedDateTime utc = instant.atZone(ZoneOffset.UTC);
        int dayOfYear = utc.getDayOfYear();
        double hours = instant.getEpochSecond() / 3600.0;

        // Smooth synoptic weather front waves (~60-120 km wavelength moving slowly eastward)
        double phaseA = lon * 1.8 - hours * 0.12 + lat * 0.9;
        double phaseB = lat * 2.3 + lon * 1.1 + hours * 0.07;
        double front = 0.5 + 0.32 * Math.sin(phaseA) + 0.18 * Math.cos(phaseB);

        // Seasonal Central European baseline temperature & cloudiness
        double seasonalAngle = 2.0 * Math.PI * (dayOfYear - 20) / 365.25;
        double baseTemp = 10.0 - 9.0 * Math.cos(seasonalAngle) - (lat - 49.5) * 0.5;
        double diurnal = 3.5 * Math.sin(2.0 * Math.PI * ((utc.getHour() + utc.getMinute() / 60.0 - 9.0) / 24.0));
        float temp = (float) (baseTemp + diurnal);

        double winterCloudBoost = 0.15 * Math.max(0.0, Math.cos(seasonalAngle));
        float cloudCover = (float) Math.clamp(front * 0.85 + winterCloudBoost, 0.05, 1.0);

        float rainLevel = 0.0f;
        float thunderLevel = 0.0f;
        WeatherSnapshot.PrecipitationType precipType = WeatherSnapshot.PrecipitationType.NONE;
        if (front > 0.72) {
            rainLevel = (float) Math.clamp((front - 0.72) / 0.28, 0.15, 0.85);
            if (temp <= 0.5f) precipType = WeatherSnapshot.PrecipitationType.SNOW;
            else if (temp <= 2.0f) precipType = WeatherSnapshot.PrecipitationType.SLEET;
            else precipType = WeatherSnapshot.PrecipitationType.RAIN;
            if (temp > 18.0f && front > 0.92) {
                thunderLevel = 0.6f;
            }
        }

        float fogDensity = (temp < 6.0f && cloudCover > 0.75f && rainLevel < 0.15f)
                ? (float) Math.clamp((cloudCover - 0.75) * 1.4, 0.0, 0.45)
                : 0.0f;

        String label = formatConditionLabel("fallback", precipType, cloudCover, fogDensity);
        return new WeatherSnapshot(rainLevel, thunderLevel, cloudCover, fogDensity, precipType, temp, "local-fallback", label).clamped();
    }

    private static float precipitationRateToLevel(float mmPerHour) {
        if (mmPerHour <= 0.02f) return 0.0f;
        // 0.1 mm/h -> ~0.22 (light drizzle), 1.5 mm/h -> ~0.55, 6+ mm/h -> 1.0
        return Math.clamp((float) (0.18 + 0.82 * (1.0 - Math.exp(-mmPerHour / 2.8))), 0.0f, 1.0f);
    }

    private static float visibilityToFogDensity(float visibilityMetres, boolean explicitFog) {
        if (explicitFog) {
            return visibilityMetres <= 300.0f ? 0.90f : 0.65f;
        }
        if (visibilityMetres >= 8000.0f) return 0.0f;
        return Math.clamp((8000.0f - visibilityMetres) / 7600.0f, 0.0f, 0.95f);
    }

    private static float conditionFallbackClouds(String condition) {
        return switch (condition.toLowerCase(Locale.ROOT)) {
            case "rain", "sleet", "snow", "hail", "thunderstorm", "fog" -> 85.0f;
            default -> 25.0f;
        };
    }

    private static float wmoFallbackClouds(int wmo) {
        if (wmo == 0) return 5.0f;
        if (wmo == 1) return 25.0f;
        if (wmo == 2) return 55.0f;
        if (wmo == 3) return 90.0f;
        if (wmo >= 45) return 85.0f;
        return 30.0f;
    }

    private static String formatConditionLabel(String raw, WeatherSnapshot.PrecipitationType precip,
                                               float cloudCover, float fogDensity) {
        if ("thunderstorm".equalsIgnoreCase(raw) || "wmo-95".equals(raw) || "wmo-96".equals(raw) || "wmo-99".equals(raw)) {
            return "Thunderstorm";
        }
        if (precip == WeatherSnapshot.PrecipitationType.SNOW) return "Snow";
        if (precip == WeatherSnapshot.PrecipitationType.SLEET) return "Sleet";
        if (precip == WeatherSnapshot.PrecipitationType.RAIN) return "Rain";
        if (fogDensity >= 0.45f) return "Fog";
        if (cloudCover >= 0.75f) return "Overcast";
        if (cloudCover >= 0.40f) return "Cloudy";
        if (cloudCover >= 0.15f) return "Partly Cloudy";
        return "Clear";
    }

    private static String str(JsonObject obj, String key, String def) {
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonPrimitive()) ? el.getAsString() : def;
    }

    private static float flt(JsonObject obj, String key, float def) {
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive()) return def;
        try {
            float val = el.getAsFloat();
            return Float.isFinite(val) ? val : def;
        } catch (RuntimeException e) {
            return def;
        }
    }
}
