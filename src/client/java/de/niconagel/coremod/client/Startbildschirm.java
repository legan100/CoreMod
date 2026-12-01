package de.niconagel.coremod.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Ersetzt Titelbildschirm und Serverliste: zeigt den {@link ContentSync} und verbindet danach mit dem Server.
 * Von hier geht es auf den Server, in die Einzelspieler-Welten, die Einstellungen, zu den Credits oder raus aus dem Spiel.
 */
@EventBusSubscriber(modid = CoremodClient.MOD_ID, value = Dist.CLIENT)
public final class Startbildschirm extends Screen {

    static final String SERVER = "play.tfbw.net";
    private static final int BAR_WIDTH = 200;
    private static final Set<String> REMOVED_PAUSE_KEYS = Set.of(
            "gui.advancements",
            "menu.sendFeedback",
            "menu.feedback",
            "menu.reportBugs",
            "menu.playerReporting"
    );

    /** Nur beim Spielstart von selbst verbinden, nach Kick oder Verlassen wählt der Spieler. */
    private static boolean started;
    private static boolean reloaded;
    private static boolean warned;

    private boolean connect;
    private Button serverButton;

    Startbildschirm(boolean connect) {
        super(MainMenuScreen.TITLE);
        this.connect = connect;
    }

    @SubscribeEvent
    public static void onOpen(ScreenEvent.Opening event) {
        if (event.getNewScreen() instanceof TitleScreen || event.getNewScreen() instanceof JoinMultiplayerScreen) {
            event.setNewScreen(new Startbildschirm(!started));
            started = true;
        }
    }

