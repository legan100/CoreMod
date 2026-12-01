package de.niconagel.coremod.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Clientseitiges BlockEntity-Gegenstück für {@code coremod:window_light}; hält synchronisierte Konfiguration fürs Pick-Block. */
public class ClientWindowLightBlockEntity extends BlockEntity {

    private CompoundTag configTag = new CompoundTag();

    public ClientWindowLightBlockEntity(BlockPos pos, BlockState state) {
        super(ClientWindowLight.blockEntityType(), pos, state);
    }

    public CompoundTag copyConfigTag() {
        return configTag.copy();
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
    }
}
