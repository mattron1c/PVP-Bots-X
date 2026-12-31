package org.altarsmp.pbx.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.altarsmp.pbx.practice.Drill;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Drills with their best scores, bot battles, and the results of the last run. */
public final class PracticeScreen extends PbxScreen {

    private static int tab, perSide = 8;
    private static String red = "diamond-smp", blue = "diamond-smp", battleSkill = "hard";

    PracticeScreen() {
        super(Component.literal("Practice"));
        if (PracticeHud.result != null) tab = 0;
    }

    @Override
    protected void init() {
        layout();
        PbxClient.request();
    }

    @Override
    protected String crumb() {
        return PracticeHud.result == null ? "" : "Results";
    }

    @Override
    protected boolean stepBack() {
        if (PracticeHud.result == null) return false;
        PracticeHud.result = null;
        return true;
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mx, int my, float pt) {
        frame(g, Page.PRACTICE, PracticeHud.result != null ? "" : "Your items and position are kept safe and come back afterwards");
        if (PracticeHud.result != null) {
            results(g, PracticeHud.result);
            return;
        }
        int y = tabs(g, "practice", cx, cy, cw, new String[]{"Drills", "Bot battle"}, null, tab, i -> tab = i);
        if (tab == 1) battle(g, y);
        else drills(g, y);
    }

    /** What stands for a drill on its card. */
    private static final Map<Drill, ItemStack> PICTURES = new EnumMap<>(Drill.class);

    private static ItemStack picture(Drill drill) {
        return PICTURES.computeIfAbsent(drill, d -> new ItemStack(switch (d) {
            case DUEL -> Items.DIAMOND_SWORD;
            case COMBO -> Items.NETHERITE_SWORD;
            case TRACKING -> Items.TARGET;
            case CRITS -> Items.NETHERITE_AXE;
            case REACH -> Items.SPYGLASS;
            case SHIELD -> Items.SHIELD;
            case RETOTEM -> Items.TOTEM_OF_UNDYING;
            case MACE -> Items.MACE;
            case RUNNER -> Items.ENDER_PEARL;
            case ARROWS -> Items.BOW;
            case CLUTCH -> Items.PLAYER_HEAD;
            case GAUNTLET -> Items.WITHER_SKELETON_SKULL;
        }));
    }

    private static List<String> kits() {
        List<String> k = new ArrayList<>(List.of("default", "mine"));
        k.addAll(ClientState.kits);
        k.remove("random");
        return k;
    }

    private static String kitLabel(String k) {
        return k.equals("default") ? "Best for the drill" : k.equals("mine") ? "What I carry" : k;
    }

    private static <T> T step(List<T> l, T at, int by) {
        return l.isEmpty() ? at : l.get(Math.floorMod(l.indexOf(at) + by, l.size()));
    }

    private static List<String> levels() {
        List<String> l = new ArrayList<>();
        for (String d : ClientState.difficulties) l.add(d.toLowerCase(Locale.ROOT));
        return l;
    }

    static void start(PbxScreen from, Drill d) {
        Prefs p = Prefs.get();
        PracticeHud.result = null;
        PbxClient.command("pbx practice " + d.id() + " " + p.practiceKit + " " + p.practiceDifficulty + " " + p.practiceRounds + " " + p.practiceArena + " " + p.practiceAdaptive);
        from.vanish();
    }

