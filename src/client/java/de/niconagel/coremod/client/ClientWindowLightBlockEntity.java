package de.niconagel.coremod.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Random;

/**
 * Clientseitiges BlockEntity-Gegenstück für {@code coremod:window_light};
 * hält synchronisierte Konfiguration fürs Pick-Block und simuliert Tag/Nacht-Schaltung anhand der Client-Zeit.
 */
public class ClientWindowLightBlockEntity extends BlockEntity {

    private ClientWindowLightSimulation.Config config = ClientWindowLightSimulation.Config.DEFAULT;
    private CompoundTag configTag = new CompoundTag();
    private final ClientWindowLightSimulation.State sim = new ClientWindowLightSimulation.State();
    private final Random rng = new Random();
    private boolean explicitConfigReset;

    public ClientWindowLightBlockEntity(BlockPos pos, BlockState state) {
        super(ClientWindowLight.blockEntityType(), pos, state);
    }

    public ClientWindowLightSimulation.Config getConfig() {
        return config;
    }

    public CompoundTag copyConfigTag() {
        if (configTag.isEmpty()) {
            CompoundTag tag = new CompoundTag();
            config.writeToTag(tag);
            return tag;
        }
        return configTag.copy();
    }

    public void setConfigFromClient(ClientWindowLightSimulation.Config newConfig) {
        ClientWindowLightSimulation.Config clamped = newConfig.clamped();
        CompoundTag tag = new CompoundTag();
        clamped.writeToTag(tag);
        this.configTag = tag;
        if (!clamped.equals(this.config)) {
            this.config = clamped;
            this.sim.initialized = false;
            this.explicitConfigReset = false;
        }
    }

    public static void clientTick(Level level, BlockPos pos, BlockState state, ClientWindowLightBlockEntity be) {
        if (!level.isClientSide) return;

        long gameTime = level.getGameTime();
        long dayTime = level.getDayTime();

        if (be.sim.initialized) {
            applyBlockState(level, pos, state, be.sim.lit ? be.sim.intensity : 0);
        }

        boolean timeJumped = !be.sim.initialized || Math.abs(dayTime - be.sim.lastDayTime) > ClientWindowLightSimulation.TIME_JUMP_THRESHOLD;
        boolean pendingReady = be.sim.hasPending && gameTime >= be.sim.pendingAtGameTime;
        if (!timeJumped && !pendingReady && (gameTime + Math.floorMod(pos.asLong(), 20L)) % 20L != 0L) {
            return;
        }

        Block windowBlock = state.getBlock();
        List<BlockPos> group = ClientWindowLightSimulation.findConnectedWindow(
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

        if (level.getBlockEntity(leaderPos) instanceof ClientWindowLightBlockEntity leaderBe) {
            boolean leaderNeedsEval = !leaderBe.sim.initialized
                    || Math.abs(dayTime - leaderBe.sim.lastDayTime) > ClientWindowLightSimulation.TIME_JUMP_THRESHOLD;
            if (leaderNeedsEval) {
                evaluateAsLeader(level, leaderPos, leaderBe, group, dayTime, gameTime);
            } else {
                int leaderLevel = leaderBe.sim.lit ? leaderBe.sim.intensity : 0;
                applyBlockState(level, pos, state, leaderLevel);
                be.syncFromLeader(leaderBe.sim.lit, leaderBe.sim.intensity, leaderBe.sim.lastDayTime);
            }
        }
    }

    private static void evaluateAsLeader(Level level, BlockPos leaderPos, ClientWindowLightBlockEntity leaderBe,
                                         List<BlockPos> group, long dayTime, long gameTime) {
        if (!leaderBe.sim.initialized && !leaderBe.explicitConfigReset) {
            for (BlockPos memberPos : group) {
                if (!memberPos.equals(leaderPos)
                        && level.getBlockEntity(memberPos) instanceof ClientWindowLightBlockEntity memberBe
                        && memberBe.sim.initialized
                        && memberBe.config.equals(leaderBe.config)
                        && Math.abs(dayTime - memberBe.sim.lastDayTime) <= ClientWindowLightSimulation.TIME_JUMP_THRESHOLD) {
                    leaderBe.sim.copyFrom(memberBe.sim);
                    break;
                }
            }
        }
        leaderBe.explicitConfigReset = false;

        int targetLevel = ClientWindowLightSimulation.tick(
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
                    && level.getBlockEntity(memberPos) instanceof ClientWindowLightBlockEntity memberBe) {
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
        if (!state.hasProperty(ClientWindowLightBlock.LIT) || !state.hasProperty(ClientWindowLightBlock.LEVEL)) {
            return;
        }
        boolean targetLit = targetLevel > 0;
        int clampedLevel = Math.clamp(targetLevel, 0, 15);
        if (state.getValue(ClientWindowLightBlock.LIT) != targetLit || state.getValue(ClientWindowLightBlock.LEVEL) != clampedLevel) {
            level.setBlock(pos, state.setValue(ClientWindowLightBlock.LIT, targetLit).setValue(ClientWindowLightBlock.LEVEL, clampedLevel), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        CompoundTag extracted = new CompoundTag();
        for (String key : new String[]{"MinLight", "MaxLight", "NightOffChance", "EveningOnChance", "ToggleChance", "DelaySeconds"}) {
            if (tag.contains(key)) {
                extracted.putInt(key, tag.getInt(key));
            }
        }
        this.configTag = extracted;
        ClientWindowLightSimulation.Config loaded = ClientWindowLightSimulation.Config.readFromTag(extracted);
        if (!loaded.equals(this.config)) {
            this.config = loaded;
            this.sim.initialized = false;
            this.explicitConfigReset = true;
        }
    }
}
