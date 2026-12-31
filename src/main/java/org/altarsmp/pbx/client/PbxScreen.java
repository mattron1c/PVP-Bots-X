package org.altarsmp.pbx.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.altarsmp.pbx.PbxMod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Base for the PVPBOTSX screens: a tiny immediate-mode toolkit over the
 * mod's own nine-slice sprites (assets/pbx/textures/gui/sprites). Buttons are
 * declared while rendering; clicks are matched against last frame's layout.
 */
public abstract class PbxScreen extends Screen {

    public static final int TEXT = 0xFFE9EBF2, MUTED = 0xFF949BAD, GOLD = 0xFFF2C45A, RED = 0xFFFF6A75, GREEN = 0xFF7BD86A, BLUE = 0xFF7CC4FF, DARK = 0xFF2B1B05;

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

    private static final Map<String, Identifier> SPRITES = new HashMap<>();

    public static void sprite(GuiGraphicsExtractor g, String name, int x, int y, int w, int h) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, SPRITES.computeIfAbsent(name, PbxScreen::spr), x, y, w, h);
    }

    public static void sprite(GuiGraphicsExtractor g, String name, int x, int y, int w, int h, float alpha) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, SPRITES.computeIfAbsent(name, PbxScreen::spr), x, y, w, h, alpha);
    }

    // --- the shared frame ---------------------------------------------------------------

    /** Every page of the menu. Both screens show the same side bar, so it reads as one menu. */
    public enum Page {
        BOTS("Bots", Items.PLAYER_HEAD, "Pick a bot and change anything about it"),
        SPAWN("Spawn", Items.TOTEM_OF_UNDYING, "Create one bot or a whole army"),
        SQUAD("Orders", Items.GOLDEN_SWORD, "Command many bots at once"),
        TEAMS("Teams", Items.BELL, "Team strategy, gear and orders"),
        MISSIONS("Missions", Items.COMPASS, "Send teams to areas"),
        SUB_TEAMS("Sub-teams", Items.IRON_HELMET, "Groups and their leaders"),
        RELATIONS("Relations", Items.WRITABLE_BOOK, "Allies and enemies"),
        SETTINGS("Settings", Items.COMPARATOR, "Server rules and this client");

        public final String label, hint;
        final Item item;
        private ItemStack icon;

        Page(String label, Item item, String hint) {
            this.label = label;
            this.item = item;
            this.hint = hint;
        }

        ItemStack icon() {
            if (icon == null) icon = new ItemStack(item);
            return icon;
        }
    }

    protected int x0, y0, w, h, cx, cy, cw, ch;
    private int side;
    private static long lastDrawn;
    private long opened;

    /** Sizes the window to the screen: a full side bar when there is room, icons only when there isn't. */
    protected void layout() {
        w = Math.min(590, width - 12);
        h = Math.min(330, height - 12);
        x0 = (width - w) / 2;
        y0 = (height - h) / 2;
        side = w >= 540 ? 88 : 26;
        cx = x0 + side + 12;
        cy = y0 + 32;
        cw = w - side - 20;
        ch = h - 40;
    }

    /** Opens another page of the menu. */
    protected void go(Page page) {
        switch (page) {
            case TEAMS, MISSIONS, SUB_TEAMS, RELATIONS -> minecraft.gui.setScreen(TeamScreen.at(page));
            default -> minecraft.gui.setScreen(ControlCenterScreen.at(page));
        }
    }

    /** Window, title bar and side bar. Content goes inside cx, cy, cw, ch. */
    protected void frame(GuiGraphicsExtractor g, Page page, String info) {
        g.fill(x0 + 3, y0 + h, x0 + w - 3, y0 + h + 2, 0x50000000);
        sprite(g, "panel", x0, y0, w, h);
        sprite(g, "crest", x0 + 8, y0 + 5, 22, 22);
        label(g, "PVPBOTSX", x0 + 34, y0 + 7, GOLD);
        int tx = x0 + 34 + font.width("PVPBOTSX ");
        g.text(font, "›", tx, y0 + 7, MUTED, false);
        label(g, page.label, tx + 9, y0 + 7, 0xFFFFFFFF);
        g.text(font, fit(ClientState.received ? info : "Waiting for the server... (needs PVPBOTSX there, and op)", w - 70),
                x0 + 34, y0 + 18, MUTED, false);
        button(g, x0 + w - 24, y0 + 8, 16, 16, "✕", false, true, this::onClose);

        sprite(g, "side", x0 + 6, cy, side, ch);
        int rowH = Math.min(24, (ch - 8) / Page.values().length), y = cy + 4;
        for (Page p : Page.values()) {
            boolean on = p == page;
            boolean hov = hovered(x0 + 8, y, side - 4, rowH - 2);
            if (on) sprite(g, "row_active", x0 + 8, y, side - 4, rowH - 2);
            else if (hov) sprite(g, "row_hover", x0 + 8, y, side - 4, rowH - 2);
            g.item(p.icon(), x0 + 11, y + (rowH - 18) / 2);
            if (side > 40) label(g, p.label, x0 + 31, y + (rowH - 10) / 2, on ? GOLD : hov ? 0xFFFFFFFF : TEXT);
            else tip(x0 + 8, y, side - 4, rowH - 2, p.label + " - " + p.hint);
            if (!on) region(x0 + 8, y, side - 4, rowH - 2, () -> go(p));
            y += rowH;
        }
        sprite(g, "panel_inner", cx, cy, cw, ch);
    }

    /** A thin scroll bar; draws nothing when everything fits. */
    protected void scrollbar(GuiGraphicsExtractor g, int x, int y, int height, int total, int visible, int at) {
        if (total <= visible || visible <= 0) return;
        int thumb = Math.max(14, height * visible / total);
        int ty = y + (height - thumb) * at / Math.max(1, total - visible);
        g.fill(x, y, x + 2, y + height, 0x30FFFFFF);
        g.fill(x, ty, x + 2, ty + thumb, 0xFFD9A441);
    }

    /** A small gold heading with a line running off to the right. */
    protected void section(GuiGraphicsExtractor g, String title, int x, int y, int width) {
        label(g, title, x, y, GOLD);
        int lx = x + font.width(title) + 6;
        if (lx < x + width) g.fill(lx, y + 4, x + width, y + 5, 0x28FFFFFF);
    }

    private static final Map<String, ItemStack> KIT_ICONS = new HashMap<>();

    /** A picture for a kit, guessed from its name (custom kits get a chestplate). */
    protected static ItemStack kitIcon(String kit) {
        return KIT_ICONS.computeIfAbsent(kit, k -> {
            String n = k.toLowerCase(java.util.Locale.ROOT);
            Item i = n.contains("elytra") ? Items.ELYTRA : n.contains("mace") && !n.contains("spear") ? Items.MACE
                    : n.contains("spear") ? Items.IRON_SPEAR : n.contains("crystal") ? Items.END_CRYSTAL
                    : n.contains("anchor") ? Items.RESPAWN_ANCHOR : n.contains("pot") ? Items.POTION
                    : n.contains("crossbow") ? Items.CROSSBOW : n.contains("bow") || n.contains("arch") ? Items.BOW
                    : n.contains("trident") ? Items.TRIDENT : n.contains("axe") ? Items.DIAMOND_AXE
                    : n.contains("uhc") || n.contains("gap") ? Items.GOLDEN_APPLE : n.contains("web") ? Items.COBWEB
                    : n.contains("shield") ? Items.SHIELD : n.contains("sword") ? Items.DIAMOND_SWORD
                    : n.equals("none") || n.contains("naked") ? Items.BARRIER : n.contains("smp") || n.contains("neth") ? Items.NETHERITE_CHESTPLATE
                    : Items.IRON_CHESTPLATE;
            return new ItemStack(i);
        });
    }

    /** A button with the kit's picture on it. */
    protected void kitButton(GuiGraphicsExtractor g, int x, int y, int w, int h, String kit, boolean active, Runnable action) {
        button(g, x, y, w, h, "", active, true, action);
        g.item(kitIcon(kit), x + 2, y + (h - 16) / 2);
        g.text(font, fit(kit, w - 23), x + 20, y + (h - 8) / 2 + 1, active ? DARK : hovered(x, y, w, h) ? GOLD : TEXT, !active);
        if (font.width(kit) > w - 23) tip(x, y, w, h, kit);
    }

    // --- text boxes -----------------------------------------------------------------------

    private final Set<EditBox> shown = new HashSet<>();

    protected EditBox box(EditBox old, int max, String hint) {
        EditBox b = addRenderableWidget(new EditBox(font, 0, 0, 100, 10, Component.literal(hint)));
        b.setMaxLength(max);
        b.setBordered(false);
        b.setHint(Component.literal(hint).withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
        if (old != null) b.setValue(old.getValue());
        return b;
    }

    /** Shows a text box this frame. Boxes that aren't placed during a frame are hidden after it (never before: that drops focus). */
    protected void place(GuiGraphicsExtractor g, EditBox box, int x, int y, int width) {
        shown.add(box);
        sprite(g, box.isFocused() ? "field_focus" : "field", x, y, width, 16);
        box.setVisible(true);
        box.active = true;
        box.setPosition(x + 5, y + 4);
        box.setWidth(width - 10);
        region(x, y, width, 16, () -> setFocused(box));
    }

    private void hideUnplaced() {
        for (var child : children()) {
            if (!(child instanceof EditBox b) || shown.contains(b) || !b.visible) continue;
            b.setVisible(false);
            b.active = false;
            if (b.isFocused()) b.setFocused(false);
            if (getFocused() == b) setFocused(null);
        }
    }

    /** A light dim instead of vanilla's blur: you can still see the fight, and it costs nothing to draw. */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float pt) {
        g.fillGradient(0, 0, width, height, 0x70080A10, 0xB0080A10);
    }

    @Override
    public final void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float pt) {
        mouseX = mx;
        mouseY = my;
        building = new ArrayList<>();
        tooltip = null;
        long nano = System.nanoTime();
        frameSeconds = glowAt == 0 ? 0 : (nano - glowAt) / 1.0e9f;
        glowAt = nano;
        shown.clear();
        // Slide in when the menu opens; switching between its pages doesn't replay it.
        long now = System.currentTimeMillis();
        if (opened == 0) opened = now - lastDrawn < 250 ? 1 : now;
        lastDrawn = now;
        float in = Math.min(1f, (now - opened) / 160f);
        boolean sliding = in < 1f;
        if (sliding) {
            g.pose().pushMatrix();
            g.pose().translate(0, (1 - in) * (1 - in) * 14);
        }
        draw(g, mx, my, pt);
        hideUnplaced();
        super.extractRenderState(g, mx, my, pt);
        if (sliding) g.pose().popMatrix();
        hits = building;
        if (tooltip != null) {
            List<FormattedCharSequence> lines = font.split(tooltip, 200);
            g.setTooltipForNextFrame(font, lines, mx, my);
        }
    }

    protected abstract void draw(GuiGraphicsExtractor g, int mx, int my, float pt);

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

    /** How lit each hovered button is, 0-1, so the highlight fades in and out instead of snapping. */
    private final Map<Long, Float> glow = new HashMap<>();
    private long glowAt;

    private float glow(int x, int y, boolean hov) {
        long key = ((long) x << 32) | (y & 0xFFFFFFFFL);
        Float v = glow.get(key);
        if (v == null && !hov) return 0;
        float step = Math.min(0.1f, frameSeconds) * 9f;
        float n = Math.max(0, Math.min(1, (v == null ? 0 : v) + (hov ? step : -step)));
        if (n <= 0) glow.remove(key);
        else glow.put(key, n);
        return n;
    }

    private float frameSeconds;

    /** A themed button. {@code active} draws the gold "selected" state. */
    protected void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, boolean active, boolean enabled, Runnable action) {
        boolean hov = enabled && hovered(x, y, w, h);
        sprite(g, !enabled ? "button_disabled" : active ? "button_active" : "button", x, y, w, h);
        float lit = enabled && !active ? glow(x, y, hov) : 0;
        if (lit > 0) sprite(g, "button_hover", x, y, w, h, lit);
        String text = fit(label, w - 6);
        int color = !enabled ? 0xFF5F6675 : active ? DARK : hov ? GOLD : TEXT;
        g.text(font, text, x + (w - font.width(text)) / 2, y + (h - 8) / 2 + 1, color, !active);
        if (enabled) region(x, y, w, h, action);
        if (!text.equals(label)) tip(x, y, w, h, label); // cut short: hovering shows the rest
    }

    /** For things that can't be undone: red lettering, and solid red once it wants the second click. */
    protected void danger(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, boolean armed, Runnable action) {
        boolean hov = hovered(x, y, w, h);
        sprite(g, "button", x, y, w, h);
        float lit = armed ? 1 : glow(x, y, hov) * 0.5f;
        if (lit > 0) sprite(g, "button_danger", x, y, w, h, lit);
        String text = fit(label, w - 6);
        g.text(font, text, x + (w - font.width(text)) / 2, y + (h - 8) / 2 + 1, armed || hov ? 0xFFFFFFFF : RED, true);
        region(x, y, w, h, action);
    }

    protected void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, Runnable action) {
        button(g, x, y, w, h, label, false, true, action);
    }

    /** Left click cycles forwards, right click backwards. */
    protected void cycler(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, Runnable next, Runnable prev) {
        button(g, x, y, w, h, "", false, true, next);
        boolean hov = hovered(x, y, w, h);
        String text = fit(label, w - 24);
        int ty = y + (h - 8) / 2 + 1;
        g.text(font, "‹", x + 5, ty, hov ? GOLD : MUTED, false);
        g.text(font, "›", x + w - 9, ty, hov ? GOLD : MUTED, false);
        g.text(font, text, x + (w - font.width(text)) / 2, ty, hov ? GOLD : TEXT, true);
        building.set(building.size() - 1, new Hit(x, y, w, h, next, prev));
    }

    protected void toggle(GuiGraphicsExtractor g, int x, int y, int w, String label, boolean on, Runnable action) {
        boolean hov = hovered(x, y, w, 12);
        if (hov) sprite(g, "row_hover", x - 2, y - 1, w + 2, 14);
        sprite(g, on ? "toggle_on" : "toggle_off", x, y + 1, 20, 10);
        g.text(font, fit(label, w - 24), x + 24, y + 2, hov ? GOLD : on ? TEXT : MUTED, true);
        region(x, y, w, 12, action);
    }

    protected void bar(GuiGraphicsExtractor g, int x, int y, int w, int h, double frac, String fill) {
        sprite(g, "bar_bg", x, y, w, h);
        int fw = (int) Math.round((w - 2) * Math.max(0, Math.min(1, frac)));
        if (fw > 0) sprite(g, fill, x + 1, y + 1, fw, h - 2);
    }

    protected void label(GuiGraphicsExtractor g, String s, int x, int y, int color) {
        g.text(font, s, x, y, color, true);
    }

    protected void centered(GuiGraphicsExtractor g, String s, int cx, int y, int color) {
        g.text(font, s, cx - font.width(s) / 2, y, color, true);
    }

    protected String fit(String s, int width) {
        if (s == null) return "";
        if (font.width(s) <= width) return s;
        String dots = "..";
        while (!s.isEmpty() && font.width(s + dots) > width) s = s.substring(0, s.length() - 1);
        return s + dots;
    }

    protected int wrapped(GuiGraphicsExtractor g, String text, int x, int y, int width, int color) {
        for (FormattedCharSequence line : font.split(Component.literal(text), width)) {
            g.text(font, line, x, y, color, true);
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
