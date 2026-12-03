package de.niconagel.coremod.environment;

import de.niconagel.coremod.mainmenu.MainMenu;
import de.niconagel.coremod.mainmenu.MainMenuNetwork;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Synchronizes UTC reference time, projection origin, and per-player real-world weather
 * based on each player's Minecraft coordinates.
 */
@EventBusSubscriber(value = Dist.DEDICATED_SERVER)
public final class EnvironmentSyncController {

    private static final int CHECK_INTERVAL_TICKS = 20;
    private static final long MAX_SYNC_AGE_MS = 5_000L;
    private static final double MIN_MOVE_BLOCKS_SQR = 200.0 * 200.0;

    private record SyncedState(double x, double z, WeatherSnapshot weather, long sentAtMs, boolean inMenu) {
    }

    private static final Map<UUID, SyncedState> LAST_SYNCED = new ConcurrentHashMap<>();
    private static final Map<UUID, WeatherSnapshot> PLAYER_OVERRIDES = new ConcurrentHashMap<>();

    private EnvironmentSyncController() {
    }

    public static void setPlayerOverride(UUID uuid, @Nullable WeatherSnapshot override) {
        if (override == null) {
            PLAYER_OVERRIDES.remove(uuid);
        } else {
            PLAYER_OVERRIDES.put(uuid, override.clamped());
        }
        LAST_SYNCED.remove(uuid);
    }

    @Nullable
    public static WeatherSnapshot getPlayerOverride(UUID uuid) {
        return PLAYER_OVERRIDES.get(uuid);
    }

    /** Returns the effective weather snapshot currently applicable at {@code player}'s position. */
    public static WeatherSnapshot currentWeatherFor(ServerPlayer player) {
        if (MainMenu.isInMenu(player)) {
            return WeatherSnapshot.CLEAR;
        }
        WeatherSnapshot override = PLAYER_OVERRIDES.get(player.getUUID());
        if (override != null) {
            return override;
        }
        WeatherConfig.Config config = WeatherConfig.get();
        if (!config.enabled() || player.level().dimension() != Level.OVERWORLD) {
            return WeatherSnapshot.CLEAR;
        }
        GeoProjection.LatLon latLon = GeoProjection.toLatLon(player.getX(), player.getZ());
        return RealWeatherService.getInstance().sample(latLon.lat(), latLon.lon(), Instant.now(), config);
    }

    @SubscribeEvent
    public static void onPlayerJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncPlayer(player, true);
        }
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncPlayer(player, true);
        }
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncPlayer(player, true);
        }
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID uuid = event.getEntity().getUUID();
        LAST_SYNCED.remove(uuid);
        PLAYER_OVERRIDES.remove(uuid);
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % CHECK_INTERVAL_TICKS != 0) {
            return;
        }
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            syncPlayer(player, false);
        }
    }

    public static void syncPlayer(ServerPlayer player, boolean force) {
        if (!player.connection.hasChannel(MainMenuNetwork.EnvironmentSync.TYPE)) {
            return;
        }
        boolean inMenu = MainMenu.isInMenu(player);
        WeatherSnapshot snapshot = currentWeatherFor(player);
        long nowMs = System.currentTimeMillis();

        if (!force) {
            SyncedState prev = LAST_SYNCED.get(player.getUUID());
            if (prev != null && prev.inMenu() == inMenu) {
                double dx = player.getX() - prev.x();
                double dz = player.getZ() - prev.z();
                boolean movedFar = (dx * dx + dz * dz) >= MIN_MOVE_BLOCKS_SQR;
                boolean expired = (nowMs - prev.sentAtMs()) >= MAX_SYNC_AGE_MS;
                boolean weatherChanged = differs(prev.weather(), snapshot);
                if (!movedFar && !expired && !weatherChanged) {
                    return;
                }
            }
        }

        LAST_SYNCED.put(player.getUUID(), new SyncedState(player.getX(), player.getZ(), snapshot, nowMs, inMenu));
        PacketDistributor.sendToPlayer(player, new MainMenuNetwork.EnvironmentSync(
                nowMs,
                GeoProjection.ORIGIN_LAT,
                GeoProjection.ORIGIN_LON,
                WeatherConfig.get().enabled(),
                snapshot.rainLevel(),
                snapshot.thunderLevel(),
                snapshot.cloudCover(),
                snapshot.fogDensity(),
                snapshot.temperatureC(),
                snapshot.precipitationType().id()
        ));
    }

    private static boolean differs(WeatherSnapshot a, WeatherSnapshot b) {
        return a.precipitationType() != b.precipitationType()
                || Math.abs(a.rainLevel() - b.rainLevel()) >= 0.02f
                || Math.abs(a.thunderLevel() - b.thunderLevel()) >= 0.02f
                || Math.abs(a.cloudCover() - b.cloudCover()) >= 0.03f
                || Math.abs(a.fogDensity() - b.fogDensity()) >= 0.02f;
    }
}
