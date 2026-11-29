package de.niconagel.coremod.client;

import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Warnhinweis vor dem Verbinden, falls veraltete Hauptmods erkannt wurden.
 * Bietet: "Trotzdem starten", "Nicht erinnern" (dauerhaft merken) und "Spiel beenden".
 */
final class ModUpdateScreen extends Screen {

    private final Screen parent;
    private final List<ModVersionCheck.OutdatedMod> outdated;

    ModUpdateScreen(Screen parent) {
        super(Component.literal("Mod-Update verfügbar"));
        this.parent = parent;
        this.outdated = ModVersionCheck.outdated();
    }

    @Override
    protected void init() {
        int y = Math.min(height - 56, Math.max(height * 2 / 3, 140 + outdated.size() * 14));
        addRenderableWidget(Button.builder(Component.literal("Trotzdem starten"), button -> minecraft.setScreen(parent))
                .bounds(width / 2 - 100, y, 200, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Nicht erinnern"), button -> {
            ModVersionCheck.dismissForever();
            minecraft.setScreen(parent);
        }).bounds(width / 2 - 100, y + 24, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Spiel beenden"), button -> minecraft.stop())
                .bounds(width / 2 + 2, y + 24, 98, 20).build());

        int listTop = 92;
        for (int i = 0; i < outdated.size(); i++) {
            ModVersionCheck.OutdatedMod mod = outdated.get(i);
            int rowY = listTop + i * 24;
            addRenderableWidget(Button.builder(Component.literal("CurseForge"),
                            button -> Util.getPlatform().openUri(mod.spec().url()))
                    .bounds(width / 2 + 70, rowY, 72, 18).build());
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int center = width / 2;
        graphics.drawCenteredString(font, Component.literal("Nicht alle Mods sind aktuell").withStyle(ChatFormatting.RED, ChatFormatting.BOLD),
                center, 34, 0xFFFFFF);
        graphics.drawCenteredString(font, Component.literal("Auf CurseForge sind neuere Versionen verfügbar:").withStyle(ChatFormatting.GRAY),
                center, 52, 0xFFFFFF);

        int listTop = 92;
        for (int i = 0; i < outdated.size(); i++) {
            ModVersionCheck.OutdatedMod mod = outdated.get(i);
            int rowY = listTop + i * 24 + 5;
            Component line = Component.literal(mod.spec().displayName() + ": ").withStyle(ChatFormatting.WHITE)
                    .append(Component.literal(mod.installed()).withStyle(ChatFormatting.RED))
                    .append(Component.literal(" → ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(mod.latest()).withStyle(ChatFormatting.GREEN));
            graphics.drawString(font, line, center - 142, rowY, 0xFFFFFF);
        }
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
