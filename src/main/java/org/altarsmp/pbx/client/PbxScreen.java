package org.altarsmp.pbx.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import org.altarsmp.pbx.PbxMod;

import java.util.ArrayList;
import java.util.List;

/**
 * Base for the PVPBOTSX screens: a tiny immediate-mode toolkit over the
 * mod's own nine-slice sprites (assets/pbx/textures/gui/sprites). Buttons are
 * declared while rendering; clicks are matched against last frame's layout.
 */
public abstract class PbxScreen extends Screen {

    public static final int TEXT = 0xFFE8E2D0, MUTED = 0xFF8D8A80, GOLD = 0xFFF2D27A, RED = 0xFFE0434F, GREEN = 0xFF7BD86A, BLUE = 0xFF6FC8FF;

    private record Hit(int x, int y, int w, int h, Runnable action, Runnable right) {
    }

    private List<Hit> hits = new ArrayList<>();
    private List<Hit> building = new ArrayList<>();
    private Component tooltip;
    protected int mouseX, mouseY;

    protected PbxScreen(Component title) {
        super(title);
    }

    public static Identifier spr(String name) {
        return Identifier.fromNamespaceAndPath(PbxMod.ID, name);
    }

    public static void sprite(GuiGraphics g, String name, int x, int y, int w, int h) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, spr(name), x, y, w, h);
    }

    @Override
    public final void render(GuiGraphics g, int mx, int my, float pt) {
        mouseX = mx;
        mouseY = my;
        building = new ArrayList<>();
        tooltip = null;
        draw(g, mx, my, pt);
        super.render(g, mx, my, pt);
        hits = building;
        if (tooltip != null) {
            List<FormattedCharSequence> lines = font.split(tooltip, 200);
            g.setTooltipForNextFrame(font, lines, mx, my);
        }
    }

    protected abstract void draw(GuiGraphics g, int mx, int my, float pt);

    protected boolean hovered(int x, int y, int w, int h) {
        return mouseX >= x && mouseY >= y && mouseX < x + w && mouseY < y + h;
    }

    protected void region(int x, int y, int w, int h, Runnable action) {
        building.add(new Hit(x, y, w, h, action, null));
    }

    protected void region(int x, int y, int w, int h, Runnable action, Runnable right) {
        building.add(new Hit(x, y, w, h, action, right));
    }

    protected void tip(int x, int y, int w, int h, String text) {
        if (text != null && !text.isEmpty() && hovered(x, y, w, h)) tooltip = Component.literal(text);
    }

    /** A themed button. {@code active} draws the crimson "selected" state. */
    protected void button(GuiGraphics g, int x, int y, int w, int h, String label, boolean active, boolean enabled, Runnable action) {
        boolean hov = enabled && hovered(x, y, w, h);
        String s = !enabled ? "button_disabled" : active ? "button_active" : hov ? "button_hover" : "button";
        sprite(g, s, x, y, w, h);
        String text = fit(label, w - 6);
        int color = !enabled ? MUTED : active ? 0xFFFFFFFF : hov ? GOLD : TEXT;
        g.drawString(font, text, x + (w - font.width(text)) / 2, y + (h - 8) / 2 + 1, color, true);
        if (enabled) region(x, y, w, h, action);
    }

    protected void button(GuiGraphics g, int x, int y, int w, int h, String label, Runnable action) {
        button(g, x, y, w, h, label, false, true, action);
    }

    /** Left click cycles forwards, right click backwards. */
    protected void cycler(GuiGraphics g, int x, int y, int w, int h, String label, Runnable next, Runnable prev) {
        button(g, x, y, w, h, "◀ " + label + " ▶", false, true, next);
        building.set(building.size() - 1, new Hit(x, y, w, h, next, prev));
    }

    protected void toggle(GuiGraphics g, int x, int y, int w, String label, boolean on, Runnable action) {
        boolean hov = hovered(x, y, w, 12);
        if (hov) g.fill(x - 1, y - 1, x + w + 1, y + 12, 0x30F2D27A);
        sprite(g, on ? "toggle_on" : "toggle_off", x, y + 1, 20, 10);
        g.drawString(font, fit(label, w - 24), x + 24, y + 2, hov ? GOLD : on ? TEXT : MUTED, true);
        region(x, y, w, 12, action);
    }

    protected void bar(GuiGraphics g, int x, int y, int w, int h, double frac, String fill) {
        sprite(g, "bar_bg", x, y, w, h);
        int fw = (int) Math.round((w - 2) * Math.max(0, Math.min(1, frac)));
        if (fw > 0) sprite(g, fill, x + 1, y + 1, fw, h - 2);
    }

    protected void label(GuiGraphics g, String s, int x, int y, int color) {
        g.drawString(font, s, x, y, color, true);
    }

    protected void centered(GuiGraphics g, String s, int cx, int y, int color) {
        g.drawString(font, s, cx - font.width(s) / 2, y, color, true);
    }

    protected String fit(String s, int width) {
        if (s == null) return "";
        if (font.width(s) <= width) return s;
        String dots = "..";
        while (!s.isEmpty() && font.width(s + dots) > width) s = s.substring(0, s.length() - 1);
        return s + dots;
    }

    protected int wrapped(GuiGraphics g, String text, int x, int y, int width, int color) {
        for (FormattedCharSequence line : font.split(Component.literal(text), width)) {
            g.drawString(font, line, x, y, color, true);
            y += 10;
        }
        return y;
    }

    protected void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
    }

    /** Runs a /pbx command and asks the server for a fresh snapshot. */
    protected void cmd(String command) {
        PbxClient.command(command);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (super.mouseClicked(e, doubleClick)) return true;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (e.x() >= h.x && e.y() >= h.y && e.x() < h.x + h.w && e.y() < h.y + h.h) {
                Runnable r = e.button() == 1 && h.right != null ? h.right : h.action;
                if (r == null) continue;
                click();
                r.run();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
