package de.niconagel.coremod.permission;

import com.mojang.brigadier.tree.CommandNode;
import com.mojang.logging.LogUtils;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.entity.BaseEntity;
import com.sk89q.worldedit.entity.Entity;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.neoforge.CommandWrapper;
import com.sk89q.worldedit.neoforge.NeoForgePermissionsProvider;
import com.sk89q.worldedit.neoforge.NeoForgeWorld;
import com.sk89q.worldedit.neoforge.NeoForgeWorldEdit;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.util.Location;
import com.sk89q.worldedit.util.eventbus.Subscribe;
import com.sk89q.worldedit.util.formatting.text.TextComponent;
import com.sk89q.worldedit.world.biome.BiomeType;
import com.sk89q.worldedit.world.block.BlockStateHolder;
import de.niconagel.coremod.api.Permissions;
import de.niconagel.coremod.mainmenu.MainMenu;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * Bindet WorldEdit an CoreMod-Rechte und {@link BuildZones}:
 * <ul>
 *     <li>Rechte-Prüfung über {@link PermissionManager} statt Vanilla-OP/Creative-Check.</li>
 *     <li>Spieler ohne {@link Permissions#BUILD_ANYWHERE} dürfen per WorldEdit nur innerhalb ihrer freigegebenen
 *     Bauzonen Blöcke, Biome oder Entities verändern.</li>
 * </ul>
 * Wird nur geladen, wenn WorldEdit installiert ist.
 */
public final class WorldEditIntegration {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicBoolean EVENT_BUS_REGISTERED = new AtomicBoolean();
    private static final WorldEditIntegration INSTANCE = new WorldEditIntegration();

    private WorldEditIntegration() {
    }

    /** Hängt CoreMod als Rechte-Provider und Extent-Filter in WorldEdit ein. */
    public static void init() {
        if (NeoForgeWorldEdit.inst != null) {
            NeoForgeWorldEdit.inst.setPermissionsProvider(new CoreModPermissionsProvider());
        } else {
            LOGGER.warn("[CoreMod] NeoForgeWorldEdit.inst war beim Serverstart noch null");
        }
        if (EVENT_BUS_REGISTERED.compareAndSet(false, true)) {
            WorldEdit.getInstance().getEventBus().register(INSTANCE);
        }
        LOGGER.info("[CoreMod] WorldEdit-Integration (Rechte & Bauzonen) aktiv");
    }

    public static boolean isWorldEditCommand(CommandNode<CommandSourceStack> node) {
        return node != null && node.getCommand() == CommandWrapper.FAKE_COMMAND;
    }

    public static boolean canRunCommand(@Nullable ServerPlayer player,
                                        Predicate<CommandSourceStack> weRequirement,
                                        CommandSourceStack source) {
        if (player == null || player.isFakePlayer()) {
            return weRequirement.test(source);
        }
        if (MainMenu.isInMenu(player)) {
            return false;
        }
        // Container-Befehle wie /worldedit haben in Piston Condition.TRUE; ohne WorldEdit-Recht trotzdem sperren
        return PermissionManager.hasAnyWithPrefix(player.getUUID(), Permissions.WORLDEDIT_PREFIX)
                && weRequirement.test(source);
    }

    @Subscribe
    public void onEditSession(EditSessionEvent event) {
        EditSession.Stage stage = event.getStage();
        if (stage != EditSession.Stage.BEFORE_HISTORY && stage != EditSession.Stage.BEFORE_CHANGE) {
            return;
        }
        Actor actor = event.getActor();
        if (actor == null || !actor.isPlayer()) {
            return;
        }
        if (event.getWorld() == null) {
            return;
        }

        UUID uuid = actor.getUniqueId();
        if (!MainMenu.isInMenu(uuid) && PermissionManager.has(uuid, Permissions.BUILD_ANYWHERE)) {
            return;
        }

        ResourceKey<Level> dimension = event.getWorld() instanceof NeoForgeWorld nfw
                ? nfw.getWorld().dimension()
                : null;

        BiPredicate<Integer, Integer> allowed = (x, z) ->
                dimension != null
                        && !MainMenu.isInMenu(uuid)
                        && (PermissionManager.has(uuid, Permissions.BLOCK_PLACE) || PermissionManager.has(uuid, Permissions.BLOCK_BREAK))
                        && BuildZones.allows(dimension, x, z, uuid);

        event.setExtent(new BuildZoneExtent(event.getExtent(), allowed, () ->
                actor.printError(TextComponent.of("Blöcke außerhalb deiner freigegebenen Bauzone wurden übersprungen."))));
    }

    private static final class CoreModPermissionsProvider implements NeoForgePermissionsProvider {

        @Override
        public boolean hasPermission(ServerPlayer player, String permission) {
            return player != null
                    && !player.isFakePlayer()
                    && !MainMenu.isInMenu(player)
                    && PermissionManager.has(player.getUUID(), permission);
        }

        @Override
        public void registerPermission(String permission) {
        }
    }

    /** Begrenzt alle schreibenden WorldEdit-Operationen auf die freigegebene Bauzone. */
    static final class BuildZoneExtent extends AbstractDelegateExtent {

        private final BiPredicate<Integer, Integer> allowed;
        private final Runnable onDenied;
        private boolean warned;

        BuildZoneExtent(Extent extent, BiPredicate<Integer, Integer> allowed, Runnable onDenied) {
            super(extent);
            this.allowed = allowed;
            this.onDenied = onDenied;
        }

        private boolean check(int x, int z) {
            if (allowed.test(x, z)) {
                return true;
            }
            if (!warned) {
                warned = true;
                onDenied.run();
            }
            return false;
        }

        @Override
        public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 position, T block) throws WorldEditException {
            if (!check(position.x(), position.z())) {
                return false;
            }
            return super.setBlock(position, block);
        }

        @Override
        public boolean setBiome(BlockVector3 position, BiomeType biome) {
            if (!check(position.x(), position.z())) {
                return false;
            }
            return super.setBiome(position, biome);
        }

        @Override
        @Nullable
        public Entity createEntity(Location location, BaseEntity entity) {
            if (!check(location.getBlockX(), location.getBlockZ())) {
                return null;
            }
            return super.createEntity(location, entity);
        }

        @Override
        public List<? extends Entity> getEntities() {
            return filterEntities(super.getEntities());
        }

        @Override
        public List<? extends Entity> getEntities(Region region) {
            return filterEntities(super.getEntities(region));
        }

        private List<? extends Entity> filterEntities(List<? extends Entity> entities) {
            return entities.stream()
                    .filter(entity -> {
                        Location loc = entity.getLocation();
                        return allowed.test(loc.getBlockX(), loc.getBlockZ());
                    })
                    .toList();
        }
    }
}
