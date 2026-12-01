package de.niconagel.coremod.client;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;

/**
 * Registriert {@code coremod:window_light} auf dem Client (falls nur {@code coremod_client} geladen ist)
 * und fügt es dem Operator-Utilities-Tab im Kreativinventar hinzu.
 */
public final class ClientWindowLight {

    private static final String COREMOD_ID = "coremod";
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(COREMOD_ID, "window_light");

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(COREMOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(COREMOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, COREMOD_ID);

    private static final DeferredBlock<ClientWindowLightBlock> BLOCK = BLOCKS.register(
            "window_light",
            () -> new ClientWindowLightBlock(BlockBehaviour.Properties.of()
                    .strength(0.3F, 6.0F)
                    .sound(SoundType.GLASS)
                    .mapColor(state -> state.getValue(ClientWindowLightBlock.LIT) ? MapColor.COLOR_YELLOW : MapColor.COLOR_BLACK)
                    .lightLevel(state -> state.getValue(ClientWindowLightBlock.LIT) ? state.getValue(ClientWindowLightBlock.LEVEL) : 0))
    );

    private static final DeferredItem<BlockItem> ITEM = ITEMS.register(
            "window_light",
            () -> new BlockItem(BLOCK.get(), new Item.Properties().rarity(Rarity.EPIC)) {
                @Override
                public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                    tooltip.add(Component.translatable("block.coremod.window_light.desc1").withStyle(ChatFormatting.GRAY));
                    tooltip.add(Component.translatable("block.coremod.window_light.desc2").withStyle(ChatFormatting.DARK_GRAY));
                    CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
                    if (customData != null) {
                        CompoundTag tag = customData.copyTag();
                        if (tag.contains("MaxLight")) {
                            tooltip.add(Component.literal("Light: " + tag.getInt("MinLight") + "-" + tag.getInt("MaxLight")
                                            + " | Night Off: " + tag.getInt("NightOffChance") + "%"
                                            + " | Delay: " + tag.getInt("DelaySeconds") + "s")
                                    .withStyle(ChatFormatting.GOLD));
                        }
                    }
                }
            }
    );

    private static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ClientWindowLightBlockEntity>> BLOCK_ENTITY =
            BLOCK_ENTITIES.register(
                    "window_light",
                    () -> BlockEntityType.Builder.of(ClientWindowLightBlockEntity::new, BLOCK.get()).build(null)
            );

    private ClientWindowLight() {
    }

    static void init(IEventBus modBus) {
        if (!ModList.get().isLoaded(COREMOD_ID)) {
            BLOCKS.register(modBus);
            ITEMS.register(modBus);
            BLOCK_ENTITIES.register(modBus);
        }
        modBus.addListener(ClientWindowLight::onBuildCreativeTab);
    }

    private static void onBuildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() != CreativeModeTabs.OP_BLOCKS || !event.hasPermissions()) {
            return;
        }
        Item windowLight = item();
        if (windowLight == Items.AIR) {
            return;
        }
        ItemStack stack = new ItemStack(windowLight);
        ItemStack lightZero = LightBlock.setLightOnStack(new ItemStack(Items.LIGHT), 0);
        if (event.getParentEntries().contains(lightZero)) {
            event.insertAfter(lightZero, stack, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
        } else {
            event.accept(stack);
        }
    }

    public static Item item() {
        return BuiltInRegistries.ITEM.get(ID);
    }

    @SuppressWarnings("unchecked")
    static BlockEntityType<ClientWindowLightBlockEntity> blockEntityType() {
        return (BlockEntityType<ClientWindowLightBlockEntity>) BuiltInRegistries.BLOCK_ENTITY_TYPE.get(ID);
    }
}
