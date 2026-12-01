package de.niconagel.coremod.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Hauptmenü: der Schriftzug steht schon da (wie auf dem {@link Startbildschirm}), darunter steigen die Knöpfe ein.
 * Dahinter liegen Unterseiten als Stapel (Jobs → Strecken → Routen → Routendetails). Beim Wechsel gleitet die alte Seite
 * hinaus und die neue versetzt herein, vorwärts nach links, zurück nach rechts. Vom Hauptmenü aus wandert der Titel nach oben.
 * Im Hintergrund ist die Welt an der View zu sehen, der Server hat den Spieler dorthin gesetzt.
 */
public class MainMenuScreen extends Screen {

    /** Einblenden der Knöpfe in Ticks (20 = 1 Sekunde). */
    private static final int MENU_FADE = 20;
    /** So weit steigen Knöpfe und Text beim Einblenden auf. */
    private static final int RISE = 10;
    /** Mindestabstand des Titels zum Bildschirmrand. */
    private static final int MARGIN = 20;

    // Seitenwechsel
    private static final int SWITCH = 16;
    private static final int SLIDE = 160;
    /** Versatz zwischen den Elementen einer Seite, als Anteil ihrer Animation. */
    private static final float STAGGER = 0.2f;

    /** Wie Tablist.title() in der Server-Mod. */
    static final Component TITLE = Component.empty().withStyle(ChatFormatting.BOLD)
            .append(Component.literal("TF").withStyle(ChatFormatting.RED))
            .append(Component.literal("s in der Blockwelt").withStyle(ChatFormatting.GRAY));

    /** Job-Id des Triebfahrzeugführers (Job.TF in der Server-Mod): statt direkt zu starten geht es zur Streckenwahl. */
    private static final String TF = "TF";
    /** Job-Id des Fahrdienstleiters (Job.FDL in der Server-Mod): erst das Stellwerk wählen. */
    private static final String FDL = "FDL";

    private static final int BUTTON_WIDTH = 200;
    private static final int BUTTON_HEIGHT = 20;
    private static final int ROW = 24;
    private static final int LINE = 12;
    // Unterseiten: Titel oben, darunter die Überschrift, ab CONTENT_TOP der Inhalt
    private static final int TITLE_Y = 28;
    /** Titel im Hauptmenü, relativ zur Bildschirmmitte. */
    private static final int TITLE_OFFSET = -40;
    private static final int HEADING_Y = 54;
    private static final int CONTENT_TOP = 70;

    /** Ein Knopf samt horizontalem Versatz zur Bildschirmmitte, damit auch nebeneinander liegende Knöpfe animiert werden. */
    private record PlacedButton(Button widget, float xOffset) {
    }

    /** Eine Seite: Überschrift (im Hauptmenü null), Textzeilen ab {@code linesTop} und Knöpfe. */
    private record Page(Component heading, List<Component> lines, int linesTop, List<PlacedButton> buttons) {
    }

    /** Wie die Seiten gebaut werden, damit sie nach Größenänderungen neu entstehen. Unten liegt das Hauptmenü. */
    private final List<Supplier<Page>> stack = new ArrayList<>();
    private Page current;
    /** Die Seite, die gerade hinausgleitet, null wenn kein Wechsel läuft. */
    private Page previous;
    private boolean forward = true;
    private int ticks;
    /** Tick, an dem der letzte Wechsel begonnen hat. */
    private float switchedAt = -SWITCH;

    public MainMenuScreen() {
        super(Component.translatable("coremod_client.menu.main_menu"));
        stack.add(this::menuPage);
    }

    @Override
    protected void init() {
        // Neu aufbauen (erstes Öffnen, Größenänderung, neue Daten vom Server): ein laufender Wechsel ist dann fertig
        current = stack.getLast().get();
        previous = null;
        switchedAt = ticks - SWITCH;
        layout(ticks);
    }

    // ---------------------------------------------------------------- Seiten

