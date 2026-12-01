package de.niconagel.coremod.permission;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.mojang.logging.LogUtils;
import de.niconagel.coremod.api.Group;
import de.niconagel.coremod.api.Job;
import de.niconagel.coremod.api.Permissions;
import de.niconagel.coremod.mainmenu.MainMenu;
import de.niconagel.coremod.utils.PermissionCache;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

import static de.niconagel.coremod.api.Permissions.*;

public final class PermissionManager {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Rolle → Namen der Jobs, die sie wählen darf. */
    private static volatile Map<Group, Set<String>> roleJobs = Map.of();
    private static volatile Map<Job, Set<String>> jobPermissions = Map.of();

    private PermissionManager() {
    }

    /**
     * Lädt die Jobs je Rolle (roles.json) und die Rechte je Job (jobs.json). Fehlt eine Datei, wird sie mit Standardwerten
     * angelegt. Die Rollen von der Website legen nur fest, welche Jobs man wählen darf, Rechte gibt es nur vom Job.
     */
    public static void load(Path roleFile, Path jobFile) {
        Map<Group, Set<String>> roles = read(roleFile, roleDefaults(), Group::byName, new EnumMap<>(Group.class));
        roles.forEach((group, jobs) -> jobs.stream().filter(name -> Job.byName(name) == null).forEach(name ->
                LOGGER.warn("[CoreMod] Unbekannter Job in {} bei {}: {}", roleFile, group.getDisplayName(), name)));
        roleJobs = roles;
        jobPermissions = read(jobFile, jobDefaults(), Job::byName, new EnumMap<>(Job.class));
    }

