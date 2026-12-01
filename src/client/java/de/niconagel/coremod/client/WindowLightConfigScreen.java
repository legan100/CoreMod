package de.niconagel.coremod.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Konfigurationsmenü für ein platziertes {@code coremod:window_light}:
 * Lichtstärke (Min/Max), Nacht-Ausschaltchance, Abend-Einschaltchance, Schalt-Aktivität und Verzögerung.
 */
final class WindowLightConfigScreen extends Screen {

    private static final int DEFAULT_MIN_LIGHT = 6;
    private static final int DEFAULT_MAX_LIGHT = 15;
    private static final int DEFAULT_NIGHT_OFF_CHANCE = 85;
    private static final int DEFAULT_EVENING_ON_CHANCE = 85;
    private static final int DEFAULT_TOGGLE_CHANCE = 10;
    private static final int DEFAULT_DELAY_SECONDS = 30;

    private final BlockPos pos;
    private int minLight;
    private int maxLight;
    private int nightOffChance;
    private int eveningOnChance;
    private int toggleChance;
    private int delaySeconds;

    private IntSlider minLightSlider;
    private IntSlider maxLightSlider;
    private IntSlider nightOffSlider;
    private IntSlider eveningOnSlider;
    private IntSlider toggleChanceSlider;
    private IntSlider delaySlider;

    WindowLightConfigScreen(CoremodClient.OpenWindowLightConfig payload) {
        super(Component.translatable("coremod.window_light.config.title"));
        this.pos = payload.pos();
        CoremodClient.WindowLightSettings s = payload.settings();
        this.maxLight = Math.clamp(s.maxLight(), 1, 15);
        this.minLight = Math.clamp(s.minLight(), 1, this.maxLight);
        this.nightOffChance = Math.clamp(s.nightOffChance(), 0, 100);
        this.eveningOnChance = Math.clamp(s.eveningOnChance(), 0, 100);
        this.toggleChance = Math.clamp(s.toggleChance(), 0, 100);
        this.delaySeconds = Math.clamp(s.delaySeconds(), 0, 300);
    }

    @Override
    protected void init() {
        int sliderWidth = 240;
        int x = width / 2 - sliderWidth / 2;
        int rowHeight = 24;
        int top = Math.max(46, height / 2 - (6 * rowHeight + 38) / 2);

        minLightSlider = addRenderableWidget(new IntSlider(
                x, top, sliderWidth, 20,
                "coremod.window_light.config.min_light", "", 1, 15, minLight,
                val -> {
                    minLight = val;
                    if (minLight > maxLight) {
                        maxLight = minLight;
                        maxLightSlider.setIntValue(maxLight);
                    }
                }));

        maxLightSlider = addRenderableWidget(new IntSlider(
                x, top + rowHeight, sliderWidth, 20,
                "coremod.window_light.config.max_light", "", 1, 15, maxLight,
                val -> {
                    maxLight = val;
                    if (maxLight < minLight) {
                        minLight = maxLight;
                        minLightSlider.setIntValue(minLight);
                    }
                }));

        nightOffSlider = addRenderableWidget(new IntSlider(
                x, top + rowHeight * 2, sliderWidth, 20,
                "coremod.window_light.config.night_off", "%", 0, 100, nightOffChance,
                val -> nightOffChance = val));

        eveningOnSlider = addRenderableWidget(new IntSlider(
                x, top + rowHeight * 3, sliderWidth, 20,
                "coremod.window_light.config.evening_on", "%", 0, 100, eveningOnChance,
                val -> eveningOnChance = val));

        toggleChanceSlider = addRenderableWidget(new IntSlider(
                x, top + rowHeight * 4, sliderWidth, 20,
                "coremod.window_light.config.toggle_chance", "%", 0, 100, toggleChance,
                val -> toggleChance = val));

        delaySlider = addRenderableWidget(new IntSlider(
                x, top + rowHeight * 5, sliderWidth, 20,
                "coremod.window_light.config.delay", "s", 0, 300, delaySeconds,
                val -> delaySeconds = val));

        int buttonsY = top + rowHeight * 6 + 10;
        addRenderableWidget(Button.builder(Component.translatable("coremod.window_light.config.save"), b -> save())
                .bounds(width / 2 - 120, buttonsY, 76, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("coremod.window_light.config.reset"), b -> resetDefaults())
                .bounds(width / 2 - 38, buttonsY, 76, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("coremod.window_light.config.cancel"), b -> onClose())
                .bounds(width / 2 + 44, buttonsY, 76, 20).build());
    }

    private void resetDefaults() {
        minLight = DEFAULT_MIN_LIGHT;
        maxLight = DEFAULT_MAX_LIGHT;
        nightOffChance = DEFAULT_NIGHT_OFF_CHANCE;
        eveningOnChance = DEFAULT_EVENING_ON_CHANCE;
        toggleChance = DEFAULT_TOGGLE_CHANCE;
        delaySeconds = DEFAULT_DELAY_SECONDS;

        minLightSlider.setIntValue(minLight);
        maxLightSlider.setIntValue(maxLight);
        nightOffSlider.setIntValue(nightOffChance);
        eveningOnSlider.setIntValue(eveningOnChance);
        toggleChanceSlider.setIntValue(toggleChance);
        delaySlider.setIntValue(delaySeconds);
    }

    private void save() {
        PacketDistributor.sendToServer(new CoremodClient.SaveWindowLightConfig(
                pos,
                new CoremodClient.WindowLightSettings(minLight, maxLight, nightOffChance, eveningOnChance, toggleChance, delaySeconds)
        ));
        onClose();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 16, 0xFFFFFF);
        graphics.drawCenteredString(
                font,
                Component.literal(pos.toShortString()).withStyle(ChatFormatting.GRAY),
                width / 2, 28, 0xAAAAAA);
        graphics.drawCenteredString(
                font,
                Component.translatable("coremod.window_light.config.hint").withStyle(ChatFormatting.DARK_GRAY),
                width / 2, height - 18, 0x808080);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static final class IntSlider extends AbstractSliderButton {

        private final String labelKey;
        private final String unit;
        private final int min;
        private final int max;
        private final java.util.function.IntConsumer onChange;
        private int currentValue;

        IntSlider(int x, int y, int width, int height, String labelKey, String unit,
                  int min, int max, int initial, java.util.function.IntConsumer onChange) {
            super(x, y, width, height, Component.empty(), toRatio(initial, min, max));
            this.labelKey = labelKey;
            this.unit = unit;
            this.min = min;
            this.max = max;
            this.onChange = onChange;
            this.currentValue = Math.clamp(initial, min, max);
            updateMessage();
        }

        void setIntValue(int newValue) {
            this.currentValue = Math.clamp(newValue, min, max);
            this.value = toRatio(this.currentValue, min, max);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.translatable(labelKey).append(": " + currentValue + unit));
        }

        @Override
        protected void applyValue() {
            int next = (int) Math.round(min + value * (max - min));
            next = Math.clamp(next, min, max);
            if (next != currentValue) {
                currentValue = next;
                onChange.accept(currentValue);
            }
            updateMessage();
        }

        private static double toRatio(int value, int min, int max) {
            if (max <= min) return 0.0;
            return (double) (Math.clamp(value, min, max) - min) / (max - min);
        }
    }
}
