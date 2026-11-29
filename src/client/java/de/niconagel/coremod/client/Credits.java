package de.niconagel.coremod.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Das Team, wie trainOS es kennt (öffentliche Liste, ohne API-Schlüssel), und die Quelle der Menümusik.
 * Antwort von trainOS: {"roles": [{"role": "Chef", "names": ["…"]}, …]}, in der Reihenfolge, in der sie erscheinen sollen.
 */
final class Credits extends Screen {

    private static final String API = ContentSync.SITE + "/api/coremod/credits";

    private static final String[] MUSIC = {
            "Musik Intro:",
            "Track: Diviners - Falling (feat. Harley Bird) [NCS Release] - Instrumental Version",
            "Music provided by NoCopyrightSounds.",
            "Watch: https://www.youtube.com/watch?v=OtzIeRvDvrg   Diviners - Falling",
            "Free Download / Stream: http://ncs.io/DHBFallingYO",
    };

    /** Rolle und Namen; null = noch nicht (erfolgreich) geladen. Einmal je Spielstart. */
    private static volatile List<String[]> roles;
    private static volatile String status;
    private static boolean loading;

    private final Screen parent;

    Credits(Screen parent) {
        super(Component.literal("Credits"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        load();
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, button -> onClose())
                .bounds(width / 2 - 100, height - 28, 200, 20).build());
    }

    /** Im Hintergrund; nach einem Fehler beim nächsten Öffnen neu versuchen. */
    private static synchronized void load() {
        if (roles != null || loading) return;
        loading = true;
        status = "Team wird von trainOS geladen …";
        ContentSync.HTTP.sendAsync(HttpRequest.newBuilder(URI.create(API)).timeout(Duration.ofSeconds(10)).build(),
                HttpResponse.BodyHandlers.ofString()).whenComplete((response, error) -> {
            try {
                if (error != null) throw error;
                if (response.statusCode() != 200) throw new IllegalStateException("HTTP " + response.statusCode());
                roles = ContentSync.credits(response.body());
            } catch (Throwable e) {
                status = "Team konnte nicht von trainOS geladen werden (" + e.getMessage() + ").";
                LoggerFactory.getLogger(Credits.class).warn("[CoreMod] Credits von {} nicht geladen", API, e);
            } finally {
                synchronized (Credits.class) {
                    loading = false;
                }
            }
        });
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int x = width / 2;
        int y = 15;
        graphics.drawCenteredString(font, title.copy().withStyle(ChatFormatting.BOLD), x, y, 0xFFFFFF);
        y += 20;

        List<String[]> loaded = roles;
        if (loaded == null) {
            graphics.drawCenteredString(font, Component.literal(status).withStyle(ChatFormatting.GRAY), x, y, 0xFFFFFF);
            y += 20;
        } else {
            for (String[] role : loaded) {
                graphics.drawCenteredString(font, Component.literal(role[0]).withStyle(ChatFormatting.RED), x, y, 0xFFFFFF);
                y += 11;
                for (FormattedCharSequence line : font.split(Component.literal(role[1]), width - 20)) {
                    graphics.drawCenteredString(font, line, x, y, 0xFFFFFF);
                    y += 10;
                }
                y += 7;
            }
        }

        // Lange Zeilen umbrechen, bei großer GUI-Skalierung passen sie sonst nicht
        List<FormattedCharSequence> lines = new ArrayList<>();
        for (String line : MUSIC) lines.addAll(font.split(Component.literal(line).withStyle(ChatFormatting.GRAY), width - 20));
        y = Math.max(y + 6, height - 34 - lines.size() * 10);
        for (FormattedCharSequence line : lines) {
            graphics.drawCenteredString(font, line, x, y, 0xFFFFFF);
            y += 10;
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fillGradient(0, 0, width, height, 0xFF1A1A1A, 0xFF050505);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
