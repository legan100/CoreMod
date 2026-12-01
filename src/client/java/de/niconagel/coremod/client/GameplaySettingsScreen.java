package de.niconagel.coremod.client;

import com.mojang.serialization.Codec;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Spielerbezogene "Gameplay Settings"-Seite mit Unterkategorien (General, TF, FDL, Builder, Team, Guest).
 */
@EventBusSubscriber(modid = CoremodClient.MOD_ID, value = Dist.CLIENT)
public final class GameplaySettingsScreen extends OptionsSubScreen {

    public enum Category {
        GENERAL("General"),
        TF("TF"),
        FDL("FDL"),
        BUILDER("Builder"),
        TEAM("Team"),
        GUEST("Guest");

        private final String label;

        Category(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        static Category forCurrentJob() {
            String job = MainMenuClient.activeJob();
            if (job == null) return GENERAL;
            return switch (job.toUpperCase()) {
                case "TF" -> TF;
                case "FDL" -> FDL;
                case "BUILDER" -> BUILDER;
                case "TEAM" -> TEAM;
                case "ZUSCHAUER" -> GUEST;
                default -> GENERAL;
            };
        }
    }

    private final Category category;

    public GameplaySettingsScreen(Screen lastScreen, Options options) {
        this(lastScreen, options, Category.forCurrentJob());
    }

    private GameplaySettingsScreen(Screen lastScreen, Options options, Category category) {
        super(lastScreen, options, Component.literal("Gameplay Settings"));
        this.category = category;
        this.layout.setHeaderHeight(58);
    }

