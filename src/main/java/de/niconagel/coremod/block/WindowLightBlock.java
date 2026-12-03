package de.niconagel.coremod.block;

import com.mojang.serialization.MapCodec;
import de.niconagel.coremod.api.Permissions;
import de.niconagel.coremod.mainmenu.MainMenu;
import de.niconagel.coremod.mainmenu.MainMenuNetwork;
import de.niconagel.coremod.permission.PermissionManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;

/**
 * Solider Fenster-Lichtblock, der je nach Tageszeit und eigener Konfiguration an- und ausgeht.
 * Rechtsklick öffnet im Kreativmodus das Konfigurationsmenü.
 */
public class WindowLightBlock extends Block implements EntityBlock {

    public static final MapCodec<WindowLightBlock> CODEC = simpleCodec(WindowLightBlock::new);
    public static final BooleanProperty LIT = BlockStateProperties.LIT;
    public static final IntegerProperty LEVEL = BlockStateProperties.LEVEL;

    public WindowLightBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(LIT, false)
                .setValue(LEVEL, 0));
    }

    @Override
    protected MapCodec<WindowLightBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LIT, LEVEL);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (!player.getAbilities().instabuild && !player.canUseGameMasterBlocks()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer serverPlayer) || MainMenu.isInMenu(serverPlayer)) {
            return InteractionResult.FAIL;
        }
        if (PermissionManager.isDenied(serverPlayer, Permissions.BLOCK_PLACE, pos)) {
            serverPlayer.displayClientMessage(Component.literal("Hier darfst du nicht bauen.").withStyle(ChatFormatting.RED), true);
            return InteractionResult.FAIL;
        }

        WindowLightSimulation.Config config = level.getBlockEntity(pos) instanceof WindowLightBlockEntity be
                ? be.getConfig()
                : WindowLightSimulation.Config.DEFAULT;

        PacketDistributor.sendToPlayer(serverPlayer, new MainMenuNetwork.OpenWindowLightConfig(
                pos,
                config.minLight(),
                config.maxLight(),
                config.nightOffChance(),
                config.eveningOnChance(),
                config.toggleChance(),
                config.delaySeconds()
        ));
        return InteractionResult.CONSUME;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        WindowLightSimulation.Config resolved = null;
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData != null) {
            CompoundTag tag = customData.copyTag();
            if (WindowLightSimulation.Config.hasConfigTag(tag)) {
                resolved = WindowLightSimulation.Config.readFromTag(tag);
            }
        }
        if (level.isClientSide) {
            if (resolved != null && level.getBlockEntity(pos) instanceof WindowLightBlockEntity be) {
                be.setClientConfig(resolved);
            }
            return;
        }
        if (resolved == null) {
            resolved = placer instanceof ServerPlayer serverPlayer
                    ? MainMenuNetwork.getSavedWindowLightConfig(serverPlayer.getUUID())
                    : WindowLightSimulation.Config.DEFAULT;
        }
        if (level.getBlockEntity(pos) instanceof WindowLightBlockEntity be) {
            be.setConfig(resolved);
        }
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        ItemStack stack = super.getCloneItemStack(level, pos, state);
        if (level.getBlockEntity(pos) instanceof WindowLightBlockEntity be) {
            CompoundTag tag = new CompoundTag();
            be.getConfig().writeToTag(tag);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
        return stack;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new WindowLightBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (!level.isClientSide || type != CoremodBlocks.WINDOW_LIGHT_ENTITY.get()) {
            return null;
        }
        return (lvl, pos, st, be) -> WindowLightBlockEntity.clientTick(lvl, pos, st, (WindowLightBlockEntity) be);
    }
}
