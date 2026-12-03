package de.niconagel.coremod.block;

import de.niconagel.coremod.Coremod;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;

/** Registriert serverseitige Blöcke, Items und BlockEntities von CoreMod. */
public final class CoremodBlocks {

    public static final String WINDOW_LIGHT_ID = "window_light";

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Coremod.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Coremod.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Coremod.MOD_ID);

    public static final DeferredBlock<WindowLightBlock> WINDOW_LIGHT = BLOCKS.register(
            WINDOW_LIGHT_ID,
            () -> new WindowLightBlock(BlockBehaviour.Properties.of()
                    .strength(0.3F, 6.0F)
                    .sound(SoundType.GLASS)
                    .mapColor(state -> state.getValue(WindowLightBlock.LIT) ? MapColor.COLOR_YELLOW : MapColor.COLOR_BLACK)
                    .lightLevel(state -> state.getValue(WindowLightBlock.LIT) ? state.getValue(WindowLightBlock.LEVEL) : 0))
    );

    public static final DeferredItem<BlockItem> WINDOW_LIGHT_ITEM = ITEMS.register(
            WINDOW_LIGHT_ID,
            () -> new BlockItem(WINDOW_LIGHT.get(), new Item.Properties().rarity(Rarity.EPIC)) {
                @Override
                public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                    WindowLightSimulation.appendTooltip(stack, tooltip);
                }
            }
    );

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<WindowLightBlockEntity>> WINDOW_LIGHT_ENTITY =
            BLOCK_ENTITIES.register(
                    WINDOW_LIGHT_ID,
                    () -> BlockEntityType.Builder.of(WindowLightBlockEntity::new, WINDOW_LIGHT.get()).build(null)
            );

    private CoremodBlocks() {
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
    }
}
