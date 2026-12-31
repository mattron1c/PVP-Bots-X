package org.altarsmp.pbx.client;

import java.util.List;

/**
 * A look for the whole menu: colours, corner radius, font, button shape, side bar and backdrop.
 * Every widget reads these, so a theme is data - switching one is instant and restyles every page.
 */
public final class Theme {

    public enum Backdrop { NONE, GRID, SUNRISE, STARS, PETALS, RAIN, EMBERS, SNOW, LIQUID }

    public enum Shape { FLAT, CHUNKY, VANILLA, GLASS }

    public String id, label, hint, font = "inter", track = "night";
    public int win = 0xEB0F1115, side = 0xF013151A, card = 0xFF1A1D23, cardHover = 0xFF22262E, line = 0xFF2B2F38, field = 0xFF101216;
    public int accent = 0xFF5187F1, accent2 = 0xFF1C66E0, text = 0xFFE9EBF0, muted = 0xFF8D93A0, onAccent = 0xFFFFFFFF;
    public int off = 0xFF262A32, good = 0xFF5FD07A, bad = 0xFFFF6470, sideText = 0xFFB9BECA, sideActive = 0xFF24282F, sideOn = 0xFFFFFFFF;
    public int radius = 6;
    public boolean shadow, caps, slim, light;
    public Backdrop backdrop = Backdrop.NONE;
    public Shape shape = Shape.FLAT;

    private Theme(String id, String label, String hint) {
        this.id = id;
        this.label = label;
        this.hint = hint;
    }

    private Theme window(int win, int side, int card, int cardHover, int line, int field) {
        this.win = win;
        this.side = side;
        this.card = card;
        this.cardHover = cardHover;
        this.line = line;
        this.field = field;
        return this;
    }

    private Theme colours(int accent, int accent2, int text, int muted, int off) {
        this.accent = accent;
        this.accent2 = accent2;
        this.text = text;
        this.muted = muted;
        this.off = off;
        return this;
    }

    private Theme sidebar(int text, int active, int on) {
        this.sideText = text;
        this.sideActive = active;
        this.sideOn = on;
        return this;
    }

    private Theme look(int radius, String font, Shape shape, Backdrop backdrop, String track) {
        this.radius = radius;
        this.font = font;
        this.shape = shape;
        this.backdrop = backdrop;
        this.track = track;
        return this;
    }

    private Theme caps() {
        caps = true;
        return this;
    }

    private Theme slim() {
        slim = true;
        return this;
    }

    private Theme shadow() {
        shadow = true;
        return this;
    }

    private Theme light() {
        light = true;
        return this;
    }

