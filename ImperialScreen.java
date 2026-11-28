package com.imperial.client;

import com.imperial.client.modules.Module;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Wraps each category into as many side-by-side sub-columns as it needs to fit the screen's actual height,
 * instead of one fixed column per category. That way a category with many modules (Movement, 15 at last count)
 * can never push its lowest buttons off the bottom of the screen the way a single tall column could.
 */
public final class ImperialScreen extends Screen {
    private static final int PURPLE = 0xFF9B59FF;
    private static final int PANEL = 0xE9151020;
    private static final int BTN_H = 16, GAP = 3, TOP_MARGIN = 50, BOTTOM_MARGIN = 34;

    private int panelLeft, panelTop, panelW, panelH, colW = 88;

    public ImperialScreen() { super(Component.literal("IMPERIAL CLIENT")); }

    private static Component label(Module m) {
        return Component.literal(m.name()).withStyle(m.isEnabled() ? ChatFormatting.GREEN : ChatFormatting.GRAY);
    }

    private record Col(Module.Category cat, boolean first, List<Module> modules) {}

    @Override
    protected void init() {
        int available = this.height - TOP_MARGIN - BOTTOM_MARGIN - 20;
        int maxRows = Math.max(3, available / (BTN_H + GAP));

        List<Col> columns = new ArrayList<>();
        for (Module.Category c : Module.Category.values()) {
            List<Module> all = new ArrayList<>();
            for (Module m : ImperialClient.MODULES) if (m.category() == c) all.add(m);
            for (int i = 0; i < all.size(); i += maxRows)
                columns.add(new Col(c, i == 0, all.subList(i, Math.min(i + maxRows, all.size()))));
        }
        int rows = 0;
        for (Col col : columns) rows = Math.max(rows, col.modules().size());

        colW = Math.max(60, Math.min(88, (this.width - 40) / Math.max(1, columns.size()) - GAP));
        panelW = columns.size() * (colW + GAP) + GAP + 8;
        panelH = TOP_MARGIN + rows * (BTN_H + GAP) + BOTTOM_MARGIN;
        panelLeft = Math.max(4, this.width / 2 - panelW / 2);
        panelTop = Math.max(4, this.height / 2 - panelH / 2);

        for (int c = 0; c < columns.size(); c++) {
            int x = panelLeft + 4 + GAP + c * (colW + GAP);
            int y = panelTop + TOP_MARGIN;
            for (Module m : columns.get(c).modules()) {
                this.addRenderableWidget(Button.builder(label(m), b -> {
                    ImperialClient.toggle(this.minecraft, m);
                    b.setMessage(label(m));
                }).bounds(x, y, colW, BTN_H).build());
                y += BTN_H + GAP;
            }
        }
        this.addRenderableWidget(Button.builder(Component.literal("Settings"), b -> this.minecraft.setScreen(new SettingsScreen(this)))
                .bounds(this.width / 2 - 84, panelTop + panelH - 24, 80, 18).build());
        this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> this.onClose())
                .bounds(this.width / 2 + 4, panelTop + panelH - 24, 80, 18).build());
        this.columns = columns;
    }

    private List<Col> columns = new ArrayList<>();

    // 1.21.11's Screen.render() already draws the blurred background once.
    // Draw our panel inside renderBackground (after the blur) and do NOT call it from render().
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        g.fill(panelLeft, panelTop, panelLeft + panelW, panelTop + panelH, PANEL);
        g.fill(panelLeft, panelTop, panelLeft + panelW, panelTop + 3, PURPLE);
        g.drawCenteredString(this.font, "IMPERIAL CLIENT", this.width / 2, panelTop + 10, 0xFFFFFFFF);
        g.drawCenteredString(this.font, "Right Shift: menu  |  /imperial <module>  |  /imperial friend add <name>",
                this.width / 2, panelTop + 22, 0xFFB9A0D8);
        for (int c = 0; c < columns.size(); c++) {
            Col col = columns.get(c);
            String txt = col.first() ? col.cat().label : "\u2026";
            g.drawString(this.font, txt, panelLeft + 4 + GAP + c * (colW + GAP), panelTop + 38, PURPLE, true);
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