    private Page menuPage() {
        // Wie der Startbildschirm, nur "Spielen" statt "Zum Server"; Einstellungen und Credits nebeneinander
        int halfWidth = (BUTTON_WIDTH - 4) / 2;
        PlacedButton play = button(Component.translatable("coremod_client.menu.play"), BUTTON_WIDTH, -BUTTON_WIDTH / 2f,
                b -> open(this::jobsPage));
        PlacedButton singleplayer = button(Component.translatable("coremod_client.menu.singleplayer"), BUTTON_WIDTH, -BUTTON_WIDTH / 2f,
                b -> Startbildschirm.leave(new SelectWorldScreen(new Startbildschirm(false))));
        PlacedButton options = button(Component.translatable("coremod_client.menu.options"), halfWidth, -BUTTON_WIDTH / 2f,
                b -> minecraft.setScreen(new OptionsScreen(this, minecraft.options)));
        PlacedButton credits = button(Component.translatable("coremod_client.menu.credits"), halfWidth, 2f,
                b -> minecraft.setScreen(new Credits(this)));
        PlacedButton quit = button(Component.translatable("coremod_client.menu.quit_game"), BUTTON_WIDTH, -BUTTON_WIDTH / 2f,
                b -> MainMenuClient.quit());

        List<PlacedButton> buttons = List.of(play, singleplayer, options, credits, quit);
        // Vier Reihen: etwas höher anfangen, damit sie auch bei großer GUI-Skalierung ins Bild passen
        int rows = 4;
        int top = Math.min(height / 2, height - rows * ROW - 8);
        play.widget().setY(top);
        singleplayer.widget().setY(top + ROW);
        options.widget().setY(top + 2 * ROW);
        credits.widget().setY(top + 2 * ROW);
        quit.widget().setY(top + 3 * ROW);
        return new Page(null, List.of(), 0, buttons);
    }

    private Page jobsPage() {
        List<PlacedButton> buttons = new ArrayList<>();
        for (CoremodClient.JobEntry job : MainMenuClient.jobs) {
            PlacedButton placed = button(job.name(), b -> {
                if (job.id().equals(TF)) {
                    open(() -> streckenPage(job));
                } else if (job.id().equals(FDL)) {
                    open(() -> stellwerkPage(job));
                } else {
                    MainMenuClient.play(job, "");
                }
            });
            placed.widget().setTooltip(Tooltip.create(Component.literal(job.description())));
            buttons.add(placed);
        }
        return subPage(Component.translatable("coremod_client.menu.choose_job"), List.of(), buttons);
    }

    /** Fahrdienstleiter: ein Knopf je Stellwerk, ein Klick startet dort. */
    private Page stellwerkPage(CoremodClient.JobEntry fdl) {
        List<PlacedButton> buttons = new ArrayList<>();
        for (CoremodClient.Stellwerk stellwerk : MainMenuClient.stellwerke) {
            PlacedButton placed = button(stellwerk.name(), b -> MainMenuClient.play(fdl, stellwerk.id()));
            placed.widget().setTooltip(Tooltip.create(Component.literal("Bereich " + stellwerk.bereich().size() + " Blöcke")));
            buttons.add(placed);
        }
        List<Component> lines = buttons.isEmpty() ? List.of(gray(Component.translatable("coremod_client.menu.no_stellwerke"))) : List.of();
        return subPage(Component.translatable("coremod_client.menu.choose_stellwerk"), lines, buttons);
    }

    private Page streckenPage(CoremodClient.JobEntry tf) {
        List<PlacedButton> buttons = new ArrayList<>();
        for (CoremodClient.Strecke strecke : MainMenuClient.strecken) {
            buttons.add(button(strecke.name(), b -> open(() -> routenPage(tf, strecke))));
        }
        List<Component> lines = buttons.isEmpty() ? List.of(gray(Component.translatable("coremod_client.menu.no_strecken"))) : List.of();
        return subPage(Component.translatable("coremod_client.menu.choose_strecke"), lines, buttons);
    }

