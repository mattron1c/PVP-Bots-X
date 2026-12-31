package org.altarsmp.pbx.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.List;

/** How the menu looks, moves and sounds. */
public final class ThemeScreen extends PbxScreen {

    private static int tab;
    private static final String[][] FONTS = {{"", "Theme's own"}, {"inter", "Inter"}, {"comfortaa", "Comfortaa"}, {"mono", "JetBrains Mono"}, {"vanilla", "Minecraft"}, {"smallcaps", "Small caps"}};

    ThemeScreen() {
        super(Component.literal("Appearance"));
    }

    @Override
    protected void init() {
        layout();
    }

    private void change(Runnable r) {
        r.run();
        Prefs.get().save();
        layout();
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mx, int my, float pt) {
        frame(g, Page.THEMES, Ui.theme.label + "  •  " + Ui.theme.hint);
        int y = tabs(g, "themes", cx, cy, cw, new String[]{"Themes", "Details", "Sound & music"}, null, tab, i -> tab = i);
        switch (tab) {
            case 0 -> themes(g, y);
            case 1 -> details(g, y);
            default -> sound(g, y);
        }
    }

    private void themes(GuiGraphicsExtractor g, int y) {
        Prefs p = Prefs.get();
        int h = cy + ch - y, cols = columns(cw - 6, 136), w = (cw - 6 - (cols - 1) * 6) / cols, th = 92, off = scrollStart(g, "themes", cx, y, cw, h);
        for (int i = 0; i < Theme.ALL.size(); i++) {
            Theme t = Theme.ALL.get(i);
            int x = cx + i % cols * (w + 6), ty = y + off + 2 + i / cols * (th + 6);
            if (ty > y + h || ty + th < y) continue;
            card(g, "theme" + t.id, x, ty, w, th, t.label, "", t.id.equals(p.theme), 0, (ax, ay, lit) -> preview(g, t, x + 7, ay - 32, w - 14, 64), () -> change(() -> {
                p.theme = t.id;
                p.accent = 0;
                p.radius = -1;
                p.font = "";
            }), null, null, t.hint);
        }
        scrollEnd(g, (Theme.ALL.size() + cols - 1) / cols * (th + 6) + 4);
    }

    /** The menu itself, very small, in another theme's colours. */
    private static void preview(GuiGraphicsExtractor g, Theme t, int x, int y, int w, int h) {
        int r = Math.min(4, t.radius);
        Ui.gradient(g, x, y, w, h, r, Theme.mix(Ui.solid(t.win), t.accent, 0.35f), Theme.mix(Ui.solid(t.win), t.accent2, 0.12f));
        int wx = x + 6, wy = y + 5, ww = w - 12, wh = h - 10, sw = t.slim ? 9 : 24;
        boolean glass = t.shape == Theme.Shape.GLASS;
        if (glass) {
            Ui.glow(g, x + w / 4, y + h / 3, h, Ui.alpha(t.accent, 0.5f));
            Ui.glow(g, x + w * 3 / 4, y + h * 2 / 3, h, Ui.alpha(0xFF7A5CFF, 0.5f));
        }
        Ui.round(g, wx, wy, ww, wh, r, glass ? t.win : Ui.solid(t.win));
        Ui.round(g, wx, wy, sw, wh, r, glass ? 0x50000000 : Ui.solid(t.side));
        if (glass) Ui.rim(g, wx, wy, ww, wh, r, 0.95f);
        for (int i = 0; i < 5; i++) {
            boolean on = i == 1;
            if (on) Ui.fill(g, wx + 2, wy + 6 + i * 8, sw - 4, 7, t.sideActive);
            Ui.dot(g, wx + 3, wy + 8 + i * 8, 3, on ? t.sideOn : t.sideText);
            if (!t.slim) Ui.fill(g, wx + 9, wy + 9 + i * 8, 9 + i % 3 * 2, 1, on ? t.sideOn : t.sideText);
        }
        Ui.fill(g, wx + sw + 5, wy + 5, 20, 2, t.text);
        Ui.fill(g, wx + sw + 28, wy + 5, 14, 2, t.muted);
        int cw = (ww - sw - 13) / 3, ch = (wh - 18) / 2;
        for (int i = 0; i < 6; i++) {
            int bx = wx + sw + 4 + i % 3 * (cw + 3), by = wy + 11 + i / 3 * (ch + 3);
            Ui.round(g, bx, by, cw, ch, Math.min(2, r), Theme.over(t.win, t.card));
            if (t.shape == Theme.Shape.GLASS) Ui.rim(g, bx, by, cw, ch, 2, 0.6f);
            boolean on = i == 0 || i == 4;
            Ui.fill(g, bx, by + ch - 4, cw, 4, on ? t.accent : Theme.over(t.win, t.off));
            Ui.dot(g, bx + cw / 2 - 2, by + (ch - 4) / 2 - 2, 4, on ? t.accent : t.muted);
        }
    }

