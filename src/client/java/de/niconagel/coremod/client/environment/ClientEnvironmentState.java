package de.niconagel.coremod.client.environment;

import de.niconagel.coremod.client.CoremodClient;
import de.niconagel.coremod.client.EigeneZeit;
import de.niconagel.coremod.client.MainMenuClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

import java.time.Instant;
import java.util.Random;

/**
 * Holds the client's server-synced UTC clock offset, geo origin, and smoothly interpolated per-player weather.
 */
public final class ClientEnvironmentState {

    private static final float WEATHER_LERP_PER_TICK = 0.025f;
    private static final Random THUNDER_RNG = new Random();

    private static volatile boolean serverSynced;
    private static volatile long clockOffsetMs;
    private static volatile double originLat = ClientGeoProjection.DEFAULT_ORIGIN_LAT;
    private static volatile double originLon = ClientGeoProjection.DEFAULT_ORIGIN_LON;
    private static volatile boolean realWeatherEnabled = true;

    private static float targetRain;
    private static float targetThunder;
    private static float targetClouds;
    private static float targetFog;
    private static float targetTemp = 15.0f;
    private static int precipitationType;

    private static float currentRain;
    private static float currentThunder;
    private static float currentClouds;
    private static float currentFog;
    private static int nextThunderTickDelay = 120;

    private ClientEnvironmentState() {
    }

    public static void onSyncPacket(CoremodClient.EnvironmentSync payload) {
        clockOffsetMs = payload.serverEpochMs() - System.currentTimeMillis();
        originLat = Double.isFinite(payload.originLat())
                ? Math.clamp(payload.originLat(), -89.9, 89.9)
                : ClientGeoProjection.DEFAULT_ORIGIN_LAT;
        originLon = Double.isFinite(payload.originLon())
                ? Math.clamp(payload.originLon(), -180.0, 180.0)
                : ClientGeoProjection.DEFAULT_ORIGIN_LON;
        realWeatherEnabled = payload.realWeatherEnabled();
        targetRain = Math.clamp(finiteOr(payload.rainLevel(), 0.0f), 0.0f, 1.0f);
        targetThunder = Math.clamp(finiteOr(payload.thunderLevel(), 0.0f), 0.0f, 1.0f);
        targetClouds = Math.clamp(finiteOr(payload.cloudCover(), 0.1f), 0.0f, 1.0f);
        targetFog = Math.clamp(finiteOr(payload.fogDensity(), 0.0f), 0.0f, 1.0f);
        targetTemp = Math.clamp(finiteOr(payload.temperatureC(), 15.0f), -100.0f, 70.0f);
        int rawType = payload.precipitationType();
        precipitationType = (rawType >= 0 && rawType <= 3) ? rawType : 0;

        if (!serverSynced) {
            // Snap on initial join so world enters immediately in the actual weather
            currentRain = targetRain;
            currentThunder = targetThunder;
            currentClouds = targetClouds;
            currentFog = targetFog;
        }
        serverSynced = true;
    }

    public static void reset() {
        serverSynced = false;
        clockOffsetMs = 0L;
        originLat = ClientGeoProjection.DEFAULT_ORIGIN_LAT;
        originLon = ClientGeoProjection.DEFAULT_ORIGIN_LON;
        realWeatherEnabled = true;
        targetRain = 0.0f;
        targetThunder = 0.0f;
        targetClouds = 0.0f;
        targetFog = 0.0f;
        currentRain = 0.0f;
        currentThunder = 0.0f;
        currentClouds = 0.0f;
        currentFog = 0.0f;
        precipitationType = 0;
    }

    /** True only when connected to a CoreMod server in the Overworld. */
    public static boolean isActive(Level level) {
        return serverSynced && level != null && level.dimension() == Level.OVERWORLD;
    }

    public static boolean isRealWeatherActive(Level level) {
        return isActive(level) && realWeatherEnabled;
    }

    public static boolean isRealTimeMode(Level level) {
        return isActive(level)
                && !MainMenuClient.isMenuActive()
                && EigeneZeit.currentTicks() < 0L;
    }

    public static Instant serverNow() {
        return Instant.ofEpochMilli(System.currentTimeMillis() + clockOffsetMs);
    }

    /** Evaluates the current solar state for the active player position (or custom /zeit override). */
    public static ClientRealSolarModel.SolarState currentSolarState(ClientLevel level) {
        long customTicks = EigeneZeit.currentTicks();
        ClientGeoProjection.LatLon latLon = playerLatLon();
        ClientRealSolarModel.SolarState real = ClientRealSolarModel.compute(serverNow(), latLon.lat(), latLon.lon());

        if (customTicks >= 0L || MainMenuClient.isMenuActive()) {
            long ticks = MainMenuClient.isMenuActive() ? 6000L : customTicks;
            return ClientRealSolarModel.syntheticFromTicks(ticks, real.lunarPhase(), real.lunarIllumination());
        }
        return real;
    }