    public static final List<Theme> ALL = List.of(
            new Theme("glass", "Liquid Glass", "Dark glass with light running along its edges, small caps in the game's bold font")
                    .window(0xA8080B12, 0x38000000, 0x17FFFFFF, 0x2EFFFFFF, 0x1FFFFFFF, 0x5A000000)
                    .colours(0xFF6FAEFF, 0xFF2F6CEB, 0xFFF5F8FF, 0xFFA9B5CA, 0x1FFFFFFF)
                    .sidebar(0xFFC4CEE0, 0x2EFFFFFF, 0xFFFFFFFF)
                    .look(10, "smallcaps", Shape.GLASS, Backdrop.LIQUID, "night").shadow(),
            new Theme("one", "One", "Dark glass, soft corners, blue highlights")
                    .look(6, "inter", Shape.FLAT, Backdrop.NONE, "night"),
            new Theme("norisk", "No Risk", "Navy, square edges, a glowing grid and pixel lettering")
                    .window(0xEE0A1024, 0xFF2358E8, 0xFF111B38, 0xFF182650, 0xFF2A4AA8, 0xFF0A122A)
                    .colours(0xFF4A8BFF, 0xFF2459E6, 0xFFF1F5FF, 0xFF8EA2D6, 0xFF1A2750)
                    .sidebar(0xFFDCE7FF, 0xFF4479FF, 0xFFFFFFFF)
                    .look(0, "vanilla", Shape.CHUNKY, Backdrop.GRID, "neon").caps().slim().shadow(),
            new Theme("dawn", "Dawn", "Near-black with a sunrise behind it")
                    .window(0xF20C0C0D, 0xFF101011, 0xFF171718, 0xFF1F1F21, 0xFF29292C, 0xFF111112)
                    .colours(0xFFFF9330, 0xFFF2601C, 0xFFF5F2EF, 0xFF97918B, 0xFF222224)
                    .sidebar(0xFFA9A39D, 0xFF2A1D12, 0xFFFFA64D)
                    .look(8, "inter", Shape.FLAT, Backdrop.SUNRISE, "daybreak").slim(),
            new Theme("lunar", "Lunar", "Flat graphite, green for on and red for off")
                    .window(0xF0141519, 0xFF191A1F, 0xFF202127, 0xFF282A31, 0xFF2F3139, 0xFF17181C)
                    .colours(0xFF3CC47C, 0xFF229A5B, 0xFFEDEEF2, 0xFF8A8D99, 0xFF7C2B33)
                    .sidebar(0xFFA3A6B2, 0xFF26282F, 0xFFFFFFFF)
                    .look(3, "inter", Shape.FLAT, Backdrop.STARS, "night").caps(),
            new Theme("vanilla", "Vanilla", "The game's own buttons, sharp edges and font")
                    .window(0xC8101010, 0x90000000, 0xFF3A3A3A, 0xFF4A4A4A, 0xFF000000, 0xFF000000)
                    .colours(0xFFFFFF55, 0xFFB8B82E, 0xFFFFFFFF, 0xFFA8A8A8, 0xFF2C2C2C)
                    .sidebar(0xFFE0E0E0, 0xFF5A5A5A, 0xFFFFFF55)
                    .look(0, "vanilla", Shape.VANILLA, Backdrop.NONE, "daybreak").shadow(),
            new Theme("essential", "Essential", "Plain charcoal with a bright blue")
                    .window(0xF4181818, 0xFF1D1D1D, 0xFF232323, 0xFF2C2C2C, 0xFF303030, 0xFF141414)
                    .colours(0xFF1D6AFF, 0xFF0A4FD6, 0xFFE5E5E5, 0xFF8C8C8C, 0xFF2D2D2D)
                    .sidebar(0xFFA6A6A6, 0xFF2B2B2B, 0xFFFFFFFF)
                    .look(2, "vanilla", Shape.FLAT, Backdrop.NONE, "daybreak").shadow(),
            new Theme("classic", "PBX Classic", "The steel and gold this mod always had")
                    .window(0xF61A1D26, 0xF0151820, 0xFF232833, 0xFF2D3340, 0xFF3B4252, 0xFF0C0E13)
                    .colours(0xFFF2C45A, 0xFFDC9C3A, 0xFFE9EBF2, 0xFF949BAD, 0xFF2A303C)
                    .sidebar(0xFFC9CEDB, 0xFF3A3424, 0xFFF2C45A).onAccent(0xFF2B1B05)
                    .look(4, "vanilla", Shape.FLAT, Backdrop.NONE, "arena").shadow(),
            new Theme("midnight", "Midnight", "Deep violet under a slow night sky")
                    .window(0xEC100C1E, 0xF0140F26, 0xFF1C1633, 0xFF271F45, 0xFF352B5C, 0xFF0F0B1D)
                    .colours(0xFFA97BFF, 0xFF7446E8, 0xFFF0EBFF, 0xFF9A8FBE, 0xFF261E42)
                    .sidebar(0xFFBEB2E3, 0xFF2C2350, 0xFFFFFFFF)
                    .look(8, "inter", Shape.FLAT, Backdrop.STARS, "night"),
            new Theme("sakura", "Sakura", "Light pink paper and falling petals")
                    .window(0xF4FFF3F7, 0xFFFCE4EC, 0xFFFFFFFF, 0xFFFFEAF1, 0xFFF3C6D6, 0xFFFFFAFC)
                    .colours(0xFFF27BA5, 0xFFDD5486, 0xFF4B2B39, 0xFFA47588, 0xFFF1D9E2)
                    .sidebar(0xFF8A5468, 0xFFFFFFFF, 0xFFD6447B)
                    .look(10, "comfortaa", Shape.FLAT, Backdrop.PETALS, "daybreak").light(),
            new Theme("frost", "Frost", "Bright, cool and quiet")
                    .window(0xF4F3F7FB, 0xFFE6EEF6, 0xFFFFFFFF, 0xFFEDF5FF, 0xFFCAD8E6, 0xFFFAFCFF)
                    .colours(0xFF3E9BE9, 0xFF1D78C9, 0xFF1F2D3A, 0xFF6F8294, 0xFFDCE6EF)
                    .sidebar(0xFF55697C, 0xFFFFFFFF, 0xFF1D78C9)
                    .look(8, "inter", Shape.FLAT, Backdrop.SNOW, "daybreak").light(),
            new Theme("ember", "Ember", "Charred black with sparks drifting up")
                    .window(0xF0140A0A, 0xFF1A0D0C, 0xFF231312, 0xFF321A17, 0xFF4A2420, 0xFF100707)
                    .colours(0xFFFF5A3C, 0xFFC92B1C, 0xFFFFEDE8, 0xFFB3877E, 0xFF331A18)
                    .sidebar(0xFFD6A79E, 0xFF3B1B17, 0xFFFFFFFF)
                    .look(4, "inter", Shape.FLAT, Backdrop.EMBERS, "arena"),
            new Theme("terminal", "Terminal", "Green on black, fixed width, a little rain")
                    .window(0xF2020604, 0xFF030A06, 0xFF06120B, 0xFF0B2114, 0xFF14532D, 0xFF010302)
                    .colours(0xFF3DF58A, 0xFF17A354, 0xFFC5F7D8, 0xFF5AA37A, 0xFF0A1D12)
                    .sidebar(0xFF6FC492, 0xFF0D2A19, 0xFF3DF58A).onAccent(0xFF001A0B)
                    .look(0, "mono", Shape.FLAT, Backdrop.RAIN, "neon"));

    private Theme onAccent(int c) {
        onAccent = c;
        return this;
    }

    public static Theme byId(String id) {
        for (Theme t : ALL) if (t.id.equals(id)) return t;
        return ALL.get(0);
    }

    /** Ready-made highlight colours for people who like a theme but not its accent. */
    public static final int[] ACCENTS = {0xFF5187F1, 0xFF2BC4E8, 0xFF3CC47C, 0xFFB6D93A, 0xFFF2C45A, 0xFFFF9330, 0xFFFF5A5A, 0xFFF27BA5, 0xFFA97BFF, 0xFFE8EAF0};

    /** A see-through colour laid over a solid one. */
    static int over(int base, int top) {
        return mix(base | 0xFF000000, top | 0xFF000000, (top >>> 24) / 255f);
    }

    static int mix(int a, int b, float t) {
        int r = 0;
        for (int s = 0; s <= 24; s += 8) {
            int x = a >>> s & 255, y = b >>> s & 255;
            r |= (Math.round(x + (y - x) * t) & 255) << s;
        }
        return r;
    }

    /** Dark letters on a light accent, white ones on a dark one. */
    static int readable(int on) {
        double l = 0.299 * (on >> 16 & 255) + 0.587 * (on >> 8 & 255) + 0.114 * (on & 255);
        return l > 165 ? 0xFF14161A : 0xFFFFFFFF;
    }
}