    private static <K> Map<K, Set<String>> read(Path file, Map<String, List<String>> defaults,
                                                Function<String, K> byName, Map<K, Set<String>> into) {
        try {
            if (!Files.exists(file)) {
                Files.writeString(file, GSON.toJson(defaults), StandardCharsets.UTF_8);
            }

            Map<String, List<String>> config = GSON.fromJson(
                    Files.readString(file, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, List<String>>>() {}.getType()
            );

            config.forEach((name, perms) -> {
                K key = byName.apply(name);
                if (key == null) {
                    LOGGER.warn("[CoreMod] Unbekannter Eintrag in {}: {}", file, name);
                } else {
                    into.put(key, Set.copyOf(perms));
                }
            });
            return into;

        } catch (IOException | JsonParseException | NullPointerException e) {
            throw new IllegalStateException("[CoreMod] " + file + " konnte nicht geladen werden", e);
        }
    }

    public static Group getGroup(UUID uuid) {
        Group group = Group.byName(PermissionCache.getRole(uuid));
        return group == null ? Group.GAST : group;
    }

    /** Nur die Rechte des aktuellen Jobs. Im Hauptmenü (noch kein Job) keine. */
    public static boolean has(UUID uuid, String permission) {
        Job job = MainMenu.getJob(uuid);
        return job != null && Permissions.matches(getPermissions(job), permission);
    }

    /** True, wenn der aktuelle Job "*" oder mindestens ein Recht mit diesem Präfix hat (z.B. "worldedit."). */
    public static boolean hasAnyWithPrefix(UUID uuid, String prefix) {
        Job job = MainMenu.getJob(uuid);
        if (job == null) return false;
        Set<String> granted = getPermissions(job);
        if (granted.contains(ALL)) return true;
        for (String entry : granted) {
            if (entry.startsWith(prefix)) return true;
        }
        return false;
    }

    /**
     * Darf der Spieler den Job im Menü wählen? Ja, wenn eine seiner Rollen von der Website ihn in der roles.json hat.
     * Ohne bekannte Rolle (oder bis die API antwortet) gilt er als Gast.
     */
    public static boolean mayChoose(UUID uuid, Job job) {
        List<Group> groups = PermissionCache.getRoles(uuid).stream().map(Group::byName).filter(Objects::nonNull).toList();
        return (groups.isEmpty() ? List.of(Group.GAST) : groups).stream()
                .flatMap(group -> roleJobs.getOrDefault(group, Set.of()).stream())
                .anyMatch(name -> Job.byName(name) == job);
    }

    /**
     * true = Aktion verbieten. Nur echte Spieler werden eingeschränkt, Fake-Player anderer Mods nie.
     * Wer im Hauptmenü ist, darf gar nichts.
     */
    public static boolean isDenied(Entity entity, String permission) {
        return entity instanceof ServerPlayer player
                && !player.isFakePlayer()
                && (MainMenu.isInMenu(player) || !has(player.getUUID(), permission));
    }

    /** Wie {@link #isDenied(Entity, String)} für Bau-Rechte: ohne {@link Permissions#BUILD_ANYWHERE} nur in freigegebenen Bauzonen. */
    public static boolean isDenied(Entity entity, String permission, BlockPos pos) {
        return isDenied(entity, permission)
                || entity instanceof ServerPlayer player
                && !player.isFakePlayer()
                && !has(player.getUUID(), BUILD_ANYWHERE)
                && !BuildZones.allows(player.level().dimension(), pos, player.getUUID());
    }

    public static Set<String> getPermissions(Job job) {
        return jobPermissions.getOrDefault(job, Set.of());
    }

    /** Für {@code Commands.literal(...).requires(...)}. Die Konsole braucht OP-Level 4. */
    public static Predicate<CommandSourceStack> require(String permission) {
        return source -> {
            ServerPlayer player = source.getPlayer();
            return player == null ? source.hasPermission(4) : has(player.getUUID(), permission);
        };
    }

    public static boolean mayUseGameMode(UUID uuid, GameType mode) {
        return mode == fallbackGameMode(uuid) || has(uuid, "minecraft.gamemode." + mode.getName());
    }

    /** Spielmodus für Spieler, deren aktueller Modus nicht erlaubt ist. Adventure, wenn nicht mal Survival erlaubt ist. */
    public static GameType fallbackGameMode(UUID uuid) {
        return has(uuid, GAMEMODE_SURVIVAL) ? GameType.SURVIVAL : GameType.ADVENTURE;
    }

    /** Standard-Spielmodus eines Jobs beim Wechsel ins Spiel: Creative vor Survival vor Adventure vor Spectator. */
    public static GameType defaultGameMode(Job job) {
        Set<String> perms = getPermissions(job);
        if (Permissions.matches(perms, GAMEMODE_CREATIVE)) return GameType.CREATIVE;
        if (Permissions.matches(perms, GAMEMODE_SURVIVAL)) return GameType.SURVIVAL;
        if (Permissions.matches(perms, GAMEMODE_ADVENTURE)) return GameType.ADVENTURE;
        if (Permissions.matches(perms, GAMEMODE_SPECTATOR)) return GameType.SPECTATOR;
        return GameType.ADVENTURE;
    }

    /** Standard-Spielmodus für den aktuellen Job des Spielers. */
    public static GameType defaultGameMode(UUID uuid) {
        Job job = MainMenu.getJob(uuid);
        return job == null ? GameType.ADVENTURE : defaultGameMode(job);
    }

    /** Welche Jobs eine Rolle wählen darf. Mehrere Rollen zählen zusammen, z.B. Builder + TF. */
    private static Map<String, List<String>> roleDefaults() {
        String zuschauer = Job.ZUSCHAUER.getDisplayName();
        List<String> all = Arrays.stream(Job.values()).map(Job::getDisplayName).toList();

        Map<String, List<String>> defaults = new LinkedHashMap<>();
        defaults.put(Group.GAST.getDisplayName(), List.of(zuschauer));
        defaults.put(Group.TF_AZUBI.getDisplayName(), List.of(zuschauer, Job.TF.getDisplayName()));
        defaults.put(Group.TF.getDisplayName(), List.of(zuschauer, Job.TF.getDisplayName()));
        defaults.put(Group.FDL_AZUBI.getDisplayName(), List.of(zuschauer, Job.FDL.getDisplayName()));
        defaults.put(Group.FDL.getDisplayName(), List.of(zuschauer, Job.FDL.getDisplayName()));
        defaults.put(Group.BUILDER.getDisplayName(), List.of(zuschauer, Job.BUILDER.getDisplayName()));
        defaults.put(Group.DEVELOPER.getDisplayName(), all);
        defaults.put(Group.CHEF.getDisplayName(), all);
        return defaults;
    }

    private static Map<String, List<String>> jobDefaults() {
        // Kommunikation, in jedem Job
        List<String> base = List.of(
                command("help"), command("list"), command("msg"), command("tell"), command("w"), command("me"),
                command("teammsg"), command("tm"), command("trigger"), COMMAND_COLOR, COMMAND_GROUP, CHAT
        );

        List<String> spectator = new ArrayList<>(base);
        spectator.addAll(List.of(MOVE, MOUNT, GAMEMODE_ADVENTURE, GAMEMODE_SPECTATOR, command("gamemode")));

        List<String> player = new ArrayList<>(base);
        player.addAll(List.of(
                MOVE, INTERACT_BLOCK, INTERACT_ENTITY, CONTAINER, MOUNT, MR_DRIVE, ITEM_USE, ITEM_DROP, ITEM_PICKUP,
                ATTACK_ENTITY, GAMEMODE_ADVENTURE, GAMEMODE_SURVIVAL
        ));

        List<String> builder = new ArrayList<>(player);
        builder.addAll(List.of(BLOCK_BREAK, BLOCK_PLACE, ENTITY_PLACE, FLY, GAMEMODE_CREATIVE, COMMAND_FLYSPEED,
                command("gamemode"), command("tp"), command("teleport"), command("mr"), MR_TRACK_EDIT, MR_SWITCH,
                "worldedit.wand", "worldedit.wand.toggle", "worldedit.setwand",
                "worldedit.selection.*", "worldedit.region.*", "worldedit.clipboard.*", "worldedit.history.*",
                "worldedit.generation.*", "worldedit.tool.*", "worldedit.superpickaxe", "worldedit.superpickaxe.*",
                "worldedit.analysis.*", "worldedit.biome.*", "worldedit.navigation.*",
                "worldedit.brush.biome", "worldedit.brush.clipboard", "worldedit.brush.cylinder",
                "worldedit.brush.deform", "worldedit.brush.ex", "worldedit.brush.feature",
                "worldedit.brush.forest", "worldedit.brush.gravity", "worldedit.brush.heightmap",
                "worldedit.brush.item", "worldedit.brush.lower", "worldedit.brush.morph",
                "worldedit.brush.raise", "worldedit.brush.set", "worldedit.brush.smooth",
                "worldedit.brush.snow", "worldedit.brush.snowsmooth", "worldedit.brush.sphere",
                "worldedit.brush.splatter", "worldedit.brush.options.*",
                "worldedit.fill", "worldedit.fill.recursive", "worldedit.drain", "worldedit.fixwater",
                "worldedit.fixlava", "worldedit.snow", "worldedit.thaw", "worldedit.extinguish", "worldedit.green",
                "worldedit.remove", "worldedit.removeabove", "worldedit.removebelow",
                "worldedit.removenear", "worldedit.replacenear",
                "worldedit.drawsel", "worldedit.global-mask", "worldedit.placement",
                "worldedit.searchitem", "worldedit.calc", "worldedit.help", "worldedit.limit", "worldedit.timeout"));

        Map<String, List<String>> defaults = new LinkedHashMap<>();
        defaults.put(Job.ZUSCHAUER.getDisplayName(), spectator);
        defaults.put(Job.BUILDER.getDisplayName(), builder);
        // ponytail: TF und FDL vorerst wie normale Spieler, eigene Rechte kommen mit ihrer Spiel-Logik
        defaults.put(Job.TF.getDisplayName(), player);
        defaults.put(Job.FDL.getDisplayName(), player);
        defaults.put(Job.TEAM.getDisplayName(), List.of(ALL));
        return defaults;
    }
}
