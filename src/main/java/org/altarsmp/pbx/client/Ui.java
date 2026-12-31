package org.altarsmp.pbx.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import org.altarsmp.pbx.PbxMod;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Drawing with the current theme: colours, rounded shapes and text. Everything the menu paints goes through here. */
public final class Ui {
    private Ui() {
    }

    static Theme theme = Theme.ALL.get(0);
    static int TEXT, MUTED, ACCENT, ACCENT2, ON, GOOD, BAD, LINE, CARD, HOVER, FIELD, OFF, WIN;
    /** See-through panes with lit edges; lettering in small capitals. */
    static boolean glass, smallCaps;
    /** Real pixels in one menu pixel: headlines stay sharp when their size is a whole number of them. */
    static int pixel = 3;
    static int R = 6;
    static boolean slim, vanillaFont;
    static int motion = 1;
    /** Fades whole pages in and out: every colour is multiplied by it. */
    static float alpha = 1;

    private static Style small = Style.EMPTY, big = Style.EMPTY;
    private static boolean hasBig;

    static void use(Theme t, Prefs p) {
        theme = t;
        TEXT = t.text;
        MUTED = t.muted;
        ACCENT = p.accent == 0 ? t.accent : p.accent;
        ACCENT2 = p.accent == 0 ? t.accent2 : Theme.mix(p.accent, 0xFF000000, 0.28f);
        ON = p.accent == 0 ? t.onAccent : Theme.readable(p.accent);
        GOOD = t.good;
        BAD = t.bad;
        LINE = t.line;
        CARD = t.card;
        HOVER = t.cardHover;
        FIELD = t.field;
        OFF = t.off;
        WIN = t.win;
        glass = t.shape == Theme.Shape.GLASS;
        // Without the blur behind it, clear glass would be hard to read through.
        if (glass) WIN = Math.round(255 * Math.min(0.96f, (p.blur ? 0 : 0.26f) + p.glass / 100f)) << 24 | t.win & 0xFFFFFF;
        R = p.radius >= 0 ? p.radius : t.radius;
        slim = p.sidebar.equals("icons") || (p.sidebar.equals("auto") && t.slim);
        motion = p.motion;
        String f = p.font.isEmpty() ? t.font : p.font;
        smallCaps = f.equals("smallcaps");
        vanillaFont = smallCaps || f.equals("vanilla");
        hasBig = !vanillaFont;
        small = vanillaFont ? Style.EMPTY : font(f);
        big = vanillaFont ? Style.EMPTY : font(f + "_big");
        LINES.clear();
        BIG.clear();
        PLAIN.clear();
        FITTED.clear();
        PbxScreen.recolour();
    }

