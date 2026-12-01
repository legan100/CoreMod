package de.niconagel.coremod.api;

import de.niconagel.coremod.permission.PermissionManager;
import net.minecraft.world.level.GameType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PermissionsTest {

    @Test
    void wildcards() {
        assertTrue(Permissions.matches(Set.of("*"), Permissions.FLY));
        assertTrue(Permissions.matches(Set.of(Permissions.FLY), Permissions.FLY));
        assertTrue(Permissions.matches(Set.of("minecraft.*"), Permissions.BLOCK_BREAK));
        assertTrue(Permissions.matches(Set.of("minecraft.block.*"), Permissions.BLOCK_BREAK));

        assertFalse(Permissions.matches(Set.of(), Permissions.FLY));
        assertFalse(Permissions.matches(Set.of("minecraft.block.*"), Permissions.FLY));
        assertFalse(Permissions.matches(Set.of("minecraft.block"), Permissions.BLOCK_BREAK));
        assertFalse(Permissions.matches(Set.of("coremod.*"), Permissions.MOVE));
    }

    @Test
    void groupNames() {
        assertEquals(Group.TF_AZUBI, Group.byName("TF-Azubi"));
        assertEquals(Group.TF_AZUBI, Group.byName("tf_azubi"));
        assertEquals(Group.FDL, Group.byName("fdl"));
        // Die API liefert "Developer", angezeigt wird "Dev"; erkannt werden muss weiter der volle Name
        assertEquals(Group.DEVELOPER, Group.byName("Developer"));
        assertEquals("Dev", Group.DEVELOPER.getPrefix());
        assertNull(Group.byName("Spieler"));
        assertNull(Group.byName(null));
    }

    @Test
    void defaultGameModesForJobs(@TempDir Path tempDir) {
        PermissionManager.load(tempDir.resolve("roles.json"), tempDir.resolve("jobs.json"));

        assertEquals(GameType.ADVENTURE, PermissionManager.defaultGameMode(Job.ZUSCHAUER));
        assertEquals(GameType.SURVIVAL, PermissionManager.defaultGameMode(Job.TF));
        assertEquals(GameType.SURVIVAL, PermissionManager.defaultGameMode(Job.FDL));
        assertEquals(GameType.CREATIVE, PermissionManager.defaultGameMode(Job.BUILDER));
        assertEquals(GameType.CREATIVE, PermissionManager.defaultGameMode(Job.TEAM));
    }

    @Test
    void guestCanChatAndRideTrainsWithoutDriving(@TempDir Path tempDir) {
        PermissionManager.load(tempDir.resolve("roles.json"), tempDir.resolve("jobs.json"));

        Set<String> guestPerms = PermissionManager.getPermissions(Job.ZUSCHAUER);
        assertTrue(Permissions.matches(guestPerms, Permissions.CHAT));
        assertTrue(Permissions.matches(guestPerms, Permissions.MOUNT));
        assertFalse(Permissions.matches(guestPerms, Permissions.MR_DRIVE));
        assertFalse(Permissions.matches(guestPerms, Permissions.INTERACT_ENTITY));

        assertTrue(Permissions.matches(PermissionManager.getPermissions(Job.TF), Permissions.MR_DRIVE));
        assertTrue(Permissions.matches(PermissionManager.getPermissions(Job.FDL), Permissions.MR_DRIVE));
        assertTrue(Permissions.matches(PermissionManager.getPermissions(Job.BUILDER), Permissions.MR_DRIVE));
        assertTrue(Permissions.matches(PermissionManager.getPermissions(Job.TEAM), Permissions.MR_DRIVE));
    }
}
