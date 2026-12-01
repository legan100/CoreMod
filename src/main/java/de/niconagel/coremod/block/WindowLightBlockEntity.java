package de.niconagel.coremod.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Random;

/**
 * Speichert Konfiguration und Simulationszustand eines {@link WindowLightBlock}s und passt dessen
 * Zustand (an/aus und Lichtstärke) automatisch an den Tagesverlauf an.
 */
public class WindowLightBlockEntity extends BlockEntity {

    private WindowLightSimulation.Config config = WindowLightSimulation.Config.DEFAULT;
    private final WindowLightSimulation.State sim = new WindowLightSimulation.State();
    private final Random rng = new Random();

    public WindowLightBlockEntity(BlockPos pos, BlockState state) {
        super(CoremodBlocks.WINDOW_LIGHT_ENTITY.get(), pos, state);
    }

    public WindowLightSimulation.Config getConfig() {
        return config;
    }

    public void setConfig(WindowLightSimulation.Config config, boolean reevaluateImmediately) {
        this.config = config.clamped();
        if (reevaluateImmediately && level != null && !level.isClientSide) {
            sim.initialized = false;
            int targetLevel = WindowLightSimulation.tick(
                    sim,
                    worldPosition.asLong(),
                    level.getDayTime(),
                    level.getGameTime(),
                    this.config,
                    rng
            );
            applyBlockState(level, worldPosition, getBlockState(), targetLevel);
        }
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, WindowLightBlockEntity be) {
        if (level.isClientSide) return;

        long gameTime = level.getGameTime();
        if (be.sim.initialized && !be.sim.hasPending && (gameTime + Math.floorMod(pos.asLong(), 20L)) % 20L != 0L) {
            return;
        }

        int targetLevel = WindowLightSimulation.tick(
                be.sim,
                pos.asLong(),
                level.getDayTime(),
                gameTime,
                be.config,
                be.rng
        );

        applyBlockState(level, pos, state, targetLevel);
    }

    private static void applyBlockState(Level level, BlockPos pos, BlockState state, int targetLevel) {
        boolean targetLit = targetLevel > 0;
        int clampedLevel = Math.clamp(targetLevel, 0, 15);
        if (state.getValue(WindowLightBlock.LIT) != targetLit || state.getValue(WindowLightBlock.LEVEL) != clampedLevel) {
            level.setBlock(pos, state.setValue(WindowLightBlock.LIT, targetLit).setValue(WindowLightBlock.LEVEL, clampedLevel), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        config.writeToTag(tag);
        tag.putBoolean("Initialized", sim.initialized);
        tag.putBoolean("Lit", sim.lit);
        tag.putInt("SimIntensity", sim.intensity);
        tag.putLong("LastDayTime", sim.lastDayTime);
        tag.putLong("HoldUntil", sim.holdUntilGameTime);
        tag.putBoolean("HasPending", sim.hasPending);
        tag.putBoolean("PendingLit", sim.pendingLit);
        tag.putLong("PendingAt", sim.pendingAtGameTime);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        config = WindowLightSimulation.Config.readFromTag(tag);
        sim.initialized = tag.getBoolean("Initialized");
        sim.lit = tag.getBoolean("Lit");
        sim.intensity = tag.getInt("SimIntensity");
        sim.lastDayTime = tag.getLong("LastDayTime");
        sim.holdUntilGameTime = tag.getLong("HoldUntil");
        sim.hasPending = tag.getBoolean("HasPending");
        sim.pendingLit = tag.getBoolean("PendingLit");
        sim.pendingAtGameTime = tag.getLong("PendingAt");
        sim.nextCheckGameTime = 0L;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        config.writeToTag(tag);
        return tag;
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
