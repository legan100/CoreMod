package de.niconagel.coremod.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Registriert {@code coremod:window_light} auf dem Client (falls nur {@code coremod_client} geladen ist),
 * fügt 5 Standard-Konfigurationen ins Kreativinventar hinzu und merkt per Mittelklick kopierte Einstellungen.
 */
public final class ClientWindowLight {

    private static final String COREMOD_ID = "coremod";
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(COREMOD_ID, "window_light");

    private static volatile ClientWindowLightSimulation.Config savedConfig = ClientWindowLightSimulation.Config.DEFAULT;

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
                    ClientWindowLightSimulation.appendTooltip(stack, tooltip);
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
        NeoForge.EVENT_BUS.addListener(ClientWindowLight::onInteractionKey);
        NeoForge.EVENT_BUS.addListener(ClientWindowLight::onLogout);
    }

    public static ClientWindowLightSimulation.Config getSavedConfig() {
        return savedConfig;
    }

    public static void setSavedConfig(ClientWindowLightSimulation.Config config) {
        savedConfig = config.clamped();
    }

    private static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        savedConfig = ClientWindowLightSimulation.Config.DEFAULT;
    }

    private static void onInteractionKey(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isPickBlock()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        BlockPos pos = hit.getBlockPos();
        if (!mc.level.getBlockState(pos).is(block())) {
            return;
        }
        ClientWindowLightSimulation.Config config = readConfigFromBlockEntity(mc.level, pos);
        if (config == null) {
            return;
        }
        setSavedConfig(config);
        if (mc.getConnection() != null && mc.getConnection().hasChannel(CoremodClient.SaveCopiedWindowLightConfig.TYPE)) {
            PacketDistributor.sendToServer(new CoremodClient.SaveCopiedWindowLightConfig(
                    new CoremodClient.WindowLightSettings(
                            config.minLight(), config.maxLight(), config.nightOffChance(),
                            config.eveningOnChance(), config.toggleChance(), config.delaySeconds()
                    )
            ));
        }
        mc.player.displayClientMessage(
                Component.translatable("coremod.window_light.copied").withStyle(ChatFormatting.GREEN),
                true
        );
    }

    @Nullable
    private static ClientWindowLightSimulation.Config readConfigFromBlockEntity(Level level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) {
            return null;
        }
        if (be instanceof ClientWindowLightBlockEntity cbe) {
            return cbe.getConfig();
        }
        CompoundTag tag = be.saveWithoutMetadata(level.registryAccess());
        return ClientWindowLightSimulation.Config.readFromTag(tag);
    }

    private static void onBuildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() != CreativeModeTabs.OP_BLOCKS || !event.hasPermissions()) {
            return;
        }
        Item windowLight = item();
        if (windowLight == Items.AIR) {
            return;
        }
        List<ItemStack> presets = createDefaultPresetStacks(windowLight);
        ItemStack lightZero = LightBlock.setLightOnStack(new ItemStack(Items.LIGHT), 0);
        if (event.getParentEntries().contains(lightZero)) {
            for (int i = presets.size() - 1; i >= 0; i--) {
                event.insertAfter(lightZero, presets.get(i), CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
            }
        } else {
            for (ItemStack stack : presets) {
                event.accept(stack);
            }
        }
    }

    static List<ItemStack> createDefaultPresetStacks(Item windowLight) {
        List<ItemStack> stacks = new ArrayList<>(ClientWindowLightSimulation.DEFAULT_PRESETS.size());
        for (ClientWindowLightSimulation.Preset preset : ClientWindowLightSimulation.DEFAULT_PRESETS) {
            ItemStack stack = new ItemStack(windowLight);
            CompoundTag tag = new CompoundTag();
            preset.config().writeToTag(tag);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            stack.set(DataComponents.ITEM_NAME, Component.translatable(preset.translationKey()));
            stacks.add(stack);
        }
        return stacks;
    }

    public static Block block() {
        return BuiltInRegistries.BLOCK.get(ID);
    }

    public static Item item() {
        return BuiltInRegistries.ITEM.get(ID);
    }

    @SuppressWarnings("unchecked")
    static BlockEntityType<ClientWindowLightBlockEntity> blockEntityType() {
        return (BlockEntityType<ClientWindowLightBlockEntity>) BuiltInRegistries.BLOCK_ENTITY_TYPE.get(ID);
    }
}