    @SubscribeEvent
    public static void onOptionsInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof OptionsScreen screen)) return;

        List<AbstractWidget> grid = new ArrayList<>();
        Button done = null;
        int minX = Integer.MAX_VALUE;
        int maxRight = Integer.MIN_VALUE;

        for (GuiEventListener listener : event.getListenersList()) {
            if (!(listener instanceof AbstractWidget widget)) continue;
            if (widget instanceof Button button && button.getMessage().equals(CommonComponents.GUI_DONE)) {
                done = button;
                continue;
            }
            if (widget.getWidth() == 150 && widget.getHeight() == 20 && widget.getY() >= 60) {
                grid.add(widget);
                minX = Math.min(minX, widget.getX());
                maxRight = Math.max(maxRight, widget.getX() + widget.getWidth());
            }
        }
        if (grid.isEmpty() || done == null) return;

        int minGridY = grid.stream().mapToInt(AbstractWidget::getY).min().orElse(70);
        int headerBottom = 45;
        for (GuiEventListener listener : event.getListenersList()) {
            if (listener instanceof AbstractWidget w && w.getY() < minGridY) {
                headerBottom = Math.max(headerBottom, w.getY() + w.getHeight());
            }
        }

        TreeSet<Integer> rows = new TreeSet<>();
        for (AbstractWidget w : grid) rows.add(w.getY());
        List<Integer> rowYList = new ArrayList<>(rows);
        rowYList.sort(Comparator.naturalOrder());

        int totalRows = rowYList.size() + 1;
        int available = done.getY() - headerBottom;
        int step = available >= (totalRows - 1) * 24 + 28 ? 24 : Math.max(21, (available - 28) / Math.max(1, totalRows - 1));
        int totalHeight = (totalRows - 1) * step + 20;
        int startY = headerBottom + Math.max(4, (available - totalHeight) / 2);

        for (AbstractWidget w : grid) {
            int rowIndex = rowYList.indexOf(w.getY());
            if (rowIndex >= 0) w.setY(startY + rowIndex * step);
        }

        int y = startY + rowYList.size() * step;
        int x = minX;
        int width = maxRight - minX;
        event.addListener(Button.builder(Component.literal("Gameplay Settings..."),
                        button -> Minecraft.getInstance().setScreen(new GameplaySettingsScreen(screen, Minecraft.getInstance().options)))
                .bounds(x, y, width, 20)
                .build());
    }

    @Override
    protected void addTitle() {
        LinearLayout header = LinearLayout.vertical().spacing(4);
        header.defaultCellSetting().alignHorizontallyCenter();
        header.addChild(new StringWidget(this.title, this.font));

        LinearLayout tabs = LinearLayout.horizontal().spacing(4);
        for (Category cat : Category.values()) {
            boolean selected = cat == this.category;
            Component label = selected
                    ? Component.literal("▶ " + cat.label()).withStyle(ChatFormatting.YELLOW)
                    : Component.literal(cat.label());
            tabs.addChild(Button.builder(label, button ->
                    Minecraft.getInstance().setScreen(new GameplaySettingsScreen(this.lastScreen, this.options, cat)))
                    .width(selected ? 58 : 48)
                    .build());
        }
        header.addChild(tabs);
        this.layout.addToHeader(header);
    }

    @Override
    protected void addOptions() {
        GameplaySettings.Data data = GameplaySettings.get();
        switch (this.category) {
            case GENERAL -> addGeneralOptions(data);
            case TF -> addTfOptions(data);
            case FDL -> addFdlOptions(data);
            case BUILDER -> addBuilderOptions(data);
            case TEAM -> addTeamOptions(data);
            case GUEST -> addGuestOptions();
        }
    }

    private void addGeneralOptions(GameplaySettings.Data data) {
        OptionInstance<Boolean> fadeTransitions = OptionInstance.createBoolean(
                "Fade Transitions",
                OptionInstance.cachedConstantTooltip(Component.literal("Smooth black fades when entering or leaving the server menu.")),
                data.fadeTransitions(),
                GameplaySettings::setFadeTransitions
        );
        OptionInstance<Boolean> rememberTime = OptionInstance.createBoolean(
                "Remember /zeit Time",
                OptionInstance.cachedConstantTooltip(Component.literal("Keep your Builder and Team /zeit overrides saved across reconnects.")),
                data.rememberPersonalTime(),
                enabled -> {
                    GameplaySettings.setRememberPersonalTime(enabled);
                    if (enabled && "BUILDER".equalsIgnoreCase(MainMenuClient.activeJob())) {
                        GameplaySettings.setBuilderTimeTicks(EigeneZeit.currentTicks());
                    } else if (enabled && "TEAM".equalsIgnoreCase(MainMenuClient.activeJob())) {
                        GameplaySettings.setTeamTimeTicks(EigeneZeit.currentTicks());
                    }
                }
        );
        OptionInstance<Boolean> updateCheck = OptionInstance.createBoolean(
                "Startup Update Check",
                OptionInstance.cachedConstantTooltip(Component.literal("Check on startup whether newer versions of the main mods are available on CurseForge.")),
                ModVersionCheck.isUpdateCheckEnabled(),
                ModVersionCheck::setUpdateCheckEnabled
        );

        this.list.addBig(MenuMusic.VOLUME);
        this.list.addSmall(fadeTransitions, rememberTime);
        this.list.addSmall(updateCheck.createButton(this.options), lockedInfoButton(
                "Menu Time: 12:00",
                "The main menu background time is always fixed to 12:00."
        ));
    }

    private void addTfOptions(GameplaySettings.Data data) {
        OptionInstance<GameplaySettings.GoalStops> goalStops = enumOption(
                "Stop Guides",
                "By default, markers guide you through all stops on your route. Switch to First Stop Only to stop after the first stop.",
                GameplaySettings.GoalStops.values(),
                GameplaySettings.GoalStops::id,
                GameplaySettings.GoalStops::byId,
                GameplaySettings.GoalStops::label,
                GameplaySettings.GoalStops.byId(data.stopGuides()),
                GameplaySettings::setStopGuides
        );
        OptionInstance<GameplaySettings.GoalStyle> goalStyle = enumOption(
                "Goal Visibility",
                "How your stop marker is shown in the world.",
                GameplaySettings.GoalStyle.values(),
                GameplaySettings.GoalStyle::id,
                GameplaySettings.GoalStyle::byId,
                GameplaySettings.GoalStyle::label,
                GameplaySettings.GoalStyle.byId(data.goalStyle()),
                GameplaySettings::setGoalStyle
        );
        OptionInstance<GameplaySettings.GoalColor> goalColor = enumOption(
                "Goal Color",
                "Color of the stop beam, small track point, station label, and HUD.",
                GameplaySettings.GoalColor.values(),
                GameplaySettings.GoalColor::id,
                GameplaySettings.GoalColor::byId,
                GameplaySettings.GoalColor::label,
                GameplaySettings.GoalColor.byId(data.goalColor()),
                GameplaySettings::setGoalColor
        );
        OptionInstance<Boolean> showGoalText = OptionInstance.createBoolean(
                "Goal Floating Text",
                OptionInstance.cachedConstantTooltip(Component.literal("Show floating station text above Beacon Beam or Small Point markers.")),
                data.showGoalText(),
                GameplaySettings::setShowGoalText
        );
        OptionInstance<Boolean> showDistance = OptionInstance.createBoolean(
                "Show Stop Distance",
                OptionInstance.cachedConstantTooltip(Component.literal("Append distance in meters to the floating stop label.")),
                data.showGoalDistance(),
                GameplaySettings::setShowGoalDistance
        );
        OptionInstance<Integer> textSize = new OptionInstance<>(
                "Goal Text Size",
                OptionInstance.cachedConstantTooltip(Component.literal("Scale of the floating stop text (50% - 200%).")),
                (caption, value) -> caption.copy().append(": ").append(value + "%"),
                new OptionInstance.IntRange(GameplaySettings.MIN_TEXT_SIZE, GameplaySettings.MAX_TEXT_SIZE),
                data.goalTextSizePercent(),
                GameplaySettings::setGoalTextSizePercent
        );
        OptionInstance<Boolean> distanceScaling = OptionInstance.createBoolean(
                "Distance Text Scaling",
                OptionInstance.cachedConstantTooltip(Component.literal("Grow floating stop text with distance so it stays readable from afar.")),
                data.goalDistanceScaling(),
                GameplaySettings::setGoalDistanceScaling
        );
        OptionInstance<Integer> labelHeight = new OptionInstance<>(
                "Goal Text Height",
                OptionInstance.cachedConstantTooltip(Component.literal("Height above the track for the floating stop text.")),
                (caption, value) -> caption.copy().append(": ").append(value + " m"),
                new OptionInstance.IntRange(GameplaySettings.MIN_LABEL_HEIGHT, GameplaySettings.MAX_LABEL_HEIGHT),
                data.goalLabelHeight(),
                GameplaySettings::setGoalLabelHeight
        );
        OptionInstance<Integer> beamHeight = new OptionInstance<>(
                "Beacon Beam Height",
                OptionInstance.cachedConstantTooltip(Component.literal("Vertical height of the stop beacon beam.")),
                (caption, value) -> caption.copy().append(": ").append(value + " m"),
                new OptionInstance.IntRange(GameplaySettings.MIN_BEAM_HEIGHT, GameplaySettings.MAX_BEAM_HEIGHT),
                data.beaconBeamHeight(),
                GameplaySettings::setBeaconBeamHeight
        );
        OptionInstance<Boolean> nextStopHud = OptionInstance.createBoolean(
                "Next Stop HUD",
                OptionInstance.cachedConstantTooltip(Component.literal("Show a compact top-center HUD bar with the next stop and distance while driving.")),
                data.nextStopHud(),
                GameplaySettings::setNextStopHud
        );

        this.list.addSmall(goalStops, goalStyle);
        this.list.addSmall(goalColor, showGoalText);
        this.list.addSmall(showDistance, textSize);
        this.list.addSmall(distanceScaling, labelHeight);
        this.list.addSmall(beamHeight, nextStopHud);
        this.list.addSmall(lockedInfoButton(
                "TF Time: Server Time",
                "Train drivers always use server time and cannot change it."
        ), null);
    }

    private void addFdlOptions(GameplaySettings.Data data) {
        OptionInstance<Boolean> grid = OptionInstance.createBoolean(
                "Signalbox Grid Lines",
                OptionInstance.cachedConstantTooltip(Component.literal("Show inner cyan grid lines while defining a signalbox area (outer box edges always stay visible).")),
                data.showSignalboxGrid(),
                GameplaySettings::setShowSignalboxGrid
        );
        OptionInstance<Boolean> editorLabels = editorLabelsOption(data);

        this.list.addSmall(grid, editorLabels);
        this.list.addSmall(lockedInfoButton(
                "FDL Time: Server Time",
                "Dispatchers always use server time and cannot change it."
        ), null);
    }

    private void addBuilderOptions(GameplaySettings.Data data) {
        OptionInstance<GameplaySettings.TimePreset> builderTime = enumOption(
                "Builder Time",
                "World time used whenever you join as Builder.",
                GameplaySettings.TimePreset.values(),
                GameplaySettings.TimePreset::id,
                GameplaySettings.TimePreset::byId,
                GameplaySettings.TimePreset::label,
                GameplaySettings.TimePreset.nearest(data.builderTimeTicks()),
                preset -> EigeneZeit.setBuilderTicks(preset.ticks())
        );

        this.list.addBig(builderTime);
        this.list.addBig(editorLabelsOption(data));
    }

    private void addTeamOptions(GameplaySettings.Data data) {
        OptionInstance<GameplaySettings.TimePreset> teamTime = enumOption(
                "Team Time",
                "World time used whenever you join as Team member.",
                GameplaySettings.TimePreset.values(),
                GameplaySettings.TimePreset::id,
                GameplaySettings.TimePreset::byId,
                GameplaySettings.TimePreset::label,
                GameplaySettings.TimePreset.nearest(data.teamTimeTicks()),
                preset -> EigeneZeit.setTeamTicks(preset.ticks())
        );

        this.list.addBig(teamTime);
        this.list.addBig(editorLabelsOption(data));
    }

    private void addGuestOptions() {
        this.list.addSmall(lockedInfoButton(
                "Guest Time: Server Time",
                "Guests (Zuschauer) always see server time and cannot change it."
        ), null);
    }

    private static OptionInstance<Boolean> editorLabelsOption(GameplaySettings.Data data) {
        return OptionInstance.createBoolean(
                "Editor Waypoint Labels",
                OptionInstance.cachedConstantTooltip(Component.literal("Show floating station and spawn labels while using track/signalbox world editors.")),
                data.showEditorLabels(),
                GameplaySettings::setShowEditorLabels
        );
    }

    private static Button lockedInfoButton(String text, String tooltip) {
        Button button = Button.builder(Component.literal(text), b -> {}).width(150).build();
        button.active = false;
        button.setTooltip(Tooltip.create(Component.literal(tooltip)));
        return button;
    }

    @Override
    protected void addFooter() {
        LinearLayout footer = LinearLayout.horizontal().spacing(8);
        footer.addChild(Button.builder(Component.literal("Reset Defaults"), button -> {
            GameplaySettings.resetDefaults();
            EigeneZeit.resetSession();
            ModVersionCheck.setUpdateCheckEnabled(true);
            MenuMusic.VOLUME.set(0.5);
            Minecraft.getInstance().setScreen(new GameplaySettingsScreen(this.lastScreen, this.options, this.category));
        }).width(150).build());
        footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> this.onClose()).width(150).build());
        this.layout.addToFooter(footer);
    }

    private static <T> OptionInstance<T> enumOption(String caption, String tooltip, T[] values,
                                                    Function<T, String> toId, Function<String, T> fromId,
                                                    Function<T, String> toLabel, T initial,
                                                    java.util.function.Consumer<T> onChange) {
        return new OptionInstance<>(
                caption,
                OptionInstance.cachedConstantTooltip(Component.literal(tooltip)),
                (label, value) -> label.copy().append(": ").append(toLabel.apply(value)),
                new OptionInstance.Enum<>(Arrays.asList(values), Codec.STRING.xmap(fromId, toId)),
                initial,
                onChange
        );
    }
}
