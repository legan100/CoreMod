package de.niconagel.coremod.listener;

import de.niconagel.coremod.environment.GeoProjection;
import de.niconagel.coremod.environment.RealSolarModel;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.time.Instant;

/**
 * Keeps the server Overworld {@code dayTime} synchronized with real solar progression
 * at Minecraft {@code (0, 0)} ({@link GeoProjection#ORIGIN_LAT}, {@link GeoProjection#ORIGIN_LON}).
 * <p>
 * Clients connected with {@code coremod_client} further refine time & lighting per player coordinates.
 */
@EventBusSubscriber(value = Dist.DEDICATED_SERVER)
public class RealTimeMinecraftDay {

    private static final long UPDATE_TICKS = 100;
    private static long lastTick = -1;

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        ServerLevel level = event.getServer().overworld();
        if (level == null) return;

        long tick = level.getGameTime();
        if (lastTick != -1 && tick - lastTick < UPDATE_TICKS) return;

        lastTick = tick;
        update(level);
    }

    private static void update(ServerLevel level) {
        RealSolarModel.SolarState solar = RealSolarModel.compute(
                Instant.now(),
                GeoProjection.ORIGIN_LAT,
                GeoProjection.ORIGIN_LON
        );
        long targetDayTime = RealSolarModel.equivalentDayTime(solar, level.getDayTime());
        level.setDayTime(targetDayTime);
    }
}
