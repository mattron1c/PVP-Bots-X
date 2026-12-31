package org.altarsmp.pbx.client;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Vector2f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;

/**
 * Base for the PVPBOTSX screens: a small immediate-mode toolkit over {@link Ui}. Widgets are declared
 * while drawing; clicks are matched against the last frame's layout. The menu has its own scale - a whole
 * number of screen pixels per menu pixel, so text stays sharp whatever the game's GUI scale is.
 */
public abstract class PbxScreen extends Screen {

    /** Theme colours under the names the pages use. They change with the theme. */
    public static int TEXT, MUTED, GOLD, RED, GREEN, BLUE, DARK;

    static void recolour() {
        TEXT = Ui.TEXT;
        MUTED = Ui.MUTED;
        GOLD = Ui.ACCENT;
        RED = Ui.BAD;
        GREEN = Ui.GOOD;
        BLUE = Theme.mix(Ui.ACCENT, Ui.TEXT, 0.35f);
        DARK = Ui.ON;
    }

    /** Every page of the menu, in side bar order. */
    public enum Page {
        HOME("Home", "home", "What is going on, and the quickest ways to start something", "Bots"),
        BOTS("Bots", "bots", "Pick a bot and change anything about it", "Bots"),
        SPAWN("Spawn", "spawn", "Create one bot or a whole army", "Bots"),
        SQUAD("Orders", "orders", "Command many bots at once", "Bots"),
        PRACTICE("Practice", "practice", "Drills, duels, waves and bot battles", "Train"),
        KITS("Kits", "kits", "Make, copy and share kits", "Train"),
        TEAMS("Teams", "teams", "Team strategy, gear and orders", "Teams"),
        MISSIONS("Missions", "missions", "Send teams to areas", "Teams"),
        SUB_TEAMS("Sub-teams", "sub_teams", "Groups and their leaders", "Teams"),
        RELATIONS("Relations", "relations", "Allies and enemies", "Teams"),
        SETTINGS("Settings", "settings", "How bots fight, behave and talk", "Menu"),
        THEMES("Appearance", "appearance", "Themes, fonts, animations and music", "Menu");

        public final String label, icon, hint, group;

        Page(String label, String icon, String hint, String group) {
            this.label = label;
            this.icon = icon;
            this.hint = hint;
            this.group = group;
        }
    }

    static PbxScreen of(Page p) {
        return switch (p) {
            case TEAMS, MISSIONS, SUB_TEAMS, RELATIONS -> TeamScreen.at(p);
            case PRACTICE -> new PracticeScreen();
            case KITS -> new KitScreen();
            case THEMES -> new ThemeScreen();
            default -> ControlCenterScreen.at(p);
        };
    }

    protected PbxScreen(Component title) {
        super(title);
        Prefs.get();
    }

    // --- scale and window ------------------------------------------------------------------------

    /** Menu size in menu pixels, and how big one of those is in GUI pixels. */
    protected int vw, vh;
    private float scale = 1;
    protected int x0, y0, w, h, cx, cy, cw, ch;
    private int side;

    private void measure() {
        Window win = Minecraft.getInstance().getWindow();
        int fw = Math.max(1, win.getWidth()), fh = Math.max(1, win.getHeight()), k = 1;
        while (fw / (k + 1) >= 620 && fh / (k + 1) >= 348) k++;
        k = Math.max(1, k + Prefs.get().size);
        while (k > 1 && (fw / k < 460 || fh / k < 260)) k--;
        Ui.pixel = k;
        scale = k / (float) Math.max(1, win.getGuiScale());
        vw = Math.round(width / scale);
        vh = Math.round(height / scale);
    }

    protected void layout() {
        measure();
        w = Math.min(760, vw - 16);
        h = Math.min(440, vh - 14);
        x0 = (vw - w) / 2;
        y0 = (vh - h) / 2;
        side = Ui.slim || w < 520 ? 34 : 116;
        cx = x0 + side + 10;
        cy = y0 + 38;
        cw = w - side - 20;
        ch = h - 47;
    }

    // --- one frame ---------------------------------------------------------------------------------

    private record Hit(int x, int y, int w, int h, Runnable action, Runnable right, DoubleConsumer drag) {
    }

    private List<Hit> hits = new ArrayList<>();
    private List<Hit> building = new ArrayList<>();
    protected int mouseX, mouseY;
    private float dt;
    private long frameAt;
    protected static long started = System.currentTimeMillis();
    private static long lastDrawn, openedAt, pageAt, closingAt;
    private String tooltip, tipShown;
    private long tipSince;
    /** While something lies on top of the page, the page underneath doesn't react. */
    private boolean covered;
    private int[] clip;

    protected static float seconds() {
        return (System.currentTimeMillis() - started) / 1000f;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float pt) {
        Prefs p = Prefs.get();
        if (p.blur) extractBlurredBackground(g);
        float in = openness();
        Ui.alpha = in;
        if (p.backdrop && Ui.theme.backdrop != Theme.Backdrop.NONE) {
            g.pose().pushMatrix();
            g.pose().scale(scale, scale);
            Backdrops.draw(g, vw, vh, seconds());
            g.pose().popMatrix();
        } else g.fillGradient(0, 0, width, height, Ui.a(Ui.theme.light ? 0x50203040 : 0x66080A10), Ui.a(Ui.theme.light ? 0x70203040 : 0xA0080A10));
        Ui.alpha = 1;
    }

    /** 0 closed, 1 open. */
    private static float openness() {
        if (Ui.motion == 0) return 1;
        float len = Ui.motion == 2 ? 110f : 190f;
        long now = System.currentTimeMillis();
        if (closingAt > 0) return 1 - Math.min(1, (now - closingAt) / (len * 0.65f));
        return Ui.ease((now - openedAt) / len);
    }

