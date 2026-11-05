package de.niconagel.coremod.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.util.List;

/**
 * Ersetzt Titelbildschirm und Serverliste: zeigt den {@link ContentSync} und verbindet danach mit dem Server.
 * Von hier geht es nur auf den Server, in die Einzelspieler-Welten oder raus aus dem Spiel; das Pausemenü genauso.
 */
@EventBusSubscriber(modid = CoremodClient.MOD_ID, value = Dist.CLIENT)
public final class Startbildschirm extends Screen {

    private static final String SERVER = "play.tfbw.net";
    private static final int BAR_WIDTH = 200;

    /** Nur beim Spielstart von selbst verbinden, nach Kick oder Verlassen wählt der Spieler. */
    private static boolean started;
    private static boolean reloaded;

    private boolean connect;
    private Button serverButton;

    private Startbildschirm(boolean connect) {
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

    /** Statt "Trennen"/"Speichern und zum Titelbildschirm": Einzelspieler bzw. Zum Server, und Spiel beenden. */
    @SubscribeEvent
    public static void onPauseMenu(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof PauseScreen)) return;
        for (GuiEventListener listener : List.copyOf(event.getListenersList())) {
            if (!(listener instanceof Button button)) continue;
            Component message = button.getMessage();
            if (!message.equals(CommonComponents.GUI_DISCONNECT) && !message.equals(Component.translatable("menu.returnToMenu"))) continue;

            boolean local = Minecraft.getInstance().isLocalServer();
            int half = (button.getWidth() - 4) / 2;
            event.removeListener(button);
            event.addListener(Button.builder(Component.literal(local ? "Zum Server" : "Einzelspieler"),
                            b -> leave(local ? new Startbildschirm(true) : new SelectWorldScreen(new Startbildschirm(false))))
                    .bounds(button.getX(), button.getY(), half, button.getHeight()).build());
            event.addListener(Button.builder(Component.literal("Spiel beenden"), b -> Minecraft.getInstance().stop())
                    .bounds(button.getX() + half + 4, button.getY(), half, button.getHeight()).build());
        }
    }

    /** Wie PauseScreen.onDisconnect, nur mit eigenem Ziel. */
    private static void leave(Screen next) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean local = minecraft.isLocalServer();
        minecraft.level.disconnect();
        minecraft.disconnect(local ? new GenericMessageScreen(Component.translatable("menu.savingLevel")) : new ProgressScreen(true));
        minecraft.setScreen(next);
    }

    @Override
    protected void init() {
        int y = height * 2 / 3;
        serverButton = addRenderableWidget(Button.builder(Component.literal("Zum Server"), button -> connect())
                .bounds(width / 2 - 100, y, 200, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Einzelspieler"), button -> {
            connect = false;
            minecraft.setScreen(new SelectWorldScreen(this));
        }).bounds(width / 2 - 100, y + 24, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Spiel beenden"), button -> minecraft.stop())
                .bounds(width / 2 + 2, y + 24, 98, 20).build());
        tick();
    }

    @Override
    public void tick() {
        serverButton.active = ContentSync.finished;
        // Beim Start liegt noch Minecrafts Ladebildschirm darüber
        if (!ContentSync.finished || minecraft.getOverlay() != null) return;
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
        if (!ContentSync.finished && ContentSync.filesTotal > 0) {
            int x = width / 2 - BAR_WIDTH / 2;
            int filled = BAR_WIDTH * ContentSync.filesDone.get() / ContentSync.filesTotal;
            graphics.fill(x, y + 14, x + BAR_WIDTH, y + 18, 0xFF333333);
            graphics.fill(x, y + 14, x + filled, y + 18, 0xFFCC2222);
        }
    }

    private String status() {
        if (!ContentSync.finished) {
            if (ContentSync.filesTotal == 0) return "Inhalte werden geprüft …";
            return "Inhalte werden aktualisiert: " + ContentSync.filesDone.get() + " / " + ContentSync.filesTotal
                    + " (" + ContentSync.bytesLoaded.get() / (1024 * 1024) + " MiB geladen)";
        }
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
