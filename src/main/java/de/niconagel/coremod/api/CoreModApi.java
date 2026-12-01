package de.niconagel.coremod.api;

import de.niconagel.coremod.mainmenu.MainMenu;
import de.niconagel.coremod.permission.PermissionManager;

import java.util.UUID;

/**
 * Öffentliche Schnittstelle für andere Mods.
 * Nur das Paket {@code de.niconagel.coremod.api} gilt als stabil, alles andere kann sich ändern.
 */
public final class CoreModApi {

    private CoreModApi() {
    }

    /** Gruppe des Spielers, {@link Group#GAST} wenn unbekannt. */
    public static Group getGroup(UUID player) {
        return PermissionManager.getGroup(player);
    }

    /** Im Hauptmenü gewählter Job, null solange der Spieler im Menü oder offline ist. */
    public static Job getJob(UUID player) {
        return MainMenu.getJob(player);
    }

    /** Rechte des aktuellen Jobs (jobs.json), im Hauptmenü keine. */
    public static boolean hasPermission(UUID player, String permission) {
        return PermissionManager.has(player, permission);
    }
}