    @Override
    public final void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float pt) {
        long nano = System.nanoTime(), now = System.currentTimeMillis();
        dt = frameAt == 0 ? 0 : Math.min(0.1f, (nano - frameAt) / 1.0e9f);
        frameAt = nano;
        if (now - lastDrawn > 400) {
            openedAt = pageAt = now;
            closingAt = 0;
            MenuSound.play("open", 1f);
        }
        lastDrawn = now;
        mouseX = Math.round(mx / scale);
        mouseY = Math.round(my / scale);
        building = new ArrayList<>(hits.size() + 8);
        areas = new ArrayList<>();
        tooltip = null;
        tipItem = null;
        clip = null;
        covered = paletteOpen;
        fieldsShown.clear();
        float in = openness();
        g.pose().pushMatrix();
        g.pose().scale(scale, scale);
        if (in < 1) {
            float s = 0.94f + 0.06f * in;
            g.pose().translate(vw / 2f, vh / 2f);
            g.pose().scale(s, s);
            g.pose().translate(-vw / 2f, -vh / 2f);
        }
        Ui.alpha = in;
        g.pose().pushMatrix();
        draw(g, mouseX, mouseY, pt);
        g.pose().popMatrix();
        Ui.alpha = in;
        if (focus != null && !fieldsShown.contains(focus) && focus != paletteField) focus(null);
        if (paletteOpen) {
            covered = false;
            hits = building;
            building = new ArrayList<>();
            palette(g);
        }
        toasts(g);
        hits = building;
        drawTooltip(g, now);
        Ui.alpha = 1;
        g.pose().popMatrix();
    }

    protected abstract void draw(GuiGraphicsExtractor g, int mx, int my, float pt);

    @Override
    public void tick() {
        if (closingAt > 0 && openness() <= 0.02f) {
            closingAt = 0;
            lastDrawn = 0;
            super.onClose();
        }
    }

    @Override
    public void onClose() {
        if (Ui.motion == 0) {
            lastDrawn = 0;
            super.onClose();
        } else if (closingAt == 0) {
            closingAt = System.currentTimeMillis();
            MenuSound.play("close", 1f);
        }
    }

    /** Gone at once, for things that put you straight back into the game. */
    protected void vanish() {
        closingAt = 0;
        lastDrawn = 0;
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // --- the shared frame ----------------------------------------------------------------------------

    private static final Deque<Page> BACK = new ArrayDeque<>(), FORWARD = new ArrayDeque<>();
    private static final Set<String> FOLDED = new HashSet<>();
    private Page page;
    /** The page the menu opens on next time. */
    static Page last = Page.HOME;

    /** Opens another page of the menu. */
    protected void go(Page to) {
        if (to == page) return;
        if (page != null) {
            BACK.push(page);
            if (BACK.size() > 30) BACK.removeLast();
        }
        FORWARD.clear();
        jump(to);
    }

    private void jump(Page to) {
        pageAt = System.currentTimeMillis();
        MenuSound.play("tab", 1f);
        minecraft.gui.setScreen(of(to));
    }

    /** Restarts the page's entrance, for pages with pages inside them. */
    protected void turned() {
        pageAt = System.currentTimeMillis();
    }

    /** Where the header's back arrow leads first (out of a bot, out of the editor). */
    protected boolean stepBack() {
        return false;
    }

    private void back() {
        if (stepBack()) {
            turned();
            return;
        }
        if (BACK.isEmpty()) return;
        if (page != null) FORWARD.push(page);
        jump(BACK.pop());
    }

    /** Extra title behind the page's own ("Bots / Ace"). */
    protected String crumb() {
        return "";
    }

    protected void frame(GuiGraphicsExtractor g, Page page, String info) {
        this.page = last = page;
        Theme t = Ui.theme;
        boolean vanilla = t.shape == Theme.Shape.VANILLA;
        if (!vanilla) Ui.shadow(g, x0, y0, w, h, Ui.glass ? 0.38f : 0.55f);
        Ui.round(g, x0, y0, w, h, Ui.R + 2, Ui.WIN);
        if (Ui.glass) glassLight(g);
        // side bar
        int sw = side;
        if (Ui.glass) {
            // The side bar is a second pane, floating inside the first.
            Ui.round(g, x0 + 4, y0 + 4, sw - 5, h - 8, Ui.R, t.side);
            Ui.sheen(g, x0 + 4, y0 + 4, sw - 5, h - 8, Ui.R, 0.045f);
            Ui.rim(g, x0 + 4, y0 + 4, sw - 5, h - 8, Ui.R, 0.42f);
        } else if (Ui.R > 0) {
            // Left corners round, right side straight: a rounded box with its right half squared off.
            Ui.round(g, x0, y0, sw, h, Ui.R + 2, t.side);
            Ui.fill(g, x0 + sw - Ui.R - 2, y0, Ui.R + 2, h, t.side);
        } else Ui.fill(g, x0, y0, sw, h, t.side);
        if (t.shape != Theme.Shape.CHUNKY && !Ui.glass) Ui.fill(g, x0 + sw, y0 + (Ui.R > 0 ? 1 : 0), 1, h - (Ui.R > 0 ? 2 : 0), Ui.alpha(Ui.LINE, 0.8f));
        if (vanilla) {
            Ui.fill(g, x0, y0, w, 1, 0xFF9A9A9A);
            Ui.fill(g, x0, y0, 1, h, 0xFF9A9A9A);
            Ui.fill(g, x0, y0 + h - 1, w, 1, 0xFF1C1C1C);
            Ui.fill(g, x0 + w - 1, y0, 1, h, 0xFF1C1C1C);
        } else if (Ui.glass) Ui.rim(g, x0, y0, w, h, Ui.R + 2, 0.95f);
        else Ui.ring(g, x0, y0, w, h, Ui.R + 2, Ui.LINE);
        if (t.shape == Theme.Shape.CHUNKY) Ui.fill(g, x0, y0 + h - 3, w, 3, Ui.ACCENT);
        sidebar(g, sw);

        // header
        int hx = x0 + sw + 10, hy = y0 + 9;
        boolean canBack = !BACK.isEmpty() || !crumb().isEmpty(), canFwd = !FORWARD.isEmpty();
        iconButton(g, hx, hy, 18, "back", canBack ? "Back" : "", canBack, this::back);
        iconButton(g, hx + 20, hy, 18, "forward", canFwd ? "Forward" : "", canFwd, () -> {
            if (this.page != null) BACK.push(this.page);
            jump(FORWARD.pop());
        });
        int tx = hx + 46;
        String head = Ui.head(page.label);
        Ui.big(g, head, tx, hy + 3, crumb().isEmpty() ? TEXT : MUTED);
        tx += Ui.bigWidth(head) + 6;
        if (!crumb().isEmpty()) {
            Ui.icon(g, "forward", tx, hy + 4, 10, MUTED);
            tx += 14;
            String c = Ui.fitted(crumb(), 110);
            Ui.big(g, c, tx, hy + 3, TEXT);
            tx += Ui.bigWidth(c) + 8;
        }
        int right = x0 + w - 28;
        iconButton(g, right, hy, 18, "close", "Close (Esc)", true, this::onClose);
        right -= headerTools(g, right - 6, hy) + 6;
        String line = ClientState.received ? info : "Waiting for the server... (it needs PVPBOTSX, and you need op)";
        if (right - tx > 60) Ui.text(g, Ui.fitted(line, right - tx - 10), tx + 2, hy + 6, MUTED);

        // the page itself slides in under the header
        float e = Ui.motion == 0 ? 1 : Ui.ease((System.currentTimeMillis() - pageAt) / (Ui.motion == 2 ? 120f : 220f));
        if (e < 1) {
            g.pose().translate((1 - e) * 12, 0);
            Ui.alpha *= 0.25f + 0.75f * e;
        }
    }

    /** What makes a flat dark box read as glass: light from above, a spot that follows the pointer, a gleam as it opens. */
    private void glassLight(GuiGraphicsExtractor g) {
        Ui.sheen(g, x0, y0, w, h, Ui.R + 2, 0.075f);
        g.enableScissor(x0 + 1, y0 + 1, x0 + w - 1, y0 + h - 1);
        Ui.glow(g, mouseX, mouseY, 230, Ui.alpha(0xFFFFFFFF, 0.085f));
        Ui.glow(g, mouseX, mouseY, 420, Ui.alpha(Ui.ACCENT, 0.07f));
        float t = (System.currentTimeMillis() - openedAt) / 900f;
        if (Ui.motion != 0 && t < 1 && closingAt == 0) {
            float e = Ui.ease(t);
            g.pose().pushMatrix();
            g.pose().translate(x0 - 140 + (w + 280) * e, y0 + h / 2f);
            g.pose().rotate(0.42f);
            for (int i = 0; i < 3; i++) {
                int half = 46 - i * 14;
                Ui.fill(g, -half, -h, half * 2, h * 2, Ui.alpha(0xFFFFFFFF, 0.045f * (1 - e * 0.6f)));
            }
            g.pose().popMatrix();
        }
        g.disableScissor();
    }

    /** Things a page wants at the right end of the header, drawn leftwards from {@code right}. @return width used */
    protected int headerTools(GuiGraphicsExtractor g, int right, int y) {
        return 0;
    }

    private void sidebar(GuiGraphicsExtractor g, int sw) {
        Theme t = Ui.theme;
        boolean wide = sw > 60;
        int x = x0 + 5, iw = sw - 10, y = y0 + 9;
        int logo = t.shape == Theme.Shape.CHUNKY ? 0xFFFFFFFF : Ui.ACCENT;
        Ui.icon(g, "relations", wide ? x + 4 : x0 + (sw - 16) / 2, y, 16, logo);
        if (wide) {
            Ui.text(g, "PVP", x + 24, y + 5, t.sideOn);
            Ui.text(g, "BOTSX", x + 24 + Ui.width("PVP"), y + 5, logo);
        }
        y += 24;
        // search
        boolean sh = hovered(x, y, iw, 17);
        Ui.round(g, x, y, iw, 17, Math.min(Ui.R, 4), sh ? t.sideActive : Ui.alpha(t.sideActive, 0.55f));
        if (sh) Ui.ring(g, x, y, iw, 17, Math.min(Ui.R, 4), Ui.alpha(Ui.ACCENT, 0.6f));
        Ui.icon(g, "search", wide ? x + 5 : x0 + (sw - 9) / 2, y + 4, 9, t.sideText);
        if (wide) {
            Ui.text(g, "Search", x + 18, y + 5, t.sideText);
            String k = "Ctrl K";
            if (Ui.width(k) + Ui.width("Search") < iw - 32) Ui.text(g, k, x + iw - Ui.width(k) - 5, y + 5, Ui.alpha(t.sideText, 0.5f));
        } else tip(x, y, iw, 17, "Search everything (Ctrl K)");
        region(x, y, iw, 17, this::openPalette);
        y += 21;

        int foot = y0 + h - (wide ? 48 : 66), rows = 0, groups = 0;
        String last = "";
        for (Page p : Page.values()) {
            if (!p.group.equals(last)) {
                groups++;
                last = p.group;
            }
            if (!wide || !FOLDED.contains(p.group)) rows++;
        }
        int headH = wide ? 13 : 5, rowH = Math.max(12, Math.min(19, (foot - y - groups * headH) / Math.max(1, rows)));
        last = "";
        for (Page p : Page.values()) {
            boolean folded = wide && FOLDED.contains(p.group);
            if (!p.group.equals(last)) {
                last = p.group;
                if (wide) {
                    boolean gh = hovered(x, y, iw, headH);
                    Ui.text(g, Ui.head(p.group), x + 5, y + 4, Ui.alpha(t.sideText, gh ? 1 : 0.6f));
                    g.pose().pushMatrix();
                    g.pose().translate(x + iw - 8, y + 7);
                    g.pose().rotate((float) Math.toRadians(-90 * anim("fold" + p.group, folded ? 1 : 0, 10)));
                    Ui.icon(g, "down", -4, -4, 8, Ui.alpha(t.sideText, 0.6f));
                    g.pose().popMatrix();
                    String grp = p.group;
                    region(x, y, iw, headH, () -> {
                        if (!FOLDED.remove(grp)) FOLDED.add(grp);
                    });
                } else if (y > y0 + 60) Ui.fill(g, x + 6, y + 1, iw - 12, 1, Ui.alpha(t.sideText, 0.2f));
                y += headH;
            }
            if (folded) continue;
            boolean on = p == page, hov = hovered(x, y, iw, rowH - 1);
            float lit = anim("nav" + p.name(), on ? 1 : 0, 9), hv = anim("navh" + p.name(), hov && !on ? 1 : 0, 12);
            if (Ui.glass) {
                float s = Math.max(lit, hv * 0.4f);
                if (s > 0) {
                    Ui.round(g, x, y, iw, rowH - 1, 8, Ui.alpha(t.sideActive, s));
                    Ui.round(g, x, y, iw, rowH - 1, 8, Ui.alpha(Ui.ACCENT, 0.24f * lit));
                    Ui.rim(g, x, y, iw, rowH - 1, 8, 0.8f * s);
                }
            } else {
                if (lit > 0) Ui.round(g, x, y, iw, rowH - 1, Math.min(Ui.R, 6), Ui.alpha(t.sideActive, lit));
                if (hv > 0) Ui.ring(g, x, y, iw, rowH - 1, Math.min(Ui.R, 6), Ui.alpha(t.sideText, hv * 0.35f));
            }
            if (lit > 0 && wide && !Ui.glass) {
                int bh = Math.round((rowH - 7) * lit);
                Ui.round(g, x - 1, y + (rowH - 1 - bh) / 2, 2, bh, 0, Ui.alpha(logo, lit));
            }
            int c = Theme.mix(t.sideText, t.sideOn, Math.max(lit, hv));
            int size = Math.min(11, rowH - 4);
            Ui.icon(g, p.icon, wide ? x + 7 : x0 + (sw - size) / 2, y + (rowH - 1 - size) / 2, size, c);
            if (wide) Ui.text(g, p.label, x + 24 + Math.round(hv * 2), y + (rowH - 9) / 2 + 1, c);
            else tip(x, y, iw, rowH - 1, p.label + " - " + p.hint);
            if (!on) region(x, y, iw, rowH - 1, () -> go(p));
            y += rowH;
        }

        // foot: HUD editor, player, sound
        Prefs prefs = Prefs.get();
        int fy = y0 + h - (wide ? 43 : 62);
        Ui.fill(g, x + 4, fy - 3, iw - 8, 1, Ui.alpha(t.sideText, 0.16f));
        boolean hh = hovered(x, fy, iw, 15);
        if (hh) Ui.round(g, x, fy, iw, 15, Math.min(Ui.R, 4), Ui.alpha(t.sideActive, 0.8f));
        Ui.icon(g, "hud", wide ? x + 7 : x0 + (sw - 10) / 2, fy + 3, 10, hh ? t.sideOn : t.sideText);
        if (wide) Ui.text(g, "Edit HUD", x + 24, fy + 4, hh ? t.sideOn : t.sideText);
        else tip(x, fy, iw, 15, "Edit HUD");
        region(x, fy, iw, 15, () -> minecraft.gui.setScreen(new HudEditor()));
        fy += 18;
        String icon = prefs.music ? "music" : "mute";
        int mx0 = wide ? x + iw - 15 : x0 + (sw - 14) / 2, my0 = fy + (wide ? 3 : 0);
        boolean mh = hovered(mx0, my0, 14, 14);
        Ui.icon(g, icon, mx0 + 2, my0 + 2, 10, mh ? t.sideOn : t.sideText);
        tip(mx0, my0, 14, 14, prefs.music ? "Menu music on - " + MenuSound.current() : "Menu music off");
        if (minecraft.player != null) {
            int hx = wide ? x + 4 : x0 + (sw - 16) / 2, hy = wide ? fy + 1 : fy + 18;
            face(g, minecraft.player.getUUID(), hx, hy, 16);
            if (wide) {
                Ui.text(g, Ui.fitted(minecraft.player.getGameProfile().name(), iw - 42), x + 24, fy + 1, t.sideOn);
                Ui.text(g, "Fabric 26.2", x + 24, fy + 11, Ui.alpha(t.sideText, 0.6f));
            }
        }
        region(mx0, my0, 14, 14, () -> {
            prefs.music = !prefs.music;
            prefs.save();
        });
    }

    // --- search everything -------------------------------------------------------------------------------

    private boolean paletteOpen;
    private Field paletteField;
    private int paletteAt;
    private long paletteSince;

    private record Found(String icon, ItemStack item, String label, String hint, Runnable run) {
    }

    private List<Found> found = List.of();
    private String foundFor;

    private void openPalette() {
        paletteOpen = true;
        paletteSince = System.currentTimeMillis();
        paletteAt = 0;
        foundFor = null;
        paletteField = new Field(40, "Search pages, bots, kits, drills, themes...");
        focus(paletteField);
        MenuSound.play("tab", 1.2f);
    }

    private void closePalette() {
        paletteOpen = false;
        focus(null);
    }

    private List<Found> search(String q) {
        List<Found> out = new ArrayList<>();
        for (Page p : Page.values()) add(out, q, new Found(p.icon, null, p.label, p.hint, () -> go(p)));
        for (ClientState.BotView b : ClientState.bots) {
            if (out.size() > 40) break;
            if (!q.isEmpty()) add(out, q, new Found("bots", null, b.name, "Bot  -  " + b.kit, () -> minecraft.gui.setScreen(new ControlCenterScreen(b.id))));
        }
        for (String k : ClientState.kits) {
            if (!q.isEmpty() && !k.equals("random")) add(out, q, new Found(null, kitIcon(k), k, "Edit this kit", () -> minecraft.gui.setScreen(KitScreen.edit(k))));
        }
        if (!q.isEmpty()) {
            for (var d : org.altarsmp.pbx.practice.Drill.values()) {
                add(out, q, new Found("practice", null, d.label, "Start this drill", () -> PracticeScreen.start(this, d)));
            }
            for (Theme t : Theme.ALL) add(out, q, new Found("appearance", null, t.label, "Use this theme", () -> {
                Prefs.get().theme = t.id;
                Prefs.get().save();
                layout();
            }));
        }
        add(out, q, new Found("chat", null, "Silence all bots", "No bot talks in chat any more", () -> cmd("pbx chat false")));
        add(out, q, new Found("stop", null, "Pause every bot", "They stand still until resumed", () -> cmd("pbx pause")));
        add(out, q, new Found("play", null, "Resume every bot", "", () -> cmd("pbx resume")));
        add(out, q, new Found("save", null, "Save now", "Bots, skins and settings", () -> cmd("pbx save")));
        return out;
    }

    private static void add(List<Found> out, String q, Found f) {
        if (q.isEmpty() || f.label.toLowerCase(Locale.ROOT).contains(q) || f.hint.toLowerCase(Locale.ROOT).contains(q)) out.add(f);
    }

    private void palette(GuiGraphicsExtractor g) {
        float in = Ui.motion == 0 ? 1 : Ui.ease((System.currentTimeMillis() - paletteSince) / 140f);
        Ui.fill(g, 0, 0, vw, vh, Ui.alpha(0xFF000000, 0.45f * in));
        region(0, 0, vw, vh, this::closePalette);
        int pw = Math.min(320, vw - 40), px = (vw - pw) / 2, py = y0 + 34 - Math.round((1 - in) * 10);
        String q = paletteField.getValue().trim().toLowerCase(Locale.ROOT);
        if (!q.equals(foundFor)) {
            foundFor = q;
            found = search(q);
            paletteAt = 0;
        }
        int n = Math.min(9, found.size()), ph = 30 + Math.max(1, n) * 20 + 4;
        float was = Ui.alpha;
        Ui.alpha *= in;
        Ui.shadow(g, px, py, pw, ph, 0.6f);
        Ui.pane(g, px, py, pw, ph, Ui.R + 2, Ui.pop(Ui.WIN), Ui.LINE);
        region(px, py, pw, ph, () -> { });
        Ui.icon(g, "search", px + 9, py + 9, 11, Ui.ACCENT);
        paletteField.draw(g, px + 26, py + 4, pw - 36, 20);
        Ui.fill(g, px + 6, py + 26, pw - 12, 1, Ui.LINE);
        if (n == 0) Ui.text(g, "Nothing found.", px + 12, py + 36, MUTED);
        int from = Math.max(0, Math.min(paletteAt - 4, found.size() - n));
        for (int i = 0; i < n; i++) {
            int at = from + i, ry = py + 29 + i * 20;
            Found f = found.get(at);
            if (hovered(px + 4, ry, pw - 8, 19)) paletteAt = at;
            boolean on = at == paletteAt;
            if (on) Ui.round(g, px + 4, ry, pw - 8, 19, Math.min(Ui.R, 6), HOVERED());
            if (f.item != null) g.item(f.item, px + 7, ry + 1);
            else Ui.icon(g, f.icon, px + 10, ry + 5, 10, on ? Ui.ACCENT : MUTED);
            Ui.text(g, f.label, px + 28, ry + 6, TEXT);
            Ui.text(g, Ui.fitted(f.hint, pw - 60 - Ui.width(f.label)), px + 36 + Ui.width(f.label), ry + 6, MUTED);
            region(px + 4, ry, pw - 8, 19, () -> pick(f));
        }
        Ui.alpha = was;
    }

    private static int HOVERED() {
        return Ui.HOVER;
    }

    private void pick(Found f) {
        closePalette();
        f.run.run();
    }

    // --- short messages ------------------------------------------------------------------------------------

    private static String toast = "";
    private static long toastAt;

    public static void toast(String text) {
        toast = text;
        toastAt = System.currentTimeMillis();
    }

    private void toasts(GuiGraphicsExtractor g) {
        long age = System.currentTimeMillis() - toastAt;
        if (toast.isEmpty() || age > 2600) return;
        float in = Math.min(Ui.ease(age / 180f), age > 2300 ? (2600 - age) / 300f : 1);
        int tw = Math.min(vw - 40, Ui.width(toast) + 34), tx = (vw - tw) / 2, ty = y0 + h - 30 + Math.round((1 - in) * 14);
        float was = Ui.alpha;
        Ui.alpha *= in;
        Ui.shadow(g, tx, ty, tw, 20, 0.5f);
        Ui.pane(g, tx, ty, tw, 20, Ui.R, Ui.pop(Ui.CARD), Ui.ACCENT);
        Ui.icon(g, "check", tx + 8, ty + 5, 10, Ui.ACCENT);
        Ui.text(g, Ui.fitted(toast, tw - 30), tx + 23, ty + 6, TEXT);
        Ui.alpha = was;
    }

    // --- tooltips --------------------------------------------------------------------------------------------

    protected void tip(int x, int y, int w, int h, String text) {
        if (text != null && !text.isEmpty() && hovered(x, y, w, h)) tooltip = text;
    }

    private ItemStack tipItem;

    /** The game's own description of an item, in the menu's tooltip. */
    protected void tip(int x, int y, int w, int h, ItemStack s) {
        if (s.isEmpty() || !hovered(x, y, w, h)) return;
        tooltip = s.getHoverName().getString();
        tipItem = s;
    }

    private void drawTooltip(GuiGraphicsExtractor g, long now) {
        if (tooltip == null || closingAt > 0) {
            tipShown = null;
            return;
        }
        if (!tooltip.equals(tipShown)) {
            // Moving along a row of buttons swaps the text at once; only the first one waits.
            if (tipShown == null) tipSince = now + 250;
            tipShown = tooltip;
        }
        if (now < tipSince) return;
        float in = Ui.motion == 0 ? 1 : Math.min(1, (now - tipSince) / 100f);
        List<FormattedCharSequence> lines;
        if (tipItem == null) lines = Ui.split(tooltip, 190);
        else {
            lines = new ArrayList<>();
            for (Component c : getTooltipFromItem(minecraft, tipItem)) lines.add(c.getVisualOrderText());
        }
        int tw = 0;
        for (FormattedCharSequence l : lines) tw = Math.max(tw, font.width(l));
        int bw = tw + 12, bh = lines.size() * 10 + 8, x = Math.min(vw - bw - 4, mouseX + 9), y = mouseY + 12;
        if (y + bh > vh - 4) y = mouseY - bh - 6;
        float was = Ui.alpha;
        Ui.alpha *= in;
        g.nextStratum();
        Ui.shadow(g, x, y, bw, bh, 0.45f);
        // Items bring their own light lettering, which needs a dark box in every theme.
        Ui.pane(g, x, y, bw, bh, Math.min(4, Ui.R), tipItem != null && Ui.theme.light ? 0xF4241F2B : Ui.pop(Theme.mix(Ui.solid(Ui.WIN), Ui.solid(Ui.CARD), 0.5f)), Ui.LINE);
        for (int i = 0; i < lines.size(); i++) g.text(font, lines.get(i), x + 6, y + 5 + i * 10, Ui.a(TEXT), Ui.theme.shadow);
        Ui.alpha = was;
    }

    // --- hit testing --------------------------------------------------------------------------------------------

    protected boolean hovered(int x, int y, int w, int h) {
        if (covered || closingAt > 0) return false;
        if (clip != null && (mouseX < clip[0] || mouseY < clip[1] || mouseX >= clip[2] || mouseY >= clip[3])) return false;
        return mouseX >= x && mouseY >= y && mouseX < x + w && mouseY < y + h;
    }

    protected void region(int x, int y, int w, int h, Runnable action) {
        hit(x, y, w, h, action, null, null);
    }

    protected void region(int x, int y, int w, int h, Runnable action, Runnable right) {
        hit(x, y, w, h, action, right, null);
    }

    private void hit(int x, int y, int w, int h, Runnable action, Runnable right, DoubleConsumer drag) {
        int x1 = x + w, y1 = y + h;
        if (clip != null) {
            x = Math.max(x, clip[0]);
            y = Math.max(y, clip[1]);
            x1 = Math.min(x1, clip[2]);
            y1 = Math.min(y1, clip[3]);
            if (x1 <= x || y1 <= y) return;
        }
        if (!covered) building.add(new Hit(x, y, x1 - x, y1 - y, action, right, drag));
    }

    // --- animation -----------------------------------------------------------------------------------------------

    private static final Map<String, Float> ANIMS = new HashMap<>();

    /** A value that glides to its target, remembered by name. */
    protected float anim(String key, float target, float speed) {
        if (Ui.motion == 0) return target;
        Float v = ANIMS.get(key);
        if (v == null) {
            if (target != 0) ANIMS.put(key, target);
            return target;
        }
        float k = Math.min(1, dt * speed * (Ui.motion == 2 ? 1.8f : 1f)), n = v + (target - v) * k;
        if (Math.abs(target - n) < 0.004f) n = target;
        if (n == 0) ANIMS.remove(key);
        else ANIMS.put(key, n);
        return n;
    }

    /** Hover glow: starts from nothing, unlike {@link #anim} which starts at its target. */
    protected float glow(String key, boolean on) {
        if (Ui.motion == 0) return on ? 1 : 0;
        if (on && !ANIMS.containsKey(key)) {
            ANIMS.put(key, 0.001f);
            MenuSound.play("hover", 1f);
        }
        return ANIMS.containsKey(key) ? anim(key, on ? 1 : 0, 12) : 0;
    }

    // --- scrolling --------------------------------------------------------------------------------------------------

    private static final class Scroll {
        float at, to;
        int max;
    }

    private record Area(String key, int x, int y, int w, int h) {
    }

    private static final Map<String, Scroll> SCROLLS = new HashMap<>();
    private List<Area> areas = new ArrayList<>();
    private Area open;
    private int[] outer;

    /** Starts a scrolling box. Draw its content at y + the returned offset, then call {@link #scrollEnd}. */
    protected int scrollStart(GuiGraphicsExtractor g, String key, int x, int y, int w, int h) {
        Scroll s = SCROLLS.computeIfAbsent(key, k -> new Scroll());
        s.at += (s.to - s.at) * (Ui.motion == 0 ? 1 : Math.min(1, dt * 16));
        if (Math.abs(s.to - s.at) < 0.4f) s.at = s.to;
        open = new Area(key, x, y, w, h);
        areas.add(open);
        g.enableScissor(x, y, x + w, y + h);
        outer = clip;
        clip = new int[]{x, y, x + w, y + h};
        return -Math.round(s.at);
    }

    protected void scrollEnd(GuiGraphicsExtractor g, int content) {
        Area a = open;
        Scroll s = SCROLLS.get(a.key);
        g.disableScissor();
        clip = outer;
        s.max = Math.max(0, content - a.h);
        s.to = Math.max(0, Math.min(s.max, s.to));
        if (s.max == 0) return;
        int bg = Ui.glass ? Ui.alpha(Ui.WIN, 0.45f) : Ui.WIN, clear = Ui.alpha(bg, 0);
        if (s.at > 1) g.fillGradient(a.x, a.y, a.x + a.w - 5, a.y + 12, Ui.a(bg), Ui.a(clear));
        if (s.at < s.max - 1) g.fillGradient(a.x, a.y + a.h - 14, a.x + a.w - 5, a.y + a.h, Ui.a(clear), Ui.a(bg));
        int bx = a.x + a.w - 3, thumb = Math.max(18, a.h * a.h / content), ty = a.y + Math.round((a.h - thumb) * (s.at / s.max));
        boolean hov = hovered(bx - 3, a.y, 7, a.h);
        Ui.round(g, bx, a.y, 3, a.h, 0, Ui.alpha(Ui.TEXT, 0.06f));
        Ui.round(g, bx, ty, 3, thumb, 0, hov ? Ui.ACCENT : Ui.alpha(Ui.TEXT, 0.28f));
        hit(bx - 3, a.y, 7, a.h, null, null, v -> s.to = (float) Math.max(0, Math.min(s.max, (v - a.y - thumb / 2.0) / (a.h - thumb) * s.max)));
    }

    protected static void scrollTop(String key) {
        Scroll s = SCROLLS.get(key);
        if (s != null) s.at = s.to = 0;
    }

    /** The old thin bar, for lists that scroll by rows. */
    protected void scrollbar(GuiGraphicsExtractor g, int x, int y, int height, int total, int visible, int at) {
        if (total <= visible || visible <= 0) return;
        int thumb = Math.max(14, height * visible / total), ty = y + (height - thumb) * at / Math.max(1, total - visible);
        Ui.round(g, x, y, 2, height, 0, Ui.alpha(Ui.TEXT, 0.08f));
        Ui.round(g, x, ty, 2, thumb, 0, Ui.ACCENT);
    }

    // --- widgets ---------------------------------------------------------------------------------------------------------

    private static final Identifier VANILLA = Identifier.withDefaultNamespace("widget/button"),
            VANILLA_HOVER = Identifier.withDefaultNamespace("widget/button_highlighted"),
            VANILLA_OFF = Identifier.withDefaultNamespace("widget/button_disabled");

    /** The body of a button in the theme's shape. {@code lit} is the hover glow. */
    private void body(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean active, boolean enabled, float lit, int strong, int strong2) {
        int r = Math.min(Ui.R, h / 3);
        switch (Ui.theme.shape) {
            case VANILLA -> {
                g.blitSprite(RenderPipelines.GUI_TEXTURED, !enabled ? VANILLA_OFF : lit > 0.3f || active ? VANILLA_HOVER : VANILLA, x, y, w, h, Ui.alpha);
                if (active) Ui.fill(g, x + 2, y + h - 3, w - 4, 1, strong);
            }
            case CHUNKY -> {
                int top = !enabled ? Ui.alpha(Ui.OFF, 0.5f) : active ? strong : Theme.mix(Ui.OFF, Ui.ACCENT2, lit * 0.6f);
                Ui.fill(g, x, y, w, h, top);
                Ui.fill(g, x, y + h - 2, w, 2, enabled ? active ? Theme.mix(strong, 0xFFFFFFFF, 0.45f) : Theme.mix(Ui.LINE, Ui.ACCENT, lit) : Ui.LINE);
                if (enabled) Ui.ring(g, x, y, w, h, 0, Ui.alpha(Theme.mix(Ui.LINE, Ui.ACCENT, lit), 0.8f));
            }
            case GLASS -> {
                r = Math.min(Ui.R, h / 2);
                if (active) {
                    Ui.gradient(g, x, y, w, h, r, Ui.alpha(Theme.mix(strong, 0xFFFFFFFF, 0.08f + lit * 0.14f), 0.92f), Ui.alpha(strong2, 0.86f));
                    Ui.rim(g, x, y, w, h, r, 0.95f);
                } else {
                    Ui.round(g, x, y, w, h, r, enabled ? Theme.mix(Ui.CARD, Ui.HOVER, lit) : Ui.alpha(Ui.CARD, 0.5f));
                    if (enabled) Ui.sheen(g, x, y, w, h, r, 0.05f + 0.09f * lit);
                    Ui.rim(g, x, y, w, h, r, enabled ? 0.45f + 0.5f * lit : 0.16f);
                }
            }
            default -> {
                if (active) Ui.gradient(g, x, y, w, h, r, Theme.mix(strong, 0xFFFFFFFF, lit * 0.12f), strong2);
                else {
                    Ui.pane(g, x, y, w, h, r, enabled ? Theme.mix(Ui.CARD, Ui.HOVER, lit) : Ui.alpha(Ui.CARD, 0.45f), enabled ? Theme.mix(Ui.LINE, Ui.ACCENT, lit * 0.75f) : Ui.alpha(Ui.LINE, 0.5f));
                }
            }
        }
    }

    private String key(String kind, int x, int y) {
        return kind + x + "," + y;
    }

    /** A themed button. {@code active} draws the lit "selected" state. */
    protected void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, boolean active, boolean enabled, Runnable action) {
        boolean hov = enabled && hovered(x, y, w, h);
        float lit = enabled ? glow(key("b", x, y), hov) : 0;
        body(g, x, y, w, h, active, enabled, lit, Ui.ACCENT, Ui.ACCENT2);
        String text = Ui.fitted(label, w - 6);
        boolean vanilla = Ui.theme.shape == Theme.Shape.VANILLA;
        int c = !enabled ? Ui.alpha(MUTED, 0.6f) : active && !vanilla ? Ui.ON : Theme.mix(TEXT, vanilla ? 0xFFFFFFA0 : Ui.theme.light ? Ui.ACCENT2 : 0xFFFFFFFF, lit);
        Ui.centered(g, text, x + w / 2, y + (h - 8) / 2 + (vanilla ? 0 : 1), c);
        if (enabled) region(x, y, w, h, action);
        if (Ui.cut(text, label)) tip(x, y, w, h, label);     // cut short: hovering shows the rest
    }

    protected void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, Runnable action) {
        button(g, x, y, w, h, label, false, true, action);
    }

    /** A button with an icon before its label. */
    protected void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String icon, String label, boolean active, boolean enabled, Runnable action) {
        button(g, x, y, w, h, "", active, enabled, action);
        int c = !enabled ? Ui.alpha(MUTED, 0.6f) : active && Ui.theme.shape != Theme.Shape.VANILLA ? Ui.ON : TEXT;
        String text = Ui.fitted(label, w - 24);
        int tw = Ui.width(text) + (text.isEmpty() ? 0 : 14), sx = x + (w - tw) / 2;
        if (text.isEmpty()) sx = x + (w - 10) / 2;
        Ui.icon(g, icon, sx, y + (h - 10) / 2, 10, c);
        Ui.text(g, text, sx + 14, y + (h - 8) / 2 + 1, c);
        if (Ui.cut(text, label)) tip(x, y, w, h, label);
    }

    protected void iconButton(GuiGraphicsExtractor g, int x, int y, int size, String icon, String tip, boolean enabled, Runnable action) {
        boolean hov = enabled && hovered(x, y, size, size);
        float lit = glow(key("i", x, y), hov);
        if (lit > 0) Ui.round(g, x, y, size, size, Math.min(Ui.R, 5), Ui.alpha(Ui.HOVER, lit));
        int s = Math.max(8, size - 8);
        Ui.icon(g, icon, x + (size - s) / 2, y + (size - s) / 2, s, !enabled ? Ui.alpha(MUTED, 0.35f) : Theme.mix(MUTED, TEXT, lit));
        tip(x, y, size, size, tip);
        if (enabled) region(x, y, size, size, action);
    }

    /** For things that can't be undone: red lettering, and solid red once it wants the second click. */
    protected void danger(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, boolean armed, Runnable action) {
        float lit = glow(key("d", x, y), hovered(x, y, w, h));
        body(g, x, y, w, h, armed, true, lit, 0xFFE2586A, 0xFFA32B40);
        Ui.centered(g, Ui.fitted(label, w - 6), x + w / 2, y + (h - 8) / 2 + 1, armed ? 0xFFFFFFFF : RED);
        region(x, y, w, h, action);
    }

    /** Left click cycles forwards, right click backwards. */
    protected void cycler(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, Runnable next, Runnable prev) {
        boolean hov = hovered(x, y, w, h);
        float lit = glow(key("b", x, y), hov);
        body(g, x, y, w, h, false, true, lit, Ui.ACCENT, Ui.ACCENT2);
        Ui.icon(g, "back", x + 3, y + (h - 8) / 2, 8, Theme.mix(MUTED, Ui.ACCENT, lit));
        Ui.icon(g, "forward", x + w - 11, y + (h - 8) / 2, 8, Theme.mix(MUTED, Ui.ACCENT, lit));
        String text = Ui.fitted(label, w - 26);
        Ui.centered(g, text, x + w / 2, y + (h - 8) / 2 + 1, TEXT);
        if (Ui.cut(text, label)) tip(x, y, w, h, label);
        // The arrows do what they show; anywhere else is left for next, right for previous.
        region(x, y, w, h, next, prev);
        region(x, y, 14, h, prev, prev);
    }

    protected void toggle(GuiGraphicsExtractor g, int x, int y, int w, String label, boolean on, Runnable action) {
        boolean hov = hovered(x, y, w, 12);
        float lit = glow(key("t", x, y), hov), k = anim("tg" + label + x + "," + y, on ? 1 : 0, 14);
        if (lit > 0) Ui.round(g, x - 3, y - 2, w + 3, 16, Math.min(Ui.R, 4), Ui.alpha(Ui.HOVER, lit * 0.8f));
        track(g, x, y + 1, k);
        Ui.text(g, Ui.fitted(label, w - 26), x + 25, y + 3, Theme.mix(on ? TEXT : MUTED, TEXT, lit));
        region(x, y, w, 12, () -> {
            MenuSound.play(on ? "off" : "on", 1f);
            action.run();
        });
    }

    /** The sliding part of a switch, 20 x 10. */
    protected void track(GuiGraphicsExtractor g, int x, int y, float k) {
        int off = Ui.theme.light ? 0xFFC3CCD6 : Theme.mix(Ui.OFF, Ui.TEXT, 0.12f), knob = Math.round(x + 1 + k * 10);
        if (Ui.R == 0) {
            Ui.fill(g, x, y, 20, 10, Theme.mix(off, Ui.ACCENT, k));
            Ui.ring(g, x, y, 20, 10, 0, Ui.alpha(0xFF000000, 0.35f));
            Ui.fill(g, knob + 1, y + 2, 6, 6, 0xFFFFFFFF);
        } else {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.sprite("pill"), x, y, 20, 10, Ui.a(Theme.mix(off, Ui.ACCENT, k)));
            Ui.dot(g, knob, y + 1, 8, 0xFFFFFFFF);
        }
    }

    /** A labelled number with - and + around it. Right click or shift for bigger steps is up to the caller. */
    protected void stepper(GuiGraphicsExtractor g, int x, int y, int w, String label, String value, Runnable less, Runnable more) {
        Ui.text(g, Ui.fitted(label, w - 70), x, y + 4, TEXT);
        int bx = x + w - 66;
        Ui.pane(g, bx, y, 66, 15, Math.min(Ui.R, 5), Ui.FIELD, Ui.LINE);
        iconButton(g, bx, y, 15, "minus", "", true, less);
        iconButton(g, bx + 51, y, 15, "plus", "", true, more);
        Ui.centered(g, Ui.fitted(value, 34), bx + 33, y + 4, Ui.ACCENT);
    }

    /** A slider from 0 to 1. */
    protected void slider(GuiGraphicsExtractor g, int x, int y, int w, String label, String shown, double value, DoubleConsumer set) {
        Ui.text(g, label, x, y, TEXT);
        Ui.text(g, shown, x + w - Ui.width(shown), y, Ui.ACCENT);
        int ty = y + 13, kx = x + (int) Math.round((w - 8) * Math.max(0, Math.min(1, value)));
        boolean hov = hovered(x - 2, ty - 5, w + 4, 12);
        Ui.round(g, x, ty, w, 3, 0, Ui.OFF);
        Ui.round(g, x, ty, kx - x + 4, 3, 0, Ui.ACCENT);
        if (Ui.R == 0) Ui.fill(g, kx, ty - 3, 6, 9, 0xFFFFFFFF);
        else Ui.dot(g, kx, ty - 3, 9, hov ? 0xFFFFFFFF : 0xFFE6E9EF);
        hit(x - 2, ty - 5, w + 4, 13, null, null, v -> set.accept(Math.max(0, Math.min(1, (v2x - x - 4) / (w - 8.0)))));
    }

    private double v2x;

    /** Tabs with an underline that slides to the chosen one. @return the y below them */
    protected int tabs(GuiGraphicsExtractor g, String key, int x, int y, int w, String[] labels, int[] counts, int on, Consumer<Integer> pick) {
        int tx = x, ux = x, uw = 0;
        for (int i = 0; i < labels.length; i++) {
            String l = Ui.head(labels[i]), n = counts == null ? "" : String.valueOf(counts[i]);
            int tw = Ui.width(l) + (n.isEmpty() ? 0 : Ui.width(n) + 12);
            if (tx + tw > x + w) break;
            boolean hov = hovered(tx - 4, y, tw + 8, 16);
            Ui.text(g, l, tx, y + 4, i == on ? TEXT : hov ? Theme.mix(MUTED, TEXT, 0.6f) : MUTED);
            if (!n.isEmpty()) {
                int nx = tx + Ui.width(l) + 4, nw = Ui.width(n) + 6;
                Ui.round(g, nx, y + 2, nw, 11, Math.min(Ui.R, 4), i == on ? Ui.alpha(Ui.ACCENT, 0.25f) : Ui.alpha(Ui.OFF, 0.8f));
                Ui.text(g, n, nx + 3, y + 4, i == on ? Theme.mix(Ui.ACCENT, TEXT, 0.4f) : MUTED);
            }
            if (i == on) {
                ux = tx;
                uw = tw;
            }
            int at = i;
            if (i != on) region(tx - 4, y, tw + 8, 16, () -> {
                MenuSound.play("tab", 1.1f);
                turned();
                pick.accept(at);
            });
            tx += tw + 16;
        }
        Ui.fill(g, x, y + 17, w, 1, Ui.alpha(Ui.LINE, 0.7f));
        float ax = anim(key + "ux", ux - x + 1, 14), aw = anim(key + "uw", uw, 14);
        Ui.fill(g, x + Math.round(ax) - 1, y + 16, Math.round(aw), 2, Ui.ACCENT);
        return y + 24;
    }

    /** What sits in the middle of a card. */
    protected interface Art {
        void draw(int cx, int cy, float lit);
    }

    /**
     * A card: picture in the middle, name bar along the bottom that lights up when it is on. The border
     * brightens as the pointer comes near, so the grid seems lit by it.
     */
    protected void card(GuiGraphicsExtractor g, String key, int x, int y, int w, int h, String label, String sub, boolean on, int dot,
                        Art art, Runnable action, Runnable right, String favourite, String tip) {
        boolean hov = hovered(x, y, w, h);
        float lit = glow("c" + key, hov), k = anim("con" + key, on ? 1 : 0, 10);
        int foot = 17, r = Ui.R;
        int dy = -Math.round(lit);
        y += dy;
        if (Ui.theme.shape == Theme.Shape.VANILLA) {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, hov ? VANILLA_HOVER : VANILLA, x, y, w, h, Ui.alpha);
            Ui.fill(g, x + 2, y + h - foot, w - 4, foot - 3, Theme.mix(0xA0000000, Ui.alpha(Ui.ACCENT2, 0.75f), k));
        } else {
            if (lit > 0 && !Ui.theme.light) Ui.shadow(g, x, y, w, h, 0.25f * lit);
            Ui.round(g, x, y, w, h, r, Theme.mix(Ui.CARD, Ui.HOVER, lit));
            if (Ui.theme.shape == Theme.Shape.CHUNKY) {
                Ui.fill(g, x, y + h - foot, w, foot, Theme.mix(Ui.OFF, Ui.ACCENT2, k));
                Ui.fill(g, x, y + h - 2, w, 2, Theme.mix(Ui.LINE, Ui.ACCENT, Math.max(k, lit)));
            } else {
                Ui.half(g, x, y + h - foot, w, foot, r, Ui.OFF, false);
                if (k > 0) {
                    float was = Ui.alpha;
                    Ui.alpha *= k;
                    Ui.gradientFoot(g, x, y + h - foot, w, foot, r, Ui.ACCENT, Ui.ACCENT2);
                    Ui.alpha = was;
                }
            }
            // Distance from the pointer to the card's edge decides how bright its border is.
            float near = 0;
            if (!covered && (clip == null || (mouseY >= clip[1] && mouseY < clip[3]))) {
                float px = Math.max(0, Math.max(x - mouseX, mouseX - x - w)), py = Math.max(0, Math.max(y - mouseY, mouseY - y - h));
                near = Math.max(0, 1 - (float) Math.hypot(px, py) / 46f);
            }
            if (Ui.glass) {
                Ui.sheen(g, x, y, w, h, r, 0.05f + 0.06f * lit);
                if (near > 0 || k > 0) Ui.ring(g, x, y, w, h, r, Ui.alpha(Ui.ACCENT, Math.max(k * 0.55f, near * near * 0.5f)));
                Ui.rim(g, x, y, w, h, r, 0.42f + 0.5f * lit);
            } else Ui.ring(g, x, y, w, h, r, Theme.mix(Ui.LINE, Ui.ACCENT, Math.max(lit, near * near * 0.7f)));
        }
        art.draw(x + w / 2, y + (h - foot) / 2 + (sub == null || sub.isEmpty() ? 0 : -4), lit);
        if (sub != null && !sub.isEmpty()) Ui.centered(g, Ui.fitted(sub, w - 8), x + w / 2, y + h - foot - 11, MUTED);
        boolean flat = Ui.theme.shape != Theme.Shape.VANILLA;
        Ui.centered(g, Ui.fitted(label, w - 8), x + w / 2, y + h - foot + 5, flat ? Theme.mix(TEXT, Ui.ON, k) : TEXT);
        if (dot != 0) Ui.dot(g, x + w - 10, y + 5, 5, dot);
        region(x, y - dy, w, h, action, right);
        if (favourite != null) {
            boolean fav = Prefs.get().favourites.contains(favourite);
            if (fav || lit > 0.05f) {
                Ui.icon(g, fav ? "star_on" : "star", x + 5, y + 4, 9, Ui.alpha(fav ? 0xFFFFD35A : MUTED, fav ? 1 : lit));
                region(x + 3, y + 2, 13, 13, () -> Prefs.get().favourite(favourite));
            }
        }
        tip(x, y, w, h, tip);
    }

    /** How many cards of about this width fit side by side. */
    protected static int columns(int width, int wanted) {
        return Math.max(2, (width + 6) / (wanted + 6));
    }

    protected void bar(GuiGraphicsExtractor g, int x, int y, int w, int h, double frac, String fill) {
        int c = switch (fill) {
            case "bar_absorb" -> 0xFFFFD35A;
            case "bar_xp" -> Ui.GOOD;
            case "bar_hp" -> frac > 0.6 ? Ui.GOOD : frac > 0.3 ? 0xFFF2C45A : Ui.BAD;
            default -> Ui.ACCENT;
        };
        Ui.round(g, x, y, w, h, h / 2, Ui.OFF);
        int fw = (int) Math.round(w * Math.max(0, Math.min(1, frac)));
        if (fw > 0) Ui.round(g, x, y, Math.max(fw, Math.min(w, h)), h, h / 2, c);
    }

    /** A small heading with a line running off to the right. */
    protected void section(GuiGraphicsExtractor g, String title, int x, int y, int width) {
        String t = Ui.head(title);
        Ui.text(g, t, x, y, Ui.ACCENT);
        int lx = x + Ui.width(t) + 6;
        Ui.fill(g, lx, y + 4, x + width - lx, 1, Ui.alpha(Ui.LINE, 0.8f));
    }

    /** A quiet box to group things in. */
    protected void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        Ui.pane(g, x, y, w, h, Ui.R, Ui.alpha(Ui.CARD, 0.6f), Ui.alpha(Ui.LINE, 0.8f));
    }

    // --- pictures -----------------------------------------------------------------------------------------------

    private static final Map<String, ItemStack> KIT_ICONS = new HashMap<>();

    /** A kit's picture, as the server names it; guessed from the name on servers that don't say. */
    protected static ItemStack kitIcon(String kit) {
        String id = ClientState.kitIcons.get(kit);
        return KIT_ICONS.computeIfAbsent(kit + "|" + id, k -> {
            if (id != null) {
                var item = BuiltInRegistries.ITEM.getOptional(Identifier.parse(id));
                if (item.isPresent()) return new ItemStack(item.get());
            }
            return new ItemStack(kit.equals("none") ? Items.BARRIER : Items.IRON_CHESTPLATE);
        });
    }

    /** An item at any size. */
    protected static void item(GuiGraphicsExtractor g, ItemStack s, int cx, int cy, float size) {
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().scale(size / 16f, size / 16f);
        g.item(s, -8, -8);
        g.pose().popMatrix();
    }

    /** A button with the kit's picture on it. */
    protected void kitButton(GuiGraphicsExtractor g, int x, int y, int w, int h, String kit, boolean active, Runnable action) {
        button(g, x, y, w, h, "", active, true, action);
        g.item(kitIcon(kit), x + 2, y + (h - 16) / 2);
        String text = Ui.fitted(kit, w - 23);
        Ui.text(g, text, x + 20, y + (h - 8) / 2 + 1, active && Ui.theme.shape != Theme.Shape.VANILLA ? Ui.ON : TEXT);
        if (Ui.cut(text, kit)) tip(x, y, w, h, kit);
    }

    protected void face(GuiGraphicsExtractor g, UUID id, int x, int y, int size) {
        PlayerInfo info = id == null || minecraft.getConnection() == null ? null : minecraft.getConnection().getPlayerInfo(id);
        if (info != null) PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, size);
        else Ui.icon(g, "bots", x + 1, y + 1, size - 2, MUTED);
    }

    /** A living model that looks at the pointer. The game draws these outside the menu's scale, so convert first. */
    protected void model(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int size, LivingEntity e) {
        Vector2f a = g.pose().transformPosition(x0, y0, new Vector2f()), b = g.pose().transformPosition(x1, y1, new Vector2f());
        float k = (b.x - a.x) / Math.max(1, x1 - x0);
        if (Ui.alpha < 0.5f) return;
        g.pose().pushMatrix();
        g.pose().identity();
        InventoryScreen.extractEntityInInventoryFollowsMouse(g, Math.round(a.x), Math.round(a.y), Math.round(b.x), Math.round(b.y),
                Math.round(size * k), 0.0625f, mouseX * scale, mouseY * scale, e);
        g.pose().popMatrix();
    }

    /** Old sprite names, drawn in the current theme. */
    public static void sprite(GuiGraphicsExtractor g, String name, int x, int y, int w, int h) {
        switch (name) {
            case "row_active" -> {
                Ui.round(g, x, y, w, h, Math.min(Ui.R, 6), Ui.alpha(Ui.ACCENT, 0.20f));
                Ui.fill(g, x, y + 4, 2, h - 8, Ui.ACCENT);
            }
            case "row_hover" -> Ui.ring(g, x, y, w, h, Math.min(Ui.R, 6), Ui.alpha(Ui.TEXT, 0.25f));
            case "nameplate" -> {
                Ui.pane(g, x, y, w, h, Math.min(Ui.R, 4), Ui.alpha(Ui.ACCENT, 0.22f), Ui.alpha(Ui.ACCENT, 0.55f));
            }
            case "pip_alive" -> Ui.dot(g, x + 1, y + 1, w - 2, Ui.GOOD);
            case "pip_busy" -> Ui.dot(g, x + 1, y + 1, w - 2, Ui.BAD);
            case "pip_dead" -> Ui.dot(g, x + 1, y + 1, w - 2, Ui.MUTED);
            case "dialogue", "hud_card", "panel" -> {
                Ui.shadow(g, x, y, w, h, 0.4f);
                Ui.pane(g, x, y, w, h, Ui.R, Ui.WIN, Ui.LINE);
            }
            default -> {
                Ui.pane(g, x, y, w, h, Ui.R, Ui.CARD, Ui.LINE);
            }
        }
    }

    // --- text -----------------------------------------------------------------------------------------------------

    protected void label(GuiGraphicsExtractor g, String s, int x, int y, int color) {
        Ui.text(g, s, x, y, color);
    }

    protected void centered(GuiGraphicsExtractor g, String s, int cx, int y, int color) {
        Ui.centered(g, s, cx, y, color);
    }

    protected String fit(String s, int width) {
        return Ui.fitted(s, width);
    }

    protected int wrapped(GuiGraphicsExtractor g, String text, int x, int y, int width, int color) {
        for (FormattedCharSequence line : Ui.split(text, width)) {
            g.text(font, line, x, y, Ui.a(color), Ui.theme.shadow);
            y += 10;
        }
        return y;
    }

    // --- text boxes -----------------------------------------------------------------------------------------------

    private Field focus;
    private final Set<Field> fieldsShown = new HashSet<>();

    protected Field box(Field old, int max, String hint) {
        return old != null ? old : new Field(max, hint);
    }

    /** A click that landed in a text box: every other click leaves the box. */
    private boolean kept;

    protected void focus(Field f) {
        kept = f != null;
        if (focus != null && focus != f) focus.setFocused(false);
        focus = f;
        if (f != null && !f.isFocused()) f.setFocused(true);
    }

    protected boolean typing() {
        return focus != null;
    }

    protected void place(GuiGraphicsExtractor g, Field f, int x, int y, int width) {
        fieldsShown.add(f);
        float k = anim("f" + x + "," + y, f.isFocused() ? 1 : 0, 14);
        int r = Math.min(Ui.R, Ui.glass ? 8 : 5);
        Ui.round(g, x, y, width, 16, r, Ui.FIELD);
        if (Ui.glass) Ui.rim(g, x, y, width, 16, r, 0.3f);
        Ui.ring(g, x, y, width, 16, r, Theme.mix(hovered(x, y, width, 16) ? Theme.mix(Ui.LINE, Ui.ACCENT, 0.4f) : Ui.LINE, Ui.ACCENT, k));
        f.draw(g, x + 5, y, width - 10, 16);
        region(x, y, width, 16, () -> {
            boolean fresh = !f.isFocused();
            focus(f);
            if (!fresh || f.getValue().isEmpty()) f.clickAt(mouseX - x - 5);
        }, () -> {
            focus(f);
            f.setValue("");
            if (f.changed != null) f.changed.accept("");
        });
    }

    // --- input ----------------------------------------------------------------------------------------------------

    protected void click() {
        MenuSound.play("click", 1f);
    }

    /** Runs a /pbx command and asks the server for a fresh snapshot. */
    protected void cmd(String command) {
        PbxClient.command(command);
    }

    protected boolean shift() {
        return minecraft.hasShiftDown();
    }

    private DoubleConsumer dragging;

    /** Pages that need raw clicks (the kit editor's cursor) see them first. */
    protected boolean pressed(int x, int y, int button) {
        return false;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (closingAt > 0) return true;
        double x = e.x() / scale, y = e.y() / scale;
        if (e.button() == 3) {
            back();
            return true;
        }
        kept = false;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (x < h.x || y < h.y || x >= h.x + h.w || y >= h.y + h.h) continue;
            if (h.drag != null) {
                dragging = h.drag;
                drag(x, y);
                return true;
            }
            Runnable r = e.button() == 1 && h.right != null ? h.right : h.action;
            if (r == null) continue;
            click();
            r.run();
            if (!kept && focus != null && focus != paletteField) focus(null);
            return true;
        }
        if (focus != null && focus != paletteField) focus(null);
        return pressed((int) x, (int) y, e.button());
    }

    private void drag(double x, double y) {
        v2x = x;
        dragging.accept(y);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (dragging == null) return false;
        drag(e.x() / scale, e.y() / scale);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean was = dragging != null;
        dragging = null;
        if (was) released();
        return was;
    }

    /** A slider or scroll bar was let go. */
    protected void released() {
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (paletteOpen) {
            paletteAt = Math.max(0, Math.min(found.size() - 1, paletteAt - (int) Math.signum(sy)));
            return true;
        }
        double x = mx / scale, y = my / scale;
        for (int i = areas.size() - 1; i >= 0; i--) {
            Area a = areas.get(i);
            if (x < a.x || y < a.y || x >= a.x + a.w || y >= a.y + a.h) continue;
            Scroll s = SCROLLS.get(a.key);
            if (s.max == 0) continue;
            s.to = Math.max(0, Math.min(s.max, s.to - (float) sy * (shift() ? 120 : 34)));
            return true;
        }
        return false;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        return focus != null && focus.type(e);
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (paletteOpen) {
            if (e.isEscape()) closePalette();
            else if (e.isDown()) paletteAt = Math.min(found.size() - 1, paletteAt + 1);
            else if (e.isUp()) paletteAt = Math.max(0, paletteAt - 1);
            else if (e.isConfirmation() && e.key() != 32) {
                if (paletteAt >= 0 && paletteAt < found.size()) pick(found.get(paletteAt));
            } else paletteField.key(e);
            return true;
        }
        if (e.hasControlDown() && e.key() == 75) {
            openPalette();
            return true;
        }
        if (focus != null) {
            if (e.isEscape()) {
                focus(null);
                return true;
            }
            if (focus.key(e)) return true;
        } else if (PbxClient.MENU.matches(e)) {
            onClose();
            return true;
        } else if (e.key() == 259) {
            back();
            return true;
        }
        if (e.isEscape()) {
            onClose();
            return true;
        }
        return false;
    }

    // --- small helpers --------------------------------------------------------------------------------------------------

    private String armedFor = "";
    private long armedAt;

    /** Two-click confirmation: true while the first click still counts. */
    protected boolean armed(String key) {
        return armedFor.equals(key) && System.currentTimeMillis() - armedAt < 3000;
    }

    protected void arm(String key) {
        armedFor = key;
        armedAt = System.currentTimeMillis();
    }
}