    private void choice(GuiGraphicsExtractor g, int x, int y, int w, String title, List<String> labels, int on, java.util.function.IntConsumer pick) {
        section(g, title, x, y, w);
        int bw = (w - (labels.size() - 1) * 3) / labels.size();
        for (int i = 0; i < labels.size(); i++) {
            int at = i;
            button(g, x + i * (bw + 3), y + 13, bw, 17, labels.get(i), i == on, true, () -> pick.accept(at));
        }
    }

    private void details(GuiGraphicsExtractor g, int y) {
        Prefs p = Prefs.get();
        int w = cw - 8, x = cx, h = cy + ch - y, off = scrollStart(g, "details", cx, y, cw, h), top = y;
        y += off + 1;
        section(g, "Highlight colour", x, y, w);
        y += 14;
        int n = Theme.ACCENTS.length + 1, cs = Math.min(24, (w - n * 4) / n);
        for (int i = 0; i < n; i++) {
            int c = i == 0 ? 0 : Theme.ACCENTS[i - 1], sx = x + i * (cs + 5);
            boolean on = p.accent == c;
            Ui.round(g, sx, y, cs, cs, Ui.R, i == 0 ? Ui.theme.accent : c);
            if (i == 0) Ui.icon(g, "appearance", sx + cs / 2 - 5, y + cs / 2 - 5, 10, Theme.readable(Ui.theme.accent));
            if (on || hovered(sx, y, cs, cs)) Ui.ring(g, sx - 2, y - 2, cs + 4, cs + 4, Ui.R + 2, on ? TEXT : MUTED);
            tip(sx, y, cs, cs, i == 0 ? "The theme's own colour" : "");
            region(sx, y, cs, cs, () -> change(() -> p.accent = c));
        }
        y += cs + 10;
        section(g, "Font", x, y, w);
        y += 13;
        int bw = (w - (FONTS.length - 1) * 3) / FONTS.length;
        for (int i = 0; i < FONTS.length; i++) {
            String f = FONTS[i][0];
            button(g, x + i * (bw + 3), y, bw, 17, FONTS[i][1], p.font.equals(f), true, () -> change(() -> p.font = f));
        }
        y += 27;
        int half = (w - 12) / 2, rx = x + half + 12;
        int[] radii = {-1, 0, 3, 6, 10};
        int ri = 0;
        for (int i = 0; i < radii.length; i++) if (radii[i] == p.radius) ri = i;
        choice(g, x, y, half, "Corners", List.of("Theme", "Sharp", "Small", "Round", "Soft"), ri, i -> change(() -> p.radius = radii[i]));
        choice(g, rx, y, half, "Animations", List.of("None", "Smooth", "Quick"), p.motion, i -> change(() -> p.motion = i));
        y += 40;
        String[] bars = {"auto", "wide", "icons"};
        choice(g, x, y, half, "Side bar", List.of("Theme", "Wide", "Icons"), java.util.Arrays.asList(bars).indexOf(p.sidebar), i -> change(() -> p.sidebar = bars[i]));
        choice(g, rx, y, half, "Menu size", List.of("Smaller", "Automatic", "Bigger"), p.size + 1, i -> change(() -> p.size = i - 1));
        y += 40;
        section(g, "Extras", x, y, w);
        y += 15;
        toggle(g, x + 3, y, half - 6, "Blur the world behind", p.blur, () -> change(() -> p.blur = !p.blur));
        toggle(g, rx, y, half - 6, "Moving background", p.backdrop, () -> change(() -> p.backdrop = !p.backdrop));
        y += 18;
        toggle(g, x + 3, y, half - 6, "Client logos beside names", p.badges, () -> change(() -> p.badges = !p.badges));
        toggle(g, rx, y, half - 6, "Card for the bot I look at", p.hud, () -> change(() -> p.hud = !p.hud));
        y += 22;
        if (Ui.glass) {
            slider(g, x, y, half, "Darkness of the glass", p.glass + "%", (p.glass - 25) / 70.0, v -> {
                p.glass = 25 + (int) Math.round(v * 70);
                Ui.use(Ui.theme, p);
            });
            y += 24;
        }
        int hudW = Math.min(half, Ui.width("Move the HUD cards") + 30), backW = Math.min(half, Ui.width("Back to defaults") + 30);
        button(g, x, y, hudW, 16, "hud", "Move the HUD cards", false, true, () -> minecraft.gui.setScreen(new HudEditor()));
        button(g, x + hudW + 4, y, backW, 16, "refresh", "Back to defaults", false, true, () -> change(() -> {
            p.accent = 0;
            p.font = "";
            p.radius = -1;
            p.sidebar = "auto";
            p.size = 0;
            p.glass = 62;
            p.motion = 1;
            p.blur = p.backdrop = true;
        }));
        y += 22;
        scrollEnd(g, y - off - top);
    }