    private static Style font(String name) {
        return Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath(PbxMod.ID, name)));
    }

    // --- colours ---------------------------------------------------------------------------

    static int a(int argb) {
        return alpha >= 0.999f ? argb : (Math.round((argb >>> 24) * alpha) << 24) | (argb & 0xFFFFFF);
    }

    static int alpha(int argb, float f) {
        return (Math.round((argb >>> 24) * Math.max(0, Math.min(1, f))) << 24) | (argb & 0xFFFFFF);
    }

    static int solid(int argb) {
        return argb | 0xFF000000;
    }

    // --- shapes -----------------------------------------------------------------------------

    private static final Map<String, Identifier> IDS = new HashMap<>();

    static Identifier sprite(String name) {
        return IDS.computeIfAbsent(name, n -> Identifier.fromNamespaceAndPath(PbxMod.ID, "ui/" + n));
    }

    private static final String[][] SHAPES = new String[128][];
    private static final int[] RADII = {2, 3, 4, 6, 8, 10, 12, 16};

    /** Sprite with the wanted corner radius, or null when the corner is square (or the box too small for one). */
    private static Identifier shape(char kind, int r, int w, int h) {
        r = Math.min(r, Math.min(w, h) / 2);
        int pick = 0;
        for (int v : RADII) if (v <= r) pick = v;
        if (pick == 0) return null;
        String[] row = SHAPES[kind];
        if (row == null) SHAPES[kind] = row = new String[17];
        if (row[pick] == null) row[pick] = kind + "" + pick;
        return sprite(row[pick]);
    }

    private static void blit(GuiGraphicsExtractor g, Identifier id, int x, int y, int w, int h, int argb) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, id, x, y, w, h, argb);
    }

    static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int argb) {
        int c = a(argb);
        if (w <= 0 || h <= 0 || c >>> 24 == 0) return;
        Identifier s = shape('f', r, w, h);
        if (s == null) g.fill(x, y, x + w, y + h, c);
        else blit(g, s, x, y, w, h, c);
    }

    static void ring(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int argb) {
        int c = a(argb);
        if (w <= 0 || h <= 0 || c >>> 24 == 0) return;
        Identifier s = shape('o', r, w, h);
        if (s == null) g.outline(x, y, w, h, c);
        else blit(g, s, x, y, w, h, c);
    }

    /** The lit edge of a pane of glass: bright where the light comes in, a little where it leaves. */
    static void rim(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, float strength) {
        int c = a(alpha(0xFFFFFFFF, strength));
        if (w <= 0 || h <= 0 || c >>> 24 == 0) return;
        Identifier s = shape('r', r, w, h);
        if (s == null) g.outline(x, y, w, h, a(alpha(0xFFFFFFFF, strength * 0.35f)));
        else blit(g, s, x, y, w, h, c);
    }

    /** Light caught in the upper part of a pane. */
    static void sheen(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, float strength) {
        int c = a(alpha(0xFFFFFFFF, strength));
        if (c >>> 24 == 0) return;
        Identifier s = shape('g', r, w, h);
        if (s == null) g.fillGradient(x, y, x + w, y + h, c, 0x00FFFFFF);
        else blit(g, s, x, y, w, h, c);
    }

    /** A box in the theme's manner: a filled shape with a line round it, or a pane of glass. */
    static void pane(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int fill, int line) {
        round(g, x, y, w, h, r, fill);
        if (!glass) {
            ring(g, x, y, w, h, r, line);
            return;
        }
        sheen(g, x, y, w, h, r, 0.05f);
        if ((line & 0xFFFFFF) != (LINE & 0xFFFFFF)) ring(g, x, y, w, h, r, alpha(line, 0.8f));
        rim(g, x, y, w, h, r, 0.5f);
    }

    /** Backs of things that lie on top of the page: these have to hide it, glass or not. */
    static int pop(int colour) {
        return glass ? 0xF2111620 : solid(colour);
    }

    /** Only the bottom (or top) corners are round. */
    static void half(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int argb, boolean top) {
        int c = a(argb);
        if (w <= 0 || h <= 0 || c >>> 24 == 0) return;
        Identifier s = shape(top ? 't' : 'b', Math.min(r, h), w, h * 2);
        if (s == null || h < 3) g.fill(x, y, x + w, y + h, c);
        else blit(g, s, x, y, w, h, c);
    }

    /** Top colour melting into the bottom one. */
    static void gradient(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int top, int bottom) {
        round(g, x, y, w, h, r, bottom);
        Identifier s = shape('g', r, w, h);
        if (s == null) g.fillGradient(x, y, x + w, y + h, a(top), a(alpha(top, 0)));
        else blit(g, s, x, y, w, h, a(top));
    }

    static void gradientFoot(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int top, int bottom) {
        half(g, x, y, w, h, r, bottom, false);
        Identifier s = shape('h', Math.min(r, h), w, h * 2);
        if (s == null || h < 3) g.fillGradient(x, y, x + w, y + h, a(top), a(alpha(top, 0)));
        else blit(g, s, x, y, w, h, a(top));
    }

    static void shadow(GuiGraphicsExtractor g, int x, int y, int w, int h, float strength) {
        blit(g, sprite("shadow"), x - 14, y - 11, w + 28, h + 28, a(alpha(0xFF000000, strength)));
    }

    static void glow(GuiGraphicsExtractor g, int cx, int cy, int size, int argb) {
        blit(g, sprite("glow"), cx - size / 2, cy - size / 2, size, size, a(argb));
    }

    static void dot(GuiGraphicsExtractor g, int x, int y, int size, int argb) {
        blit(g, sprite("dot"), x, y, size, size, a(argb));
    }

    static void icon(GuiGraphicsExtractor g, String name, int x, int y, int size, int argb) {
        blit(g, sprite("i_" + name), x, y, size, size, a(argb));
    }

    static void fill(GuiGraphicsExtractor g, int x, int y, int w, int h, int argb) {
        if (w > 0 && h > 0) g.fill(x, y, x + w, y + h, a(argb));
    }

    // --- text ----------------------------------------------------------------------------------

    private record Line(FormattedCharSequence seq, int width) {
    }

    private static final class Cache extends LinkedHashMap<String, Line> {
        Cache() {
            super(256, 0.75f, true);
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Line> e) {
            return size() > 1500;
        }
    }

    // Measuring and shaping text is the dear part of a menu: every line drawn is remembered.
    private static final Cache LINES = new Cache(), BIG = new Cache(), PLAIN = new Cache();

    private static Font f() {
        return Minecraft.getInstance().font;
    }

    private static Line line(String s, boolean large) {
        Cache c = large ? BIG : LINES;
        Line l = c.get(s);
        if (l == null) {
            FormattedCharSequence seq = smallCaps ? styled(s, true).getVisualOrderText()
                    : Component.literal(s).withStyle(large ? big : small).getVisualOrderText();
            c.put(s, l = new Line(seq, f().width(seq)));
        }
        return l;
    }

    /** Quiet lines (hints, details) are not bold, so the bold ones mean something. */
    private static Line line(String s, int argb) {
        if (!smallCaps || (argb & 0xFFFFFF) != (MUTED & 0xFFFFFF)) return line(s, false);
        Line l = PLAIN.get(s);
        if (l == null) {
            FormattedCharSequence seq = styled(s, false).getVisualOrderText();
            PLAIN.put(s, l = new Line(seq, f().width(seq)));
        }
        return l;
    }

    // Two marks a line can start with in the small-caps font: "not bold, there is no room" and "as written".
    private static final char THIN = '\u0001', RAW = '\u0002';
    private static final String CAPS = "\u1d00\u0299\u1d04\u1d05\u1d07\ua730\u0262\u029c\u026a\u1d0a\u1d0b\u029f\u1d0d\u0274\u1d0f\u1d18\u01eb\u0280\ua731\u1d1b\u1d1c\u1d20\u1d21x\u028f\u1d22";

    static String caps(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c >= 'a' && c <= 'z' ? CAPS.charAt(c - 'a') : c >= 'A' && c <= 'Z' ? CAPS.charAt(c - 'A') : c);
        }
        return b.toString();
    }

    /** Names and typed text: never turned into small capitals, or "Ace" and "ACE" would look the same. */
    static String raw(String s) {
        return !smallCaps || s == null || s.isEmpty() ? s : RAW + s;
    }

    private static Component styled(String s, boolean bold) {
        char m = s.isEmpty() ? 0 : s.charAt(0);
        String t = m == RAW ? s.substring(1) : caps(m == THIN ? s.substring(1) : s);
        return Component.literal(t).withStyle(bold && m != THIN ? Style.EMPTY.withBold(true) : Style.EMPTY);
    }

    static Component styled(String s) {
        return smallCaps ? styled(s, false) : Component.literal(s).withStyle(small);
    }

    /** Small capitals hang low in their line: a pixel up puts them in the middle again. */
    private static int lift(String s) {
        return smallCaps && s.charAt(0) != RAW ? 1 : 0;
    }

    /** True when {@link #fitted} had to cut something off. */
    static boolean cut(String shown, String whole) {
        return shown.endsWith("..") && !whole.endsWith("..");
    }

    static int width(String s) {
        return s == null || s.isEmpty() ? 0 : line(s, false).width;
    }

    static void text(GuiGraphicsExtractor g, String s, int x, int y, int argb) {
        if (s == null || s.isEmpty()) return;
        int c = a(argb);
        if (c >>> 24 < 5) return;
        g.text(f(), line(s, argb).seq, x, y - lift(s), c, theme.shadow);
    }

    static void centered(GuiGraphicsExtractor g, String s, int cx, int y, int argb) {
        if (s == null || s.isEmpty()) return;
        text(g, s, cx - line(s, argb).width / 2, y, argb);
    }

    static int bigWidth(String s) {
        return hasBig ? line(s, true).width : Math.round(width(s) * headline());
    }

    private static float headline() {
        return (float) Math.ceil(1.5 * pixel) / pixel;
    }

    /** Headline text, about one and a half times the size of the rest. */
    static void big(GuiGraphicsExtractor g, String s, int x, int y, int argb) {
        if (s == null || s.isEmpty()) return;
        int c = a(argb);
        if (c >>> 24 < 5) return;
        if (hasBig) {
            g.text(f(), line(s, true).seq, x, y + 3, c, theme.shadow);     // sits on the same line as the small text
            return;
        }
        g.pose().pushMatrix();
        g.pose().translate(x, y - lift(s));
        g.pose().scale(headline(), headline());
        g.text(f(), line(s, false).seq, 0, 0, c, theme.shadow);
        g.pose().popMatrix();
    }

    static String fit(String s, int width) {
        if (s == null) return "";
        if (width(s) <= width) return s;
        if (smallCaps && s.charAt(0) != RAW && s.charAt(0) != THIN) {
            s = THIN + s;                            // lose the bold before losing letters
            if (width(s) <= width) return s;
        }
        // Cut lengths depend on the space left: measured without filling the cache with fragments.
        String dots = "..";
        int lo = 0, hi = s.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (f().width(smallCaps ? styled(s.substring(0, mid) + dots, true) : styled(s.substring(0, mid) + dots)) <= width) lo = mid;
            else hi = mid - 1;
        }
        return s.substring(0, lo) + dots;
    }

    private static final Map<String, String> FITTED = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> e) {
            return size() > 800;
        }
    };
    private static Style fittedFor;

    static String fitted(String s, int width) {
        if (s == null) return "";
        if (width(s) <= width) return s;
        if (fittedFor != small) {
            FITTED.clear();
            fittedFor = small;
        }
        return FITTED.computeIfAbsent(width + "|" + s, k -> fit(s, width));
    }

    static List<FormattedCharSequence> split(String s, int width) {
        return f().split(styled(s), width);
    }

    /** Headings shout in themes that like it. */
    static String head(String s) {
        return theme.caps ? s.toUpperCase(Locale.ROOT) : s;
    }

    static float ease(float t) {
        t = Math.max(0, Math.min(1, t));
        float u = 1 - t;
        return 1 - u * u * u;
    }
}