    private Page routenPage(CoremodClient.JobEntry tf, CoremodClient.Strecke strecke) {
        List<PlacedButton> buttons = new ArrayList<>();
        for (CoremodClient.Route route : strecke.routes()) {
            String to = route.stops().isEmpty() ? "" : " nach " + route.stops().getLast().name();
            PlacedButton placed = button(route.name() + to, b -> open(() -> detailsPage(tf, route)));
            placed.widget().setTooltip(Tooltip.create(Component.literal("TrainOS-Route " + route.number())));
            buttons.add(placed);
        }
        List<Component> lines = buttons.isEmpty() ? List.of(gray(Component.translatable("coremod_client.menu.no_routes"))) : List.of();
        return subPage(Component.literal(strecke.name()), lines, buttons);
    }

    private Page detailsPage(CoremodClient.JobEntry tf, CoremodClient.Route route) {
        List<Component> lines = new ArrayList<>();
        MutableComponent title = Component.empty().append(Component.literal(route.name()).withStyle(ChatFormatting.BOLD));
        if (!route.stops().isEmpty()) {
            title.append(gray(" von ")).append(route.stops().getFirst().name()).append(gray(" nach ")).append(route.stops().getLast().name());
        }
        lines.add(title);
        if (route.stops().size() > 2) {
            // Unterwegshalte, ohne Von und Nach
            List<String> between = route.stops().subList(1, route.stops().size() - 1).stream().map(CoremodClient.Haltepunkt::name).toList();
            lines.add(gray("über " + String.join(", ", between)));
        }
        lines.add(garniturLine(route));
        Zugdaten.Garnitur garnitur = MainMenuClient.zugdaten.garnitur(route.garnitur());
        if (garnitur != null) {
            lines.add(Component.literal(MainMenuClient.zugdaten.composition(garnitur)));
            lines.add(MainMenuClient.zugdaten.summary(garnitur));
        }
        String abstellung = CoremodClient.Abstellung.name(MainMenuClient.abstellungen, route.abstellung());
        lines.add(abstellung == null
                ? Component.literal("Keine Abstellung").withStyle(ChatFormatting.RED)
                : gray("Bereitstellung in ").append(Component.literal(abstellung).withStyle(ChatFormatting.WHITE)));
        lines.add(gray("TrainOS-Route ").append(Component.literal(route.number()).withStyle(ChatFormatting.WHITE)));
        PlacedButton start = button(Component.translatable("coremod_client.menu.start"), BUTTON_WIDTH, -BUTTON_WIDTH / 2f,
                b -> MainMenuClient.play(tf, route.number()));
        return subPage(Component.translatable("coremod_client.menu.route_details"), lines, List.of(start));
    }

    /**
     * Unterseite mit "Zurück" am Ende, Inhalt mittig unter der Überschrift.
     * ponytail: kein Scrollen, ab etwa 8 Einträgen läuft die Liste unten aus dem Bild; dann eine scrollbare Liste nehmen
     */
    private Page subPage(Component heading, List<Component> lines, List<PlacedButton> buttons) {
        List<PlacedButton> all = new ArrayList<>(buttons);
        all.add(button(Component.translatable("coremod_client.menu.back"), BUTTON_WIDTH, -BUTTON_WIDTH / 2f, b -> back()));

        int textHeight = lines.isEmpty() ? 0 : lines.size() * LINE + 8;
        int total = textHeight + all.size() * ROW + 8;
        int top = Math.max(CONTENT_TOP, (height + CONTENT_TOP) / 2 - total / 2);

        int y = top + textHeight;
        for (int i = 0; i < all.size(); i++) {
            // "Zurück" etwas abgesetzt
            all.get(i).widget().setY(y + i * ROW + (i == all.size() - 1 ? 8 : 0));
        }
        return new Page(heading, lines, top, all);
    }

