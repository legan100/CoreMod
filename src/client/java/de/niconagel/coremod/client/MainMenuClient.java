package de.niconagel.coremod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/**
 * Hält den Client im Hauptmenü, bis "Spielen" gedrückt wird. Öffnet das Menü erst nach dem Ladebildschirm
 * und öffnet es wieder, falls etwas anderes es geschlossen hat (z.B. ein Dimensionswechsel).
 */
@EventBusSubscriber(modid = CoremodClient.MOD_ID, value = Dist.CLIENT)
public final class MainMenuClient {

    /** Im Hauptmenü auf dem Server (auch in Einstellungen/Credits von dort); dann läuft die Menümusik. */
    static boolean inMenu;
    /** Server hat CoreMod (OpenMenu-Kanal), aber das erste OpenMenu steht nach dem Login noch aus. */
    private static boolean awaitingMenu;
    /** F1-Zustand vor dem Menü; im Menü sind HUD, Hand und Block-Umrandung ausgeblendet. */
    private static boolean previousHideGui;
    /** Die Job-Wahl ist beim Server, das Menü zu. */
    private static boolean playSent;
    /** Der Server hat den Start bestätigt. */
    private static boolean started;
    /** Vom Server: welche Jobs die Rolle wählen darf. */
    static List<CoremodClient.JobEntry> jobs = List.of();
    /** Vom Server: Strecken und Routen für Triebfahrzeugführer. */
    static List<CoremodClient.Strecke> strecken = List.of();
    /** Vom Server: Garnituren und MR-Fahrzeuge für die Routendetails. */
    static Zugdaten zugdaten = Zugdaten.NONE;
    /** Vom Server: Abstellungen, für die Routendetails. */
    static List<CoremodClient.Abstellung> abstellungen = List.of();
    /** Vom Server: Stellwerke für Fahrdienstleiter. */
    static List<CoremodClient.Stellwerk> stellwerke = List.of();
    /** Ausgewählter Job im laufenden Spiel (TF, FDL, BUILDER, TEAM, ZUSCHAUER) oder null im Menü / Einzelspieler. */
    private static String pendingJob;
    private static String activeJob;

    private MainMenuClient() {
    }

    /**
     * Vom Server ausgelöst: beim Join, noch einmal, wenn die Rolle geladen ist (dann ändern sich ggf. die Jobs), und wenn
     * ein Start fehlgeschlagen ist.
     */
    public static void open(List<CoremodClient.JobEntry> availableJobs, List<CoremodClient.Strecke> availableStrecken, Zugdaten trains,
                            List<CoremodClient.Abstellung> availableAbstellungen, List<CoremodClient.Stellwerk> availableStellwerke) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!inMenu) {
            previousHideGui = minecraft.options.hideGui;
        }
        awaitingMenu = false;
        inMenu = true;
        pendingJob = null;
        activeJob = null;
        jobs = availableJobs;
        strecken = availableStrecken;
        zugdaten = trains;
        abstellungen = availableAbstellungen;
        stellwerke = availableStellwerke;

        if (minecraft.screen instanceof MainMenuScreen screen) {
            // Knöpfe neu aufbauen, ohne sie neu einzublenden
            screen.resize(minecraft, screen.width, screen.height);
        }
    }

    /**
     * Job gewählt: abblenden, erst bei Schwarz die Wahl schicken und das Menü schließen. Aufgeblendet wird, wenn der
     * Server den Start bestätigt und die Welt am Ziel gebaut ist, oder wenn er das Menü zurückschickt (Start fehlgeschlagen).
     *
     * @param route Routennummer beim Triebfahrzeugführer, sonst ""
     */
    static void play(CoremodClient.JobEntry job, String route) {
        // Doppelklick oder zweiter Job während des Abblendens
        if (Abblende.active()) return;
        playSent = false;
        started = false;
        pendingJob = job.id();
        Abblende.toWorld(() -> {
            leave();
            PacketDistributor.sendToServer(new CoremodClient.Play(job.id(), route));
            Minecraft.getInstance().setScreen(null);
            playSent = true;
        }, () -> playSent && (started && worldReady() || inMenu && Minecraft.getInstance().screen instanceof MainMenuScreen));
    }

    /** Vom Server: der Spieler ist am Ziel (Teleport und ggf. Zug sind durch). */
    static void started() {
        started = true;
        if (pendingJob != null) {
            activeJob = pendingJob;
            pendingJob = null;
        }
    }

    static String activeJob() {
        return activeJob;
    }

    /** Ist der Abschnitt der Welt gebaut, in dem der Spieler steht? Vorher sähe man nach dem Teleport ins Leere. */
    private static boolean worldReady() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player != null && minecraft.levelRenderer.isSectionCompiled(minecraft.player.blockPosition());
    }

    static void quit() {
        Minecraft minecraft = Minecraft.getInstance();
        leave();
        if (minecraft.level != null) {
            minecraft.level.disconnect();
        }
        minecraft.disconnect();
        minecraft.stop();
    }

    static boolean awaitingMenu() {
        return awaitingMenu;
    }

    public static boolean isMenuActive() {
        return inMenu || awaitingMenu;
    }

    private static void leave() {
        if (!inMenu) return;
        inMenu = false;
        Minecraft.getInstance().options.hideGui = previousHideGui;
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener connection = minecraft.getConnection();
        awaitingMenu = connection != null && !minecraft.isLocalServer() && connection.hasChannel(CoremodClient.OpenMenu.TYPE);
        pendingJob = null;
        activeJob = null;
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        if (event.getPlayer() == null) return;
        awaitingMenu = false;
        pendingJob = null;
        activeJob = null;
        leave();
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!inMenu) return;

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            // Verbindung getrennt
            awaitingMenu = false;
            leave();
            return;
        }

        minecraft.options.hideGui = true;

        // Nur zurück ins Menü, wenn der Spieler in der Welt gelandet ist (Menü zu, Pause, Chat, Inventar); Bildschirme aus
        // dem Menü (Einstellungen samt Unterseiten, Credits, Laden) bleiben offen
        Screen screen = minecraft.screen;
        if (screen != null && !(screen instanceof PauseScreen) && !(screen instanceof ChatScreen)
                && !(screen instanceof AbstractContainerScreen<?>)) {
            return;
        }

        minecraft.setScreen(new MainMenuScreen());
    }
}