    /**
     * Entfernt im Pausemenü Essential-Buttons sowie Advancements, Feedback, Bug-Report und Player-Reporting,
     * ordnet die übrigen Knöpfe lückenlos im 2-Spalten-Raster an und ersetzt "Trennen"/"Speichern und zum Titelbildschirm"
     * durch zwei gleich breite, übersetzbare Buttons ("Hauptmenü" + "Trennen" bzw. "Zum Server"/"Spiel beenden").
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPauseMenu(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof PauseScreen)) return;

        Button disconnectButton = null;
        Button returnToGameButton = null;
        List<Button> keptButtons = new ArrayList<>();

        for (GuiEventListener listener : List.copyOf(event.getListenersList())) {
            if (isEssentialWidget(listener)) {
                event.removeListener(listener);
                continue;
            }
            if (!(listener instanceof Button button)) continue;

            Component message = button.getMessage();
            if (isRemovedPauseButton(message)) {
                event.removeListener(button);
                continue;
            }
            if (hasTranslationKey(message, "menu.returnToGame")) {
                returnToGameButton = button;
            } else if (message.equals(CommonComponents.GUI_DISCONNECT) || hasTranslationKey(message, "menu.returnToMenu")) {
                disconnectButton = button;
            } else {
                keptButtons.add(button);
            }
        }

        if (disconnectButton == null) return;

        int baseX = returnToGameButton != null ? returnToGameButton.getX() : disconnectButton.getX();
        int y = returnToGameButton != null ? returnToGameButton.getY() : disconnectButton.getY();
        int fullWidth = returnToGameButton != null ? returnToGameButton.getWidth() : disconnectButton.getWidth();
        int halfWidth = (fullWidth - 8) / 2;
        int rightX = baseX + fullWidth - halfWidth;

        int minGridX = baseX - 4;
        int maxGridRight = baseX + fullWidth + 4;
        List<Button> gridButtons = new ArrayList<>();
        if (returnToGameButton != null) gridButtons.add(returnToGameButton);
        for (Button button : keptButtons) {
            if (button.getX() >= minGridX && button.getX() + button.getWidth() <= maxGridRight
                    && button.getY() >= y && button.getY() <= disconnectButton.getY()) {
                gridButtons.add(button);
            }
        }

        for (int i = 0; i < gridButtons.size(); ) {
            Button first = gridButtons.get(i);
            if (first.getWidth() > halfWidth + 10) {
                first.setX(baseX);
                first.setY(y);
                first.setWidth(fullWidth);
                y += 24;
                i++;
                continue;
            }

            Button second = i + 1 < gridButtons.size() ? gridButtons.get(i + 1) : null;
            if (second != null && second.getWidth() <= halfWidth + 10) {
                first.setX(baseX);
                first.setY(y);
                first.setWidth(halfWidth);
                second.setX(rightX);
                second.setY(y);
                second.setWidth(halfWidth);
                y += 24;
                i += 2;
            } else {
                first.setX(baseX);
                first.setY(y);
                first.setWidth(fullWidth);
                y += 24;
                i++;
            }
        }

        Minecraft minecraft = Minecraft.getInstance();
        boolean local = minecraft.isLocalServer();
        var connection = minecraft.getConnection();
        boolean coremodServer = connection != null && !local && connection.hasChannel(CoremodClient.ReturnToMenu.TYPE);

        event.removeListener(disconnectButton);
        int buttonHeight = disconnectButton.getHeight();
        if (coremodServer) {
            event.addListener(Button.builder(Component.translatable("coremod_client.menu.main_menu"), b -> {
                        minecraft.setScreen(null);
                        PacketDistributor.sendToServer(CoremodClient.ReturnToMenu.INSTANCE);
                    })
                    .bounds(baseX, y, halfWidth, buttonHeight).build());
            event.addListener(Button.builder(Component.translatable("coremod_client.menu.disconnect"), b -> leave(new Startbildschirm(false)))
                    .bounds(rightX, y, halfWidth, buttonHeight).build());
        } else {
            event.addListener(Button.builder(Component.translatable("coremod_client.menu.main_menu"), b -> leave(new Startbildschirm(false)))
                    .bounds(baseX, y, halfWidth, buttonHeight).build());
            event.addListener(Button.builder(
                            Component.translatable(local ? "coremod_client.menu.to_server" : "coremod_client.menu.quit_game"),
                            b -> {
                                if (local) leave(new Startbildschirm(true));
                                else minecraft.stop();
                            })
                    .bounds(rightX, y, halfWidth, buttonHeight).build());
        }
    }

    private static boolean isRemovedPauseButton(Component message) {
        return message.getContents() instanceof TranslatableContents tc && REMOVED_PAUSE_KEYS.contains(tc.getKey());
    }

    private static boolean hasTranslationKey(Component message, String key) {
        return message.getContents() instanceof TranslatableContents tc && tc.getKey().equals(key);
    }

    private static boolean isEssentialWidget(GuiEventListener listener) {
        if (listener.getClass().getName().toLowerCase(Locale.ROOT).contains("essential")) {
            return true;
        }
        if (listener instanceof AbstractWidget widget) {
            Component message = widget.getMessage();
            if (message.getString().toLowerCase(Locale.ROOT).contains("essential")) {
                return true;
            }
            if (message.getContents() instanceof TranslatableContents tc
                    && tc.getKey().toLowerCase(Locale.ROOT).contains("essential")) {
                return true;
            }
        }
        return false;
    }

    /** Wie PauseScreen.onDisconnect, nur mit eigenem Ziel. */
    static void leave(Screen next) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean local = minecraft.isLocalServer();
        minecraft.level.disconnect();
        minecraft.disconnect(local ? new GenericMessageScreen(Component.translatable("menu.savingLevel")) : new ProgressScreen(true));
        minecraft.setScreen(next);
    }

    @Override
    protected void init() {
        int y = height * 2 / 3;
        serverButton = addRenderableWidget(Button.builder(Component.translatable("coremod_client.menu.to_server"), button -> connect())
                .bounds(width / 2 - 100, y, 200, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("coremod_client.menu.singleplayer"), button -> {
            connect = false;
            minecraft.setScreen(new SelectWorldScreen(this));
        }).bounds(width / 2 - 100, y + 24, 98, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("coremod_client.menu.options"), button -> {
            connect = false;
            minecraft.setScreen(new OptionsScreen(this, minecraft.options));
        }).bounds(width / 2 + 2, y + 24, 98, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("coremod_client.menu.credits"), button -> {
            connect = false;
            minecraft.setScreen(new Credits(this));
        }).bounds(width / 2 - 100, y + 48, 98, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("coremod_client.menu.quit_game"), button -> minecraft.stop())
                .bounds(width / 2 + 2, y + 48, 98, 20).build());
        tick();
    }

    @Override
    public void tick() {
        serverButton.active = ContentSync.finished && ModVersionCheck.finished;
        // Beim Start liegt noch Minecrafts Ladebildschirm darüber
        if (minecraft.getOverlay() != null || !ModVersionCheck.finished) return;
        if (ModVersionCheck.needsWarning() && !warned) {
            warned = true;
            minecraft.setScreen(new ModUpdateScreen(this));
            return;
        }
        if (!ContentSync.finished) return;
        if (ContentSync.changed && !reloaded) {
            reloaded = true;
            minecraft.reloadResourcePacks();
            return;
        }
        if (connect) connect();
    }

    private void connect() {
        connect = false;
        if (Abblende.active()) return;
        Abblende.toServer(() -> ConnectScreen.startConnecting(this, minecraft, ServerAddress.parseString(SERVER),
                new ServerData("TFs in der Blockwelt", SERVER, ServerData.Type.OTHER), false, null));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        MainMenuScreen.drawMenuTitle(graphics, font, 1);

        int y = height / 2;
        graphics.drawCenteredString(font, Component.literal(status()).withStyle(ChatFormatting.GRAY), width / 2, y, 0xFFFFFF);
        long done = ContentSync.dhPhase != null ? ContentSync.dhDone.get() : ContentSync.filesDone.get();
        long total = ContentSync.dhPhase != null ? ContentSync.dhTotal : ContentSync.filesTotal;
        if (!ContentSync.finished && total > 0) {
            int x = width / 2 - BAR_WIDTH / 2;
            int filled = (int) (BAR_WIDTH * Math.min(done, total) / total);
            graphics.fill(x, y + 14, x + BAR_WIDTH, y + 18, 0xFF333333);
            graphics.fill(x, y + 14, x + filled, y + 18, 0xFFCC2222);
        }
    }

    private String status() {
        if (!ContentSync.finished) {
            String dh = ContentSync.dhPhase;
            if (dh != null) {
                return ContentSync.dhTotal > 0 ? dh + ": " + Math.min(100, ContentSync.dhDone.get() * 100 / ContentSync.dhTotal) + " %" : dh + " …";
            }
            if (ContentSync.filesTotal == 0) return "Inhalte werden geprüft …";
            return "Inhalte werden aktualisiert: " + ContentSync.filesDone.get() + " / " + ContentSync.filesTotal
                    + " (" + ContentSync.bytesLoaded.get() / (1024 * 1024) + " MiB geladen)";
        }
        if (!ModVersionCheck.finished) return "Mod-Versionen werden geprüft …";
        if (ContentSync.error != null) return ContentSync.error;
        if (connect) return "Verbinde mit dem Server …";
        if (ContentSync.restartNeeded) return "Einige Inhalte werden erst nach einem Neustart übernommen.";
        if (ContentSync.failed.get() > 0) return ContentSync.failed.get() + " Dateien konnten nicht geladen werden.";
        return "Inhalte sind aktuell.";
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fillGradient(0, 0, width, height, 0xFF1A1A1A, 0xFF050505);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }
}