    public static ClientGeoProjection.LatLon playerLatLon() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            return ClientGeoProjection.toLatLon(mc.player.getX(), mc.player.getZ(), originLat, originLon);
        }
        return new ClientGeoProjection.LatLon(originLat, originLon);
    }

    public static long resolveRealDayTime(long referenceDayTime) {
        ClientGeoProjection.LatLon latLon = playerLatLon();
        ClientRealSolarModel.SolarState solar = ClientRealSolarModel.compute(serverNow(), latLon.lat(), latLon.lon());
        return ClientRealSolarModel.equivalentDayTime(solar, referenceDayTime);
    }

    public static void tick(ClientLevel level) {
        if (!isActive(level)) {
            return;
        }
        boolean inMenu = MainMenuClient.isMenuActive();
        float goalRain = (realWeatherEnabled && !inMenu) ? targetRain : 0.0f;
        float goalThunder = (realWeatherEnabled && !inMenu) ? targetThunder : 0.0f;
        float goalClouds = (realWeatherEnabled && !inMenu) ? targetClouds : 0.10f;
        float goalFog = (realWeatherEnabled && !inMenu) ? targetFog : 0.0f;

        currentRain = moveToward(currentRain, goalRain, WEATHER_LERP_PER_TICK);
        currentThunder = moveToward(currentThunder, goalThunder, WEATHER_LERP_PER_TICK);
        currentClouds = moveToward(currentClouds, goalClouds, WEATHER_LERP_PER_TICK);
        currentFog = moveToward(currentFog, goalFog, WEATHER_LERP_PER_TICK);

        if (realWeatherEnabled) {
            level.setRainLevel(currentRain);
            level.setThunderLevel(currentThunder);
            level.getLevelData().setRaining(currentRain > 0.2f);
        }

        if (realWeatherEnabled && !inMenu && currentThunder > 0.25f) {
            tickClientThunder(level);
        }
    }

    private static void tickClientThunder(ClientLevel level) {
        if (--nextThunderTickDelay > 0) {
            return;
        }
        int baseInterval = (int) Mth.lerp(currentThunder, 500, 140);
        nextThunderTickDelay = baseInterval + THUNDER_RNG.nextInt(baseInterval);
        level.setSkyFlashTime(2);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            double angle = THUNDER_RNG.nextDouble() * Math.PI * 2.0;
            double dist = 24.0 + THUNDER_RNG.nextDouble() * 48.0;
            double sx = mc.player.getX() + Math.cos(angle) * dist;
            double sz = mc.player.getZ() + Math.sin(angle) * dist;
            level.playLocalSound(sx, mc.player.getY() + 16.0, sz,
                    SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.WEATHER,
                    0.45f + 0.45f * currentThunder, 0.8f + THUNDER_RNG.nextFloat() * 0.2f, false);
        }
    }

    public static float rainLevel() {
        return MainMenuClient.isMenuActive() ? 0.0f : currentRain;
    }

    public static float thunderLevel() {
        return MainMenuClient.isMenuActive() ? 0.0f : currentThunder;
    }

    public static float cloudCover() {
        return MainMenuClient.isMenuActive() ? 0.10f : currentClouds;
    }

    public static float fogDensity() {
        return MainMenuClient.isMenuActive() ? 0.0f : currentFog;
    }

    public static float temperatureC() {
        return targetTemp;
    }

    public static boolean hasPrecipitation() {
        return precipitationType != 0 && currentRain > 0.02f;
    }

    public static Biome.Precipitation precipitationAt(BlockPos pos) {
        return switch (precipitationType) {
            case 2 -> Biome.Precipitation.SNOW;
            case 3 -> ((pos.getX() * 31 + pos.getZ() * 17) & 1) == 0
                    ? Biome.Precipitation.SNOW : Biome.Precipitation.RAIN;
            case 1 -> Biome.Precipitation.RAIN;
            default -> Biome.Precipitation.NONE;
        };
    }

    private static float moveToward(float current, float target, float maxDelta) {
        float diff = target - current;
        if (Math.abs(diff) <= maxDelta) return target;
        return current + Math.copySign(maxDelta, diff);
    }

    private static float finiteOr(float value, float fallback) {
        return Float.isFinite(value) ? value : fallback;
    }
}