    /** Nur für Eingaben registriert, gezeichnet wird in {@link #drawButtons} mit genauem Versatz. */
    private PlacedButton button(String text, Button.OnPress onPress) {
        return button(Component.literal(text), BUTTON_WIDTH, -BUTTON_WIDTH / 2f, onPress);
    }

    private PlacedButton button(Component text, int buttonWidth, float xOffset, Button.OnPress onPress) {
        Button widget = addWidget(Button.builder(text, onPress)
                .bounds(Math.round(width / 2f + xOffset), 0, buttonWidth, BUTTON_HEIGHT).build());
        return new PlacedButton(widget, xOffset);
    }

    private static Component garniturLine(CoremodClient.Route route) {
        Zugdaten.Garnitur garnitur = MainMenuClient.zugdaten.garnitur(route.garnitur());
        return garnitur == null
                ? Component.literal("Keine Garnitur").withStyle(ChatFormatting.RED)
                : gray("Garnitur ").append(Component.literal(garnitur.name()).withStyle(ChatFormatting.WHITE));
    }

    private static MutableComponent gray(String text) {
        return Component.literal(text).withStyle(ChatFormatting.GRAY);
    }

    private static MutableComponent gray(MutableComponent text) {
        return text.withStyle(ChatFormatting.GRAY);
    }

    // ---------------------------------------------------------------- Navigation

    private void open(Supplier<Page> page) {
        stack.add(page);
        switchTo(page.get(), true);
    }

    private void back() {
        if (stack.size() <= 1) return;
        stack.removeLast();
        switchTo(stack.getLast().get(), false);
    }

    private void switchTo(Page next, boolean forward) {
        // Läuft noch ein Wechsel, verschwindet dessen alte Seite sofort
        if (previous != null) previous.buttons().forEach(b -> removeWidget(b.widget()));
        previous = current;
        current = next;
        this.forward = forward;
        switchedAt = ticks;
        layout(ticks);
    }