    private void sound(GuiGraphicsExtractor g, int y) {
        Prefs p = Prefs.get();
        int x = cx, w = cw, half = (w - 12) / 2, rx = x + half + 12;
        toggle(g, x + 3, y, half - 6, "Music in the menu", p.music, () -> change(() -> p.music = !p.music));
        toggle(g, rx, y, half - 6, "Clicks and ticks", p.uiSounds, () -> change(() -> p.uiSounds = !p.uiSounds));
        y += 22;
        slider(g, x, y, half, "Music volume", p.musicVolume + "%", p.musicVolume / 100.0, v -> p.musicVolume = (int) Math.round(v * 100));
        slider(g, rx, y, half, "Sound volume", p.soundVolume + "%", p.soundVolume / 100.0, v -> p.soundVolume = (int) Math.round(v * 100));
        y += 30;
        section(g, "Track", x, y, w);
        y += 14;
        String playing = MenuSound.current();
        for (int i = 0; i <= MenuSound.TRACKS.size(); i++) {
            MenuSound.Track t = i == 0 ? null : MenuSound.TRACKS.get(i - 1);
            String id = t == null ? "theme" : t.id();
            boolean on = p.track.equals(id), hov = hovered(x, y, w, 26);
            Ui.pane(g, x, y, w, 26, Ui.R, on ? Ui.alpha(Ui.ACCENT, 0.18f) : hov ? Ui.HOVER : Ui.CARD, on ? Ui.ACCENT : Ui.LINE);
            boolean live = t != null && p.music && playing.equals(id);
            if (live) for (int b = 0; b < 4; b++) {
                int bh = 3 + Math.round(9 * Math.abs((float) Math.sin(seconds() * (3.1f + b * 0.7f) + b * 1.7f)));
                Ui.fill(g, x + 9 + b * 4, y + 19 - bh, 3, bh, Ui.ACCENT);
            }
            else Ui.icon(g, t == null ? "appearance" : "music", x + 9, y + 7, 12, on ? Ui.ACCENT : MUTED);
            label(g, t == null ? "Follow the theme" : t.label(), x + 32, y + 5, TEXT);
            label(g, t == null ? "Every theme brings its own" : t.hint(), x + 32, y + 15, MUTED);
            region(x, y, w, 26, () -> change(() -> {
                p.track = id;
                p.music = true;
            }));
            y += 29;
        }
        if (y < cy + ch - 10) label(g, fit("All four pieces were made for this mod. The game's own music waits while the menu is open.", w), x, y + 2, MUTED);
    }

    @Override
    protected void released() {
        Prefs.get().save();
    }
}
