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
import java.util.List;
import java.util.Random;

/**
 * Speichert Konfiguration eines {@link WindowLightBlock}s und synchronisiert sie an Clients;
 * die Simulation und Zustandsschaltung laufen clientseitig anhand der Client-Tageszeit.
 */
public class WindowLightBlockEntity extends BlockEntity {

    private WindowLightSimulation.Config config = WindowLightSimulation.Config.DEFAULT;
    private final WindowLightSimulation.State sim = new WindowLightSimulation.State();
    private final Random rng = new Random();
    private boolean explicitConfigReset;

    public WindowLightBlockEntity(BlockPos pos, BlockState state) {
        super(CoremodBlocks.WINDOW_LIGHT_ENTITY.get(), pos, state);
    }

    public WindowLightSimulation.Config getConfig() {
        return config;
    }

    public void setConfig(WindowLightSimulation.Config config) {
        this.config = config.clamped();
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public void setClientConfig(WindowLightSimulation.Config config) {
        WindowLightSimulation.Config clamped = config.clamped();
        if (!clamped.equals(this.config)) {
            this.config = clamped;
            this.sim.initialized = false;
            this.explicitConfigReset = false;
        }
    }

    public static void clientTick(Level level, BlockPos pos, BlockState state, WindowLightBlockEntity be) {
        if (!level.isClientSide) return;

        long gameTime = level.getGameTime();
        long dayTime = level.getDayTime();

        if (be.sim.initialized) {
            applyBlockState(level, pos, state, be.sim.lit ? be.sim.intensity : 0);
        }

        boolean timeJumped = !be.sim.initialized || Math.abs(dayTime - be.sim.lastDayTime) > WindowLightSimulation.TIME_JUMP_THRESHOLD;
        boolean pendingReady = be.sim.hasPending && gameTime >= be.sim.pendingAtGameTime;
        if (!timeJumped && !pendingReady && (gameTime + Math.floorMod(pos.asLong(), 20L)) % 20L != 0L) {
            return;
        }

        Block windowBlock = state.getBlock();
        List<BlockPos> group = WindowLightSimulation.findConnectedWindow(
                pos,
                p -> level.isLoaded(p) && level.getBlockState(p).is(windowBlock)
        );
        if (group.isEmpty()) {
            return;
        }

        BlockPos leaderPos = group.getFirst();
        if (pos.equals(leaderPos)) {
            evaluateAsLeader(level, pos, be, group, dayTime, gameTime);
            return;
        }

        if (level.getBlockEntity(leaderPos) instanceof WindowLightBlockEntity leaderBe) {
            boolean leaderNeedsEval = !leaderBe.sim.initialized
                    || Math.abs(dayTime - leaderBe.sim.lastDayTime) > WindowLightSimulation.TIME_JUMP_THRESHOLD;
            if (leaderNeedsEval) {
                evaluateAsLeader(level, leaderPos, leaderBe, group, dayTime, gameTime);
            } else {
                int leaderLevel = leaderBe.sim.lit ? leaderBe.sim.intensity : 0;
                applyBlockState(level, pos, state, leaderLevel);
                be.syncFromLeader(leaderBe.sim.lit, leaderBe.sim.intensity, leaderBe.sim.lastDayTime);
            }
        }
    }

    private static void evaluateAsLeader(Level level, BlockPos leaderPos, WindowLightBlockEntity leaderBe,
                                         List<BlockPos> group, long dayTime, long gameTime) {
        if (!leaderBe.sim.initialized && !leaderBe.explicitConfigReset) {
            for (BlockPos memberPos : group) {
                if (!memberPos.equals(leaderPos)
                        && level.getBlockEntity(memberPos) instanceof WindowLightBlockEntity memberBe
                        && memberBe.sim.initialized
                        && memberBe.config.equals(leaderBe.config)
                        && Math.abs(dayTime - memberBe.sim.lastDayTime) <= WindowLightSimulation.TIME_JUMP_THRESHOLD) {
                    leaderBe.sim.copyFrom(memberBe.sim);
                    break;
                }
            }
        }
        leaderBe.explicitConfigReset = false;

        int targetLevel = WindowLightSimulation.tick(
                leaderBe.sim,
                leaderPos.asLong(),
                dayTime,
                gameTime,
                leaderBe.config,
                leaderBe.rng
        );

        for (BlockPos memberPos : group) {
            BlockState memberState = level.getBlockState(memberPos);
            applyBlockState(level, memberPos, memberState, targetLevel);
            if (!memberPos.equals(leaderPos)
                    && level.getBlockEntity(memberPos) instanceof WindowLightBlockEntity memberBe) {
                memberBe.syncFromLeader(leaderBe.sim.lit, leaderBe.sim.intensity, dayTime);
            }
        }
    }

    private void syncFromLeader(boolean lit, int intensity, long dayTime) {
        sim.initialized = true;
        sim.lit = lit;
        sim.intensity = intensity;
        sim.lastDayTime = dayTime;
        sim.hasPending = false;
        explicitConfigReset = false;
    }

    private static void applyBlockState(Level level, BlockPos pos, BlockState state, int targetLevel) {
        if (!state.hasProperty(WindowLightBlock.LIT) || !state.hasProperty(WindowLightBlock.LEVEL)) {
            return;
        }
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
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        WindowLightSimulation.Config loaded = WindowLightSimulation.Config.readFromTag(tag);
        if (!loaded.equals(this.config)) {
            this.config = loaded;
            this.sim.initialized = false;
            this.explicitConfigReset = true;
        }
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