    private void drills(GuiGraphicsExtractor g, int y) {
        Prefs p = Prefs.get();
        int foot = 55, h = cy + ch - y - foot - 6;
        Drill[] all = Drill.values();
        int cols = columns(cw - 6, 118), w = (cw - 6 - (cols - 1) * 6) / cols, dh = 72, off = scrollStart(g, "drills", cx, y, cw, h);
        for (int i = 0; i < all.length; i++) {
            Drill d = all[i];
            String best = ClientState.bests.get(d.id());
            card(g, "drill" + d.id(), cx + i % cols * (w + 6), y + off + 2 + i / cols * (dh + 6), w, dh, d.label, best == null ? "not tried yet" : "best " + best, best != null, 0,
                    (mx, my, lit) -> {
                        Ui.glow(g, mx, my, 46, Ui.alpha(Ui.ACCENT, 0.10f + 0.18f * lit));
                        item(g, picture(d), mx, my, 24 + 3 * lit);
                    }, () -> start(this, d), null, "drill:" + d.id(), d.hint);
        }
        scrollEnd(g, (all.length + cols - 1) / cols * (dh + 6) + 4);

        int by = cy + ch - foot;
        panel(g, cx, by, cw, foot);
        int c3 = (cw - 28) / 3, x = cx + 8;
        label(g, "Kit", x, by + 6, MUTED);
        List<String> kits = kits();
        cycler(g, x, by + 17, c3, 16, kitLabel(p.practiceKit), () -> set(() -> p.practiceKit = step(kits, p.practiceKit, 1)), () -> set(() -> p.practiceKit = step(kits, p.practiceKit, -1)));
        label(g, "Bot level", x + c3 + 6, by + 6, MUTED);
        cycler(g, x + c3 + 6, by + 17, c3, 16, ClientState.pretty(p.practiceDifficulty), () -> set(() -> p.practiceDifficulty = step(levels(), p.practiceDifficulty, 1)),
                () -> set(() -> p.practiceDifficulty = step(levels(), p.practiceDifficulty, -1)));
        int rx = x + 2 * (c3 + 6);
        label(g, "Rounds in a duel", rx, by + 6, MUTED);
        cycler(g, rx, by + 17, c3, 16, "Best of " + p.practiceRounds, () -> set(() -> p.practiceRounds = p.practiceRounds >= 15 ? 1 : p.practiceRounds + 2),
                () -> set(() -> p.practiceRounds = p.practiceRounds <= 1 ? 15 : p.practiceRounds - 2));
        toggle(g, x, by + 36, c3, "Arena in the sky", p.practiceArena, () -> set(() -> p.practiceArena = !p.practiceArena));
        tip(x, by + 36, c3, 12, "Builds a small platform high up and takes it away again. Off: right where you stand");
        toggle(g, x + c3 + 6, by + 36, c3, "Adapts to me", p.practiceAdaptive, () -> set(() -> p.practiceAdaptive = !p.practiceAdaptive));
        tip(x + c3 + 6, by + 36, c3, 12, "The bot gets better when you win and eases off when you lose");
        toggle(g, rx, by + 36, c3, "Score card on screen", p.practiceHud, () -> set(() -> p.practiceHud = !p.practiceHud));
    }

    private static void set(Runnable r) {
        r.run();
        Prefs.get().save();
    }

    private void side(GuiGraphicsExtractor g, int x, int y, int w, int h, String name, int colour, boolean isRed) {
        panel(g, x, y, w, h);
        Ui.half(g, x, y, w, 18, Ui.R, Ui.alpha(colour, 0.8f), true);
        centered(g, Ui.head(name), x + w / 2, y + 6, 0xFFFFFFFF);
        String kit = isRed ? red : blue;
        item(g, kitIcon(kit), x + w / 2, y + 50, 36);
        List<String> kits = kits();
        kits.remove("default");
        kits.remove("mine");
        cycler(g, x + 8, y + h - 26, w - 16, 18, kit, () -> pick(isRed, step(kits, kit, 1)), () -> pick(isRed, step(kits, kit, -1)));
    }

    private static void pick(boolean isRed, String kit) {
        if (isRed) red = kit;
        else blue = kit;
    }