    @Override
    public void tick() {
        ticks++;
        if (previous != null && progress(ticks) >= 1) {
            previous.buttons().forEach(b -> removeWidget(b.widget()));
            previous = null;
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && stack.size() > 1) {
            back();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ---------------------------------------------------------------- Animation

    /** Fortschritt des laufenden Wechsels, 0 bis 1. */
    private float progress(float time) {
        return Mth.clamp((time - switchedAt) / SWITCH, 0, 1);
    }

    /** 0 = Hauptmenü, 1 = Unterseite, dazwischen wandert der Titel. */
    private float sub(float p) {
        float now = stack.size() > 1 ? 1 : 0;
        if (previous == null) return now;
        float before = forward ? (stack.size() > 2 ? 1 : 0) : 1;
        return Mth.lerp(easeInOutCubic(p), before, now);
    }

    /** Fade-in beim Öffnen, gilt für alles außer dem Titel. */
    private static float fade(float time) {
        return Mth.clamp(time / MENU_FADE, 0, 1);
    }

    /** Einblenden des i-ten von n Elementen beim Öffnen, nacheinander. */
    private static float appear(float fade, int i, int n) {
        return easeOutCubic(stagger(fade, i, n));
    }

    private record Motion(float offset, float alpha) {
    }

    /**
     * Wo das i-te von n Elementen einer Seite gerade ist. Die alte Seite gleitet beschleunigend hinaus, die neue startet,
     * wenn die alte schon halb draußen ist, und federt leicht übers Ziel hinaus.
     */
    private Motion motion(boolean incoming, int i, int n, float p) {
        float direction = forward ? 1 : -1;
        if (incoming) {
            float local = stagger(Mth.clamp((p - 0.3f) / 0.7f, 0, 1), i, n);
            return new Motion(direction * SLIDE * (1 - easeOutBack(local)), local);
        }
        float local = stagger(Mth.clamp(p / 0.6f, 0, 1), i, n);
        return new Motion(-direction * SLIDE * easeInCubic(local), 1 - local);
    }

    private void layout(float time) {
        float p = progress(time);
        float fade = fade(time);
        place(current, true, p, fade);
        if (previous != null) place(previous, false, p, fade);
    }

    private void place(Page page, boolean incoming, float p, float fade) {
        int n = page.lines().size() + page.buttons().size();
        for (int i = 0; i < page.buttons().size(); i++) {
            PlacedButton placed = page.buttons().get(i);
            Button button = placed.widget();
            Motion motion = motion(incoming, page.lines().size() + i, n, p);
            float alpha = motion.alpha() * appear(fade, page.lines().size() + i, n);
            // Ganze Pixel nur für Mausklicks, gezeichnet wird genau
            button.setX(Math.round(buttonX(placed, motion)));
            button.setAlpha(alpha);
            button.visible = alpha > 0.02f;
            // Die alte Seite ist nur noch Animation
            button.active = incoming;
        }
    }

    private float buttonX(PlacedButton placed, Motion motion) {
        return width / 2f + placed.xOffset() + motion.offset();
    }

    /**
     * Knöpfe mit Versatz unter einem GUI-Pixel zeichnen. Nur auf ganze GUI-Pixel gesetzt (bei GUI-Größe 4 = 4 echte Pixel)
     * ruckeln sie am langsamen Ende der Animation sichtbar in Stufen.
     */
    private void drawButtons(GuiGraphics graphics, Page page, boolean incoming, float p, float fade,
                             int mouseX, int mouseY, float partialTick) {
        int n = page.lines().size() + page.buttons().size();
        for (int i = 0; i < page.buttons().size(); i++) {
            PlacedButton placed = page.buttons().get(i);
            Button button = placed.widget();
            if (!button.visible) continue;

            Motion motion = motion(incoming, page.lines().size() + i, n, p);
            float rise = (1 - appear(fade, page.lines().size() + i, n)) * RISE;
            graphics.pose().pushPose();
            graphics.pose().translate(buttonX(placed, motion) - button.getX(), rise, 0);
            button.render(graphics, mouseX, mouseY, partialTick);
            graphics.pose().popPose();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Nicht partialTick: NeoForge gibt Screens seit 21.1.2xx die Dauer des Frames statt des Anteils am Tick (MC-273464),
        // damit sprang die Zeit und die Animation ruckelte
        float time = ticks + minecraft.getTimer().getGameTimeDeltaPartialTick(false);
        float p = progress(time);
        float sub = sub(p);
        float fade = fade(time);

        // Auf den Unterseiten etwas dunkler, dort steht mehr Text
        graphics.fill(0, 0, width, height, (int) (sub * 0x50) << 24);
        layout(time);
        super.render(graphics, mouseX, mouseY, partialTick);
        if (previous != null) drawButtons(graphics, previous, false, p, fade, mouseX, mouseY, partialTick);
        drawButtons(graphics, current, true, p, fade, mouseX, mouseY, partialTick);

        // Wandert mit sub zwischen Hauptmenü (wie drawMenuTitle) und Unterseiten
        drawText(graphics, TITLE, 0, Mth.lerp(sub, height / 2f + TITLE_OFFSET, TITLE_Y), Mth.lerp(sub, fit(3f), fit(2f)), 1);
        if (sub > 0) {
            int lineWidth = (int) (BUTTON_WIDTH * easeOutCubic(sub) / 2);
            graphics.fill(width / 2 - lineWidth, TITLE_Y + 13, width / 2 + lineWidth, TITLE_Y + 14, ((int) (sub * fade * 0xA0) << 24) | 0xFFFFFF);
        }

        drawPageText(graphics, current, true, p, fade);
        if (previous != null) drawPageText(graphics, previous, false, p, fade);
    }

    private void drawPageText(GuiGraphics graphics, Page page, boolean incoming, float p, float fade) {
        int n = page.lines().size() + page.buttons().size();
        if (page.heading() != null) {
            // Überschrift blendet nur über, sie steht auf allen Unterseiten an derselben Stelle
            float alpha = incoming ? Mth.clamp((p - 0.3f) / 0.7f, 0, 1) : 1 - Mth.clamp(p / 0.6f, 0, 1);
            drawText(graphics, page.heading(), 0, HEADING_Y, 1f, alpha * fade);
        }
        for (int i = 0; i < page.lines().size(); i++) {
            Motion motion = motion(incoming, i, n, p);
            float in = appear(fade, i, n);
            drawText(graphics, page.lines().get(i), motion.offset(), page.linesTop() + i * LINE + LINE / 2f + (1 - in) * RISE,
                    1f, motion.alpha() * in);
        }
    }

    /**
     * Titel an seinem Platz im Hauptmenü. Startbildschirm und Abblende zeichnen ihn genauso, damit er beim Übergang
     * vom Startbildschirm über das Verbinden bis ins Menü einfach stehen bleibt.
     */
    static void drawMenuTitle(GuiGraphics graphics, Font font, float alpha) {
        int width = graphics.guiWidth();
        drawCentered(graphics, font, TITLE, width / 2f, graphics.guiHeight() / 2f + TITLE_OFFSET, fit(font, width, 3f), alpha);
    }

    /** Wunschgröße des Titels, aber nie breiter als der Bildschirm abzüglich Rand. */
    private float fit(float scale) {
        return fit(font, width, scale);
    }

    private static float fit(Font font, int width, float scale) {
        return Math.min(scale, (width - 2f * MARGIN) / font.width(TITLE));
    }

    /** Fortschritt des i-ten von n Elementen, wenn die ganze Seite bei {@code progress} steht. */
    private static float stagger(float progress, int i, int n) {
        return Mth.clamp(progress * (1 + (n - 1) * STAGGER) - i * STAGGER, 0, 1);
    }

    private static float easeInCubic(float x) {
        return x * x * x;
    }

    private static float easeOutCubic(float x) {
        return 1 - (1 - x) * (1 - x) * (1 - x);
    }

    private static float easeInOutCubic(float x) {
        return x < 0.5f ? 4 * x * x * x : 1 - (float) Math.pow(-2 * x + 2, 3) / 2;
    }

    /** Schießt leicht übers Ziel hinaus und federt zurück. */
    private static float easeOutBack(float x) {
        float c1 = 1.70158f;
        float c3 = c1 + 1;
        return 1 + c3 * (x - 1) * (x - 1) * (x - 1) + c1 * (x - 1) * (x - 1);
    }

    /** Text mittig um ({@code width / 2 + offsetX}, {@code centerY}). */
    private void drawText(GuiGraphics graphics, Component text, float offsetX, float centerY, float scale, float alpha) {
        drawCentered(graphics, font, text, width / 2f + offsetX, centerY, scale, alpha);
    }

    private static void drawCentered(GuiGraphics graphics, Font font, Component text, float centerX, float centerY, float scale, float alpha) {
        // Unter Alpha 4/255 zeichnet Minecraft Text voll deckend, deshalb dann gar nicht zeichnen
        if (alpha < 0.02f) return;

        int color = ((int) (alpha * 255) << 24) | 0xFFFFFF;

        graphics.pose().pushPose();
        graphics.pose().translate(centerX, centerY, 0);
        graphics.pose().scale(scale, scale, 1);
        graphics.drawString(font, text, -font.width(text) / 2, -font.lineHeight / 2, color, true);
        graphics.pose().popPose();
    }

    /** Kein Blur: die Welt an der View soll klar zu sehen sein, nur unten leicht abgedunkelt für die Lesbarkeit. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderWorldBackground(graphics, width, height);
    }

    static void renderWorldBackground(GuiGraphics graphics, int width, int height) {
        graphics.fillGradient(0, 0, width, height, 0x20000000, 0x90000000);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
