package org.altarsmp.pbx.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Drag the two HUD cards where you want them. */
final class HudEditor extends Screen {
    private int drag = -1, dx, dy;

    HudEditor() {
        super(Component.literal("Edit HUD"));
    }

    private int x(int i) {
        return 6 + (int) Math.round((width - w(i) - 12) * (i == 0 ? Prefs.get().hudX : Prefs.get().practiceX));
    }

    private int y(int i) {
        return 6 + (int) Math.round((height - h(i) - 12) * (i == 0 ? Prefs.get().hudY : Prefs.get().practiceY));
    }

    private static int w(int i) {
        return i == 0 ? BotHud.W : PracticeHud.W;
    }

    private static int h(int i) {
        return i == 0 ? BotHud.H : PracticeHud.H;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float pt) {
        g.fill(0, 0, width, height, 0x50000000);
        g.fill(width / 2, 0, width / 2 + 1, height, 0x30FFFFFF);
        g.fill(0, height / 2, width, height / 2 + 1, 0x30FFFFFF);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float pt) {
        Ui.alpha = 1;
        BotHud.sample(g, x(0), y(0));
        PracticeHud.draw(g, x(1), y(1), PracticeHud.sample());
        for (int i = 0; i < 2; i++) {
            boolean over = drag == i || mx >= x(i) && my >= y(i) && mx < x(i) + w(i) && my < y(i) + h(i);
            Ui.ring(g, x(i) - 2, y(i) - 2, w(i) + 4, h(i) + 4, Ui.R + 2, over ? Ui.ACCENT : 0x60FFFFFF);
        }
        int cw = Math.max(210, Math.max(Ui.width("Drag the cards where you want them"), Ui.width("R puts them back, Esc when you are done")) + 24), cx = (width - cw) / 2, cy = height / 2 - 16;
        Ui.pane(g, cx, cy, cw, 32, Ui.R, Ui.WIN, Ui.LINE);
        Ui.centered(g, "Drag the cards where you want them", width / 2, cy + 7, Ui.TEXT);
        Ui.centered(g, "R puts them back, Esc when you are done", width / 2, cy + 18, Ui.MUTED);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        for (int i = 1; i >= 0; i--) if (e.x() >= x(i) && e.y() >= y(i) && e.x() < x(i) + w(i) && e.y() < y(i) + h(i)) {
            drag = i;
            dx = (int) e.x() - x(i);
            dy = (int) e.y() - y(i);
            return true;
        }
        return false;
    }

    private static double share(double v, int room) {
        double s = room <= 0 ? 0 : Math.max(0, Math.min(1, (v - 6) / room));
        // Edges and the middle pull a little.
        for (double snap : new double[]{0, 0.5, 1}) if (Math.abs(s - snap) < 0.02) return snap;
        return s;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double ddx, double ddy) {
        if (drag < 0) return false;
        double sx = share(e.x() - dx, width - w(drag) - 12), sy = share(e.y() - dy, height - h(drag) - 12);
        Prefs p = Prefs.get();
        if (drag == 0) {
            p.hudX = sx;
            p.hudY = sy;
        } else {
            p.practiceX = sx;
            p.practiceY = sy;
        }
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if (drag >= 0) Prefs.get().save();
        drag = -1;
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (e.key() == 82) {
            Prefs p = Prefs.get();
            p.hudX = 1;
            p.hudY = 0;
            p.practiceX = 0;
            p.practiceY = 0.35;
            p.save();
            return true;
        }
        return super.keyPressed(e);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(PbxScreen.of(PbxScreen.Page.BOTS));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