    private void battle(GuiGraphicsExtractor g, int y) {
        y = wrapped(g, "Two armies line up in front of you and fight it out. Watch, or join in.", cx, y, cw, MUTED) + 6;
        int sw = (cw - 60) / 2, sh = 104;
        side(g, cx, y, sw, sh, "Red", 0xFFE0454F, true);
        side(g, cx + cw - sw, y, sw, sh, "Blue", 0xFF3F7BEA, false);
        Ui.big(g, "VS", cx + cw / 2 - Ui.bigWidth("VS") / 2, y + sh / 2 - 6, Ui.ACCENT);
        y += sh + 12;
        int half = (cw - 12) / 2;
        slider(g, cx, y, half, "Bots on each side", String.valueOf(perSide), Math.sqrt((perSide - 1) / 99.0), v -> perSide = 1 + (int) Math.round(v * v * 99));
        cycler(g, cx + half + 12, y, half, 17, "Level: " + ClientState.pretty(battleSkill), () -> battleSkill = step(levels(), battleSkill, 1), () -> battleSkill = step(levels(), battleSkill, -1));
        y += 28;
        button(g, cx, y, half, 20, "play", "Start " + perSide + " against " + perSide, true, true, () -> {
            PbxClient.command("pbx battle " + perSide + " " + red + " " + blue + " " + battleSkill);
            vanish();
        });
        button(g, cx + half + 12, y, half, 20, "stop", "Call it off", false, true, () -> cmd("pbx battle stop"));
        y += 28;
        if (perSide * 2 + ClientState.bots.size() > ClientState.max) label(g, fit("That is more than the limit of " + ClientState.max + " bots (Settings, Spawning).", cw), cx, y, RED);
    }

    private static String s(JsonObject o, String k) {
        return o.has(k) ? o.get(k).getAsString() : "";
    }

    private void results(GuiGraphicsExtractor g, JsonObject o) {
        Drill d = Drill.parse(s(o, "drill"));
        boolean record = o.has("record") && o.get("record").getAsBoolean();
        int lw = Math.min(190, cw * 2 / 5), x = cx, y = cy;
        panel(g, x, y, lw, ch);
        int mid = x + lw / 2;
        Ui.glow(g, mid, y + 62, 130, Ui.alpha(record ? 0xFFFFC94A : Ui.ACCENT, 0.28f + 0.06f * (float) Math.sin(seconds() * 2)));
        if (record || d == null) Ui.icon(g, record ? "trophy" : "practice", mid - 14, y + 20, 28, record ? 0xFFFFC94A : Ui.ACCENT);
        else item(g, picture(d), mid, y + 34, 32);
        String score = s(o, "score");
        Ui.big(g, score, mid - Ui.bigWidth(score) / 2, y + 58, TEXT);
        centered(g, s(o, "unit"), mid, y + 74, MUTED);
        centered(g, record ? "New record!" : "Best: " + s(o, "best"), mid, y + 88, record ? 0xFFFFC94A : MUTED);
        centered(g, fit(s(o, "note"), lw - 16), mid, y + 102, TEXT);
        centered(g, fit(s(o, "kit") + "  •  " + ClientState.pretty(s(o, "difficulty")), lw - 16), mid, y + 114, MUTED);
        int by = y + ch - 62;
        if (d != null) button(g, x + 8, by, lw - 16, 18, "refresh", "Again", true, true, () -> start(this, d));
        button(g, x + 8, by + 21, lw - 16, 16, "practice", "Other drills", false, true, this::stepBack);
        button(g, x + 8, by + 40, lw - 16, 16, "close", "Done", false, true, () -> {
            PracticeHud.result = null;
            onClose();
        });

        int rx = x + lw + 10, w = cw - lw - 10;
        section(g, "Numbers", rx, y, w);
        y += 14;
        JsonArray lines = PracticeHud.lines();
        for (int i = 0; i < lines.size(); i++) {
            JsonObject l = lines.get(i).getAsJsonObject();
            // Rows come in one after the other.
            if (i % 2 == 0) Ui.round(g, rx, y, w, 15, Math.min(Ui.R, 4), Ui.alpha(Ui.CARD, 0.7f));
            label(g, s(l, "l"), rx + 6, y + 4, MUTED);
            String v = s(l, "v");
            label(g, v, rx + w - 6 - Ui.width(v), y + 4, TEXT);
            y += 15;
        }
        String tip = s(o, "tip");
        if (!tip.isEmpty()) {
            y += 8;
            section(g, "Try this next", rx, y, w);
            wrapped(g, tip, rx, y + 14, w, TEXT);
        }
    }

    @Override
    public void onClose() {
        PracticeHud.result = null;
        super.onClose();
    }
}
