package org.altarsmp.pbx.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.ClientBrand;
import org.altarsmp.pbx.client.ClientState.BotView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Bots, Spawn, Orders and Settings. Every action is an ordinary /pbx command. */
public final class ControlCenterScreen extends PbxScreen {

    private enum Sub { OVERVIEW, FIGHTING, STYLES, LOOK }

    private static final String[] SUBS = {"Overview", "Fighting", "Styles", "Look"};

    private static Sub sub = Sub.OVERVIEW;
    private static String selected;
    private static int botTab, settingsTab;
    private static String spawnKit = "diamond-smp", spawnDiff = "hard", squadSel = "all";
    private static int spawnCount = 1, spawnRadius = 8, colour = 0;
    static final String[] COLOURS = {"red", "blue", "green", "yellow", "aqua", "light_purple", "gold", "white", "dark_red", "dark_blue"};

    private final Page at;
    private Field nameBox, skinBox, teamBox, searchBox;

    public ControlCenterScreen(String botId) {
        this(Page.BOTS);
        if (botId != null && !botId.isEmpty()) selected = botId;
    }

    private ControlCenterScreen(Page at) {
        super(Component.literal("PVPBOTSX"));
        this.at = at;
    }

    static ControlCenterScreen at(Page page) {
        if (page == Page.BOTS) selected = null;
        return new ControlCenterScreen(page);
    }

    @Override
    protected void init() {
        layout();
        nameBox = box(nameBox, 16, "blank = random");
        skinBox = box(skinBox, 40, "player name or UUID");
        teamBox = box(teamBox, 16, "team name");
        searchBox = box(searchBox, 24, "Filter...");
        PbxClient.request();
    }

    @Override
    protected String crumb() {
        BotView b = at == Page.BOTS ? ClientState.byId(selected) : null;
        return b == null ? "" : b.name;
    }

    @Override
    protected boolean stepBack() {
        if (at != Page.BOTS || ClientState.byId(selected) == null) return false;
        selected = null;
        return true;
    }

    @Override
    protected int headerTools(GuiGraphicsExtractor g, int right, int y) {
        if (at != Page.BOTS && at != Page.SETTINGS || ClientState.byId(selected) != null && at == Page.BOTS) return 0;
        place(g, searchBox, right - 104, y + 1, 104);
        return 108;
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mx, int my, float pt) {
        int alive = 0, fighting = 0;
        for (BotView b : ClientState.bots) {
            if (b.alive) alive++;
            if (!b.target.isEmpty()) fighting++;
        }
        BotView b = at == Page.BOTS ? ClientState.byId(selected) : null;
        frame(g, at, b != null ? "" : switch (at) {
            case BOTS -> ClientState.bots.size() + " of " + ClientState.max + "  •  " + alive + " alive  •  " + fighting + " fighting";
            case HOME -> ClientState.bots.isEmpty() ? "No bots around" : alive + " bots  •  " + fighting + " fighting";
            case SPAWN -> ClientState.pool + " real skins ready";
            default -> at.hint;
        });
        switch (at) {
            case HOME -> home(g);
            case SPAWN -> spawn(g);
            case SQUAD -> orders(g);
            case SETTINGS -> settings(g);
            default -> {
                if (b == null) grid(g);
                else detail(g, b);
            }
        }
    }

    // ---------------------------------------------------------------- Home

    private void tile(GuiGraphicsExtractor g, String key, int x, int y, int w, String icon, String value, String name, int colour, float share, String tip) {
        float lit = glow("tile" + key, hovered(x, y, w, 42));
        Ui.pane(g, x, y, w, 42, Ui.R, Theme.mix(Ui.alpha(Ui.CARD, 0.8f), Ui.HOVER, lit), Ui.LINE);
        Ui.glow(g, x + 17, y + 17, 46, Ui.alpha(colour, 0.20f + 0.15f * lit));
        Ui.icon(g, icon, x + 10, y + 10, 14, colour);
        Ui.big(g, Ui.fitted(value, (w - 36) * 2 / 3), x + 32, y + 8, TEXT);
        Ui.text(g, Ui.fitted(name, w - 38), x + 32, y + 24, MUTED);
        float k = anim("tilebar" + key, Math.max(0, Math.min(1, share)), 5);
        Ui.round(g, x + 8, y + 36, w - 16, 2, 0, Ui.OFF);
        Ui.round(g, x + 8, y + 36, Math.round((w - 16) * k), 2, 0, colour);
        tip(x, y, w, 42, tip);
    }

    private static int tickColour(double ms) {
        return ms < 30 ? GREEN : ms < 45 ? 0xFFF2C45A : RED;
    }

    private static ItemStack pic(String id) {
        return PICS.computeIfAbsent(id, k -> new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(k))));
    }

    private static final java.util.Map<String, ItemStack> PICS = new java.util.HashMap<>();

    private record Quick(String label, String item, String tip, Runnable run) {
    }

    private void home(GuiGraphicsExtractor g) {
        int x = cx, y = cy, w = cw, alive = 0, fighting = 0;
        for (BotView b : ClientState.bots) {
            if (b.alive) alive++;
            if (fighting(b)) fighting++;
        }
        double ms = ClientState.perf("mspt"), brain = ClientState.perf("brain");
        int tw = (w - 3 * 6) / 4;
        tile(g, "bots", x, y, tw, "bots", String.valueOf(alive), alive == 1 ? "bot alive" : "bots alive", Ui.ACCENT, alive / (float) Math.max(1, ClientState.max), "Room for " + ClientState.max + ". Settings, Spawning raises it");
        tile(g, "fight", x + tw + 6, y, tw, "sword", String.valueOf(fighting), "in a fight", fighting > 0 ? RED : MUTED, fighting / (float) Math.max(1, alive), "Bots that have someone to fight right now");
        tile(g, "tick", x + 2 * (tw + 6), y, tw, "refresh", ClientState.perf.isEmpty() ? "-" : String.format(Locale.ROOT, "%.1f", ms), "ms per tick", tickColour(ms), (float) (ms / 50), "How long the server needs for one tick. Under 50 it keeps all 20 a second");
        tile(g, "brain", x + 3 * (tw + 6), y, tw, "settings", ClientState.perf.isEmpty() ? "-" : String.format(Locale.ROOT, "%.1f", brain), "ms of it bots", tickColour(brain * 1.5), (float) (brain / 50), "The part of every tick that goes into bots thinking");
        y += 50;
        section(g, "Start something", x, y, w);
        y += 13;
        Prefs p = Prefs.get();
        Quick[] q = {
                new Quick("Duel a bot", "diamond_sword", "A few rounds, one against one. Kit and level as set on the Practice page", () -> PracticeScreen.start(this, org.altarsmp.pbx.practice.Drill.DUEL)),
                new Quick("Spawn one", "armor_stand", "One bot with the " + spawnKit + " kit, right here", () -> {
                    cmd("pbx spawn random " + spawnKit + " " + spawnDiff);
                    toast("Bot on its way");
                }),
                new Quick("Gauntlet", "blaze_powder", "Waves that keep getting harder", () -> PracticeScreen.start(this, org.altarsmp.pbx.practice.Drill.GAUNTLET)),
                new Quick("Bot battle", "tnt", "Ten against ten, tier SMP kits against maces. You watch", () -> {
                    cmd("pbx battle 10 smp mace");
                    vanish();
                }),
                new Quick("Kits", "chest", "Look into every kit, change them, make your own", () -> go(Page.KITS)),
                new Quick("Missions", "filled_map", "Send whole teams to places", () -> go(Page.MISSIONS))};
        int qw = (w - (q.length - 1) * 6) / q.length;
        for (int i = 0; i < q.length; i++) {
            Quick a = q[i];
            card(g, "home" + i, x + i * (qw + 6), y, qw, 58, a.label, "", false, 0, (mx, my, lit) -> item(g, pic(a.item), mx, my, 22 + 3 * lit), a.run, null, null, a.tip);
        }
        y += 66;
        int half = (w - 8) / 2, h = cy + ch - y;
        section(g, fighting > 0 ? "In a fight" : "Your bots", x, y, half);
        int ly = y + 13, rows = Math.max(1, (h - 13) / 20), shown = 0;
        for (int pass = 0; pass < 2 && shown < rows; pass++) for (BotView b : ClientState.bots) {
            if (shown >= rows || fighting(b) != (pass == 0) || (pass == 1 && fighting > 0)) continue;
            boolean hov = hovered(x, ly, half, 18);
            float lit = glow("live" + b.id, hov);
            Ui.pane(g, x, ly, half, 18, Math.min(Ui.R, 8), Theme.mix(Ui.alpha(Ui.CARD, 0.7f), Ui.HOVER, lit), Ui.LINE);
            face(g, b.uuid, x + 4, ly + 3, 12);
            String name = Ui.fitted(Ui.raw(b.name), 74);
            label(g, name, x + 21, ly + 6, TEXT);
            bar(g, x + half - 44, ly + 8, 36, 3, b.max <= 0 ? 0 : b.hp / b.max, "bar_hp");
            label(g, fit(fighting(b) ? "vs " + b.target : b.alive ? ClientState.pretty(b.state) + ", " + b.kit : "dead", half - 154), x + 100, ly + 6, MUTED);
            region(x, ly, half, 18, () -> minecraft.gui.setScreen(new ControlCenterScreen(b.id)));
            ly += 20;
            shown++;
        }
        if (shown == 0) {
            label(g, "Nobody here yet.", x, ly + 3, TEXT);
            wrapped(g, "Spawn one above, or pick a drill on the Practice page. Hold the Commander's Baton to order bots about in the world.", x, ly + 15, half - 6, MUTED);
        }
        performance(g, x + half + 8, y, half, h, false);
    }

    /** Tick times as a small graph, and the three presets. */
    private void performance(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean wide) {
        section(g, "Performance", x, y, w);
        y += 13;
        String[][] presets = {{"Quality", "quality", "Bots think at full rate far away and bring mobs like real players"}, {"Balanced", "balanced", "The usual"},
                {"Most bots", "max", "Bots nobody is looking at do as little as they can. For hundreds of them"}};
        String far = ClientState.settings.getOrDefault("farThinkDistance", "");
        int on = far.equals("160") ? 0 : far.equals("96") ? 1 : far.equals("40") ? 2 : -1, bw = (w - 6) / 3;
        for (int i = 0; i < 3; i++) {
            String[] pr = presets[i];
            button(g, x + i * (bw + 3), y, bw, 16, pr[0], i == on, true, () -> cmd("pbx performance " + pr[1]));
            tip(x + i * (bw + 3), y, bw, 16, pr[2]);
        }
        y += 21;
        int gh = Math.min(wide ? 40 : 60, h - 34 - 14);
        if (gh < 16) return;
        Ui.pane(g, x, y, w, gh, Math.min(Ui.R, 8), Ui.FIELD, Ui.LINE);
        int n = ClientState.TICKS.size(), i = 0, line = y + gh - 3 - Math.round((gh - 6) * 50 / 60f);
        float step = (w - 8) / 60f;
        for (float v : ClientState.TICKS) {
            int bh = Math.max(1, Math.round((gh - 6) * Math.min(60, v) / 60f)), bx = x + 4 + Math.round((60 - n + i) * step);
            Ui.fill(g, bx, y + gh - 3 - bh, Math.max(1, Math.round(step) - 1), bh, Ui.alpha(tickColour(v), 0.45f + 0.55f * i / Math.max(1, n)));
            i++;
        }
        Ui.fill(g, x + 4, line, w - 8, 1, Ui.alpha(RED, 0.5f));
        tip(x, y, w, gh, "Tick time over the last minute or so. Past the red line the server can't keep 20 ticks a second");
        int strain = (int) ClientState.perf("strain");
        String easing = "false".equals(ClientState.settings.get("autoPerformance")) ? "easing off" : strain == 0 ? "no easing needed" : "easing step " + strain + " of 4";
        label(g, fit((int) ClientState.perf("resting") + " bots resting  •  " + easing, w), x, y + gh + 4, MUTED);
    }

    // ---------------------------------------------------------------- Bots

    private static boolean fighting(BotView b) {
        return !b.target.isEmpty();
    }

    private void grid(GuiGraphicsExtractor g) {
        int[] n = new int[5];
        for (BotView b : ClientState.bots) {
            n[0]++;
            if (fighting(b)) n[1]++;
            if (!b.team.isEmpty()) n[2]++;
            if (Prefs.get().favourites.contains("bot:" + b.name)) n[3]++;
            if (!b.alive) n[4]++;
        }
        int y = tabs(g, "bots", cx, cy, cw - 70, new String[]{"All", "Fighting", "In a team", "Favourites", "Dead"}, n, botTab, i -> {
            botTab = i;
            scrollTop("bots");
        });
        button(g, cx + cw - 62, cy - 1, 62, 15, "plus", "Spawn", true, true, () -> go(Page.SPAWN));
        String find = searchBox.getValue().trim().toLowerCase(Locale.ROOT);
        List<BotView> list = new ArrayList<>();
        for (BotView b : ClientState.bots) {
            boolean in = switch (botTab) {
                case 1 -> fighting(b);
                case 2 -> !b.team.isEmpty();
                case 3 -> Prefs.get().favourites.contains("bot:" + b.name);
                case 4 -> !b.alive;
                default -> true;
            };
            if (in && (find.isEmpty() || (b.name + " " + b.team + " " + b.kit).toLowerCase(Locale.ROOT).contains(find))) list.add(b);
        }
        int h = cy + ch - y;
        if (list.isEmpty()) {
            Ui.icon(g, "bots", cx + cw / 2 - 16, y + h / 2 - 34, 32, Ui.alpha(MUTED, 0.5f));
            centered(g, ClientState.bots.isEmpty() ? "No bots yet" : "Nothing matches", cx + cw / 2, y + h / 2 + 4, TEXT);
            if (ClientState.bots.isEmpty()) button(g, cx + cw / 2 - 50, y + h / 2 + 18, 100, 18, "plus", "Spawn one", true, true, () -> go(Page.SPAWN));
            return;
        }
        int cols = columns(cw - 6, 104), bw = (cw - 6 - (cols - 1) * 6) / cols, bh = 76, off = scrollStart(g, "bots", cx, y, cw, h);
        for (int i = 0; i < list.size(); i++) {
            int by = y + off + 2 + (i / cols) * (bh + 6);
            if (by > y + h || by + bh < y) continue;    // hundreds of bots: only draw the cards on screen
            BotView b = list.get(i);
            int bx = cx + (i % cols) * (bw + 6);
            String sub = b.alive ? b.kit : "dead";
            card(g, "bot" + b.id, bx, by, bw, bh, Ui.raw(b.name), sub, fighting(b), !b.alive ? MUTED : fighting(b) ? RED : GREEN, (mx, my, lit) -> {
                int s = 24;
                face(g, b.uuid, mx - s / 2, my - s / 2 - 3, s);
                if (b.alive && b.max > 0) bar(g, mx - 17, my + 14, 34, 2, b.hp / b.max, "bar_hp");
            }, () -> {
                selected = b.id;
                turned();
            }, () -> cmd("pbx order " + b.name + " follow"), "bot:" + b.name, (fighting(b) ? "Fighting " + b.target : ClientState.pretty(b.state))
                    + (b.team.isEmpty() ? "" : " - team " + b.team) + (b.dist >= 0 ? " - " + Math.round(b.dist) + " blocks away" : "") + ". Right click: follow me");
        }
        scrollEnd(g, (list.size() + cols - 1) / cols * (bh + 6) + 4);
    }

    private Player entity(BotView b) {
        return minecraft.level == null || b.uuid == null ? null : minecraft.level.getPlayerByUUID(b.uuid);
    }

    private void detail(GuiGraphicsExtractor g, BotView b) {
        int pw = Math.min(128, cw / 4), x = cx, y = cy;
        // the bot itself
        panel(g, x, y, pw, ch);
        Player e = entity(b);
        int mh = ch - 92;
        Ui.glow(g, x + pw / 2, y + mh / 2, Math.round(pw * 1.2f), Ui.alpha(Ui.ACCENT, 0.13f));
        if (e != null) model(g, x + 4, y + 6, x + pw - 4, y + mh, Math.min(pw / 2, mh / 3), e);
        else centered(g, b.alive ? "too far to see" : "dead", x + pw / 2, y + mh / 2, MUTED);
        ClientBrand brand = ClientBrand.parse(b.client);
        int ty = y + mh + 4, nameW = Math.min(pw - 24, Ui.width(Ui.raw(b.name))), nx = x + (pw - nameW) / 2;
        if (brand != null && brand != ClientBrand.NONE) logo(g, brand, nx - 12, ty - 1, 10);
        label(g, fit(Ui.raw(b.name), pw - 24), nx, ty, TEXT);
        bar(g, x + 8, ty + 12, pw - 16, 5, b.max <= 0 ? 0 : b.hp / b.max, "bar_hp");
        centered(g, b.alive ? String.format(Locale.ROOT, "%.1f / %.0f", b.hp + b.absorb, b.max) : "dead", x + pw / 2, ty + 20, MUTED);
        String state = !b.alive ? (b.respawn ? "Respawning" : "Gone") : fighting(b) ? "Fighting " + b.target : ClientState.pretty(b.state);
        centered(g, fit(state, pw - 10), x + pw / 2, ty + 32, fighting(b) ? RED : TEXT);
        String now = !b.move.isEmpty() ? ClientState.pretty(b.move) : b.note.isEmpty() ? b.order : b.note;
        centered(g, fit(now, pw - 10), x + pw / 2, ty + 42, MUTED);
        button(g, x + 6, y + ch - 32, pw - 12, 14, "chat", "Talk", false, true, () -> cmd("pbx dialog " + b.name));
        boolean arm = armed("despawn:" + b.name);
        danger(g, x + 6, y + ch - 17, pw - 12, 13, arm ? "Click again" : "Despawn", arm, () -> {
            if (!arm) {
                arm("despawn:" + b.name);
                return;
            }
            cmd("pbx despawn " + b.name);
            selected = null;
        });

        int px = x + pw + 10, w = cw - pw - 10;
        int py = tabs(g, "sub", px, y, w, SUBS, null, sub.ordinal(), i -> sub = Sub.values()[i]);
        switch (sub) {
            case OVERVIEW -> overview(g, b, px, py, w);
            case FIGHTING -> fightingTab(g, b, px, py, w);
            case STYLES -> styles(g, b, px, py, w);
            case LOOK -> look(g, b, px, py, w);
        }
    }

    private void stat(GuiGraphicsExtractor g, int x, int y, int w, String value, String name) {
        panel(g, x, y, w, 28);
        centered(g, fit(value, w - 6), x + w / 2, y + 6, Ui.ACCENT);
        centered(g, fit(name, w - 6), x + w / 2, y + 17, MUTED);
    }

    private void overview(GuiGraphicsExtractor g, BotView b, int x, int y, int w) {
        String[][] st = {{String.valueOf(b.kills), "Kills"}, {String.valueOf(b.deaths), "Deaths"}, {String.valueOf(b.streak), "Streak"},
                {String.valueOf(b.combo), "Best combo"}, {String.valueOf(b.crits), "Crits"}, {String.format(Locale.ROOT, "%.0f", b.bestSmash), "Top smash"}};
        int sw = (w - 5 * 4) / 6;
        for (int i = 0; i < 6; i++) stat(g, x + i * (sw + 4), y, sw, st[i][0], st[i][1]);
        y += 36;
        section(g, "Orders", x, y, w);
        y += 13;
        String n = b.name;
        String[][] o = {{"Follow", "order " + n + " follow", "play"}, {"Hold", "order " + n + " hold", "stop"}, {"Guard here", "guard " + n, "shield"},
                {"Protect me", "bodyguard " + n, "relations"}, {"Bring", "bring " + n, "import"}, {"Go to", "tp " + n, "forward"},
                {"Duel me", "duel " + n, "sword"}, {"Stand down", "order " + n + " none", "mute"}};
        int bw = (w - 9) / 4;
        for (int i = 0; i < o.length; i++) {
            String c = o[i][1];
            button(g, x + (i % 4) * (bw + 3), y + (i / 4) * 19, bw, 16, o[i][2], o[i][0], false, true, () -> cmd("pbx " + c));
        }
        y += 45;
        section(g, "Kit", x, y, w);
        y += 13;
        int half = (w - 6) / 2;
        g.item(kitIcon(b.kit), x, y);
        cycler(g, x + 20, y, half - 20, 16, b.kit, () -> cycleKit(b, 1), () -> cycleKit(b, -1));
        tip(x + 20, y, half - 20, 16, "Re-gears the bot at once");
        button(g, x + half + 6, y, (half - 3) / 2, 16, "edit", "Edit kit", false, ClientState.kits.contains(b.kit),
                () -> minecraft.gui.setScreen(KitScreen.edit(b.kit)));
        button(g, x + half + 9 + (half - 3) / 2, y, (half - 3) / 2, 16, "refresh", "Refill", false, true, () -> cmd("pbx kit apply " + n + " " + b.kit));
        y += 24;
        section(g, "Keeps", x, y, w);
        y += 14;
        int tw = w / 3;
        toggle(g, x, y, tw - 6, "Respawns", b.respawn, () -> cmd("pbx respawn " + n + " " + !b.respawn));
        tip(x, y, tw - 6, 12, "Comes back after dying");
        toggle(g, x + tw, y, tw - 6, "Survives restarts", b.persistent, () -> cmd("pbx persist " + n + " " + !b.persistent));
        tip(x + tw, y, tw - 6, 12, "Saved with the world");
        toggle(g, x + 2 * tw, y, tw - 6, "Talks", b.chatter, () -> cmd("pbx chatter " + n + " " + !b.chatter));
        tip(x + 2 * tw, y, tw - 6, 12, "This bot's chat messages. Settings has one switch for every bot");
        y += 22;
        if (y < cy + ch - 12) button(g, x, y, bw, 16, "play", "Respawn now", false, true, () -> cmd("pbx respawn-now " + n));
        if (y < cy + ch - 12) label(g, fit("Team: " + (b.team.isEmpty() ? "none" : b.team) + "   Holding: " + (b.held.isEmpty() ? "-" : b.held), w - bw - 10), x + bw + 10, y + 5, MUTED);
    }

    private void fightingTab(GuiGraphicsExtractor g, BotView b, int x, int y, int w) {
        String n = b.name;
        section(g, "Difficulty", x, y, w);
        y += 13;
        List<String> d = ClientState.difficulties;
        int bw = (w - Math.max(0, d.size() - 1) * 3) / Math.max(1, d.size());
        for (int i = 0; i < d.size(); i++) {
            String v = d.get(i);
            button(g, x + i * (bw + 3), y, bw, 17, ClientState.pretty(v), v.equals(b.difficulty), true, () -> cmd("pbx difficulty " + n + " " + v.toLowerCase(Locale.ROOT)));
        }
        y += 21;
        y = wrapped(g, "Sets reaction time, aim, combos, shield and totem skill, and how clever its attacks are.", x, y, w, MUTED) + 6;
        section(g, "Attitude", x, y, w);
        y += 13;
        List<String> m = ClientState.modes;
        bw = (w - Math.max(0, m.size() - 1) * 3) / Math.max(1, m.size());
        for (int i = 0; i < m.size(); i++) {
            String v = m.get(i);
            button(g, x + i * (bw + 3), y, bw, 17, ClientState.pretty(v), v.equals(b.mode), true, () -> cmd("pbx mode " + n + " " + v.toLowerCase(Locale.ROOT)));
        }
        y += 28;
        slider(g, x, y, w, "Reach", String.format(Locale.ROOT, "%.2f blocks", reachDrag >= 0 ? reachDrag : b.range), ((reachDrag >= 0 ? reachDrag : b.range) - 2) / 2.5,
                v -> reachDrag = Math.round((2 + v * 2.5) * 20) / 20.0);
        reachBot = n;
        y += 24;
        wrapped(g, "3.0 is what a real player has. Going past it is for boss fights, not for practice.", x, y, w, MUTED);
        y += 18;
        section(g, "Right now", x, y, w);
        y += 13;
        label(g, fit("Doing: " + (b.move.isEmpty() ? ClientState.pretty(b.state) : ClientState.pretty(b.move)) + (b.note.isEmpty() ? "" : "  -  " + b.note), w), x, y, TEXT);
        label(g, fit("Order: " + b.order, w), x, y + 11, MUTED);
    }

    private double reachDrag = -1;
    private String reachBot = "";

    @Override
    protected void released() {
        if (reachDrag >= 0) cmd("pbx range " + reachBot + " " + String.format(Locale.ROOT, "%.2f", reachDrag));
        BotView b = ClientState.byId(selected);
        if (b != null && reachDrag >= 0) b.range = reachDrag;
        reachDrag = -1;
        if (at == Page.SETTINGS) Prefs.get().save();
        if (setting != null) cmd("pbx config " + setting + " " + settingTo);
        setting = null;
    }

    private void styles(GuiGraphicsExtractor g, BotView b, int x, int y, int w) {
        List<ClientState.StyleInfo> list = ClientState.styles;
        String n = b.name;
        label(g, fit(b.styles.size() + " of " + list.size() + " techniques on", w - 130), x, y + 3, MUTED);
        button(g, x + w - 122, y - 1, 60, 14, "All on", () -> cmd("pbx style " + n + " all true"));
        button(g, x + w - 60, y - 1, 60, 14, "All off", () -> cmd("pbx style " + n + " all false"));
        y += 18;
        int cols = w > 400 ? 3 : 2, colW = (w - 6) / cols, h = cy + ch - y, off = scrollStart(g, "styles", x, y, w, h);
        for (int i = 0; i < list.size(); i++) {
            ClientState.StyleInfo s = list.get(i);
            int sx = x + 3 + (i % cols) * colW, sy = y + off + 3 + (i / cols) * 17;
            boolean on = b.styles.contains(s.id());
            toggle(g, sx, sy, colW - 6, s.label(), on, () -> cmd("pbx style " + n + " " + s.id().toLowerCase(Locale.ROOT) + " " + !on));
            tip(sx, sy, colW - 6, 13, s.desc());
        }
        scrollEnd(g, (list.size() + cols - 1) / cols * 17 + 8);
    }

    static void logo(GuiGraphicsExtractor g, ClientBrand brand, int x, int y, int size) {
        if (brand == ClientBrand.NONE) {
            Ui.icon(g, "close", x + size / 4, y + size / 4, size / 2, Ui.MUTED);
            return;
        }
        int c = Ui.a(0xFFFFFFFF);
        g.blit(RenderPipelines.GUI_TEXTURED, Identifier.fromNamespaceAndPath(PbxMod.ID, "textures/gui/" + brand.id() + ".png"), x, y, 0, 0, size, size, size, size, c);
    }

    private void look(GuiGraphicsExtractor g, BotView b, int x, int y, int w) {
        String n = b.name;
        section(g, "Client logo", x, y, w);
        y += 13;
        ClientBrand[] all = ClientBrand.values();
        int cols = all.length, bw = (w - (cols - 1) * 4) / cols, bh = 54;
        for (int i = 0; i < cols; i++) {
            ClientBrand c = all[i];
            String name = c == ClientBrand.NONE ? "None" : c.label.replace(" Client", "").replace(" Mod", "");
            card(g, "brand" + c.id(), x + i * (bw + 4), y, bw, bh, name, "", c.id().equals(b.client), 0,
                    (mx, my, lit) -> logo(g, c, mx - 10, my - 10, 20), () -> cmd("pbx client " + n + " " + c.id()), null, null,
                    c == ClientBrand.NONE ? "Plays without a client logo" : "Shows the " + c.label + " logo beside the name, above the head and in the tab list");
        }
        y += bh + 10;
        section(g, "Skin", x, y, w);
        y += 13;
        label(g, fit("Now: " + b.skin, w), x, y, MUTED);
        y += 13;
        place(g, skinBox, x, y, Math.min(180, w / 2));
        String v = skinBox.getValue().trim();
        int sx = x + Math.min(180, w / 2) + 4, sw = (x + w - sx - 4) / 2;
        button(g, sx, y, sw, 16, "Use name", false, !v.isEmpty(), () -> cmd("pbx skin " + n + " name " + v));
        button(g, sx + sw + 4, y, sw, 16, "Use UUID", false, !v.isEmpty(), () -> cmd("pbx skin " + n + " uuid " + v));
        y += 20;
        int half = (w - 4) / 2;
        button(g, x, y, half, 16, "dice", "Random real player", false, true, () -> cmd("pbx skin " + n + " random"));
        button(g, x + half + 4, y, half, 16, "refresh", "Default skin", false, true, () -> cmd("pbx skin " + n + " default"));
        y += 22;
        wrapped(g, "Random skins come from real Minecraft accounts, not only from people on this server.", x, y, w, MUTED);
    }

    private void cycleKit(BotView b, int dir) {
        List<String> k = ClientState.kits;
        if (!k.isEmpty()) cmd("pbx kit apply " + b.name + " " + k.get(Math.floorMod(k.indexOf(b.kit) + dir, k.size())));
    }

    // ---------------------------------------------------------------- Spawn

    /** Kit cards for picking one; shared by Spawn, Orders and Practice. */
    static final int KIT_H = 50;

    private void spawn(GuiGraphicsExtractor g) {
        int rw = Math.min(170, cw / 3), lw = cw - rw - 10, x = cx, y = cy;
        section(g, "Kit", x, y, lw);
        y += 13;
        List<String> kits = ClientState.kits;
        int cols = columns(lw - 6, 74), kw = (lw - 6 - (cols - 1) * 6) / cols, h = cy + ch - y, off = scrollStart(g, "spawnkits", x, y, lw, h);
        for (int i = 0; i < kits.size(); i++) {
            String k = kits.get(i);
            int ky = y + off + 2 + i / cols * (KIT_H + 6);
            if (ky > y + h || ky + KIT_H < y) continue;
            card(g, "sk" + k, x + i % cols * (kw + 6), ky, kw, KIT_H, k, "", k.equals(spawnKit), 0,
                    (mx, my, lit) -> item(g, kitIcon(k), mx, my, 18 + 2 * lit), () -> spawnKit = k, () -> minecraft.gui.setScreen(KitScreen.edit(k)),
                    "kit:" + k, org.altarsmp.pbx.kit.Kits.about(k) + (org.altarsmp.pbx.kit.Kits.about(k).isEmpty() ? "" : ". ") + "Right click to look inside");
        }
        scrollEnd(g, (kits.size() + cols - 1) / cols * (KIT_H + 6) + 4);

        int px = cx + lw + 10, py = cy, w = rw;
        panel(g, px, py, w, ch);
        px += 8;
        w -= 16;
        py += 8;
        label(g, "Name", px, py, MUTED);
        place(g, nameBox, px, py + 10, w);
        py += 31;
        label(g, "Team (optional)", px, py, MUTED);
        place(g, teamBox, px, py + 10, w - 22);
        colourButton(g, px + w - 18, py + 10);
        py += 31;
        label(g, "Difficulty", px, py, MUTED);
        List<String> d = ClientState.difficulties;
        if (!d.isEmpty()) {
            int i = Math.max(0, indexOf(d, spawnDiff));
            cycler(g, px, py + 10, w, 16, ClientState.pretty(d.get(i)), () -> spawnDiff = d.get((i + 1) % d.size()), () -> spawnDiff = d.get(Math.floorMod(i - 1, d.size())));
        }
        py += 31;
        String logos = ClientState.settings.getOrDefault("clientLogos", "random");
        label(g, "Client logo", px, py, MUTED);
        List<String> brands = new ArrayList<>(List.of("random"));
        for (ClientBrand b : ClientBrand.values()) brands.add(b.id());
        int bi = Math.max(0, indexOf(brands, logos.equals("off") ? "none" : logos));
        String chance = ClientState.settings.getOrDefault("clientLogoChance", "8");
        int lw2 = (w - (brands.size() - 1) * 2) / brands.size();
        for (int i = 0; i < brands.size(); i++) {
            String id = brands.get(i);
            int lx = px + i * (lw2 + 2);
            button(g, lx, py + 10, lw2, 16, "", i == bi, true, () -> newLogo(id));
            if (i == 0) Ui.icon(g, "dice", lx + lw2 / 2 - 5, py + 13, 10, i == bi ? Ui.ON : TEXT);
            else logo(g, ClientBrand.values()[i - 1], lx + lw2 / 2 - 5, py + 13, 10);
            tip(lx, py + 10, lw2, 16, i == 0 ? "Mostly none: about " + chance + " bots in 100 show a client. Settings, Chat & looks changes that"
                    : i == 1 ? "No logo on any new bot" : "Every new bot plays on " + ClientBrand.values()[i - 1].label);
        }
        py += 31;
        slider(g, px, py, w, "How many", String.valueOf(spawnCount), Math.sqrt((spawnCount - 1) / 199.0), v -> spawnCount = 1 + (int) Math.round(v * v * 199));
        py += 22;
        slider(g, px, py, w, "Spread", spawnRadius + " blocks", (spawnRadius - 1) / 47.0, v -> spawnRadius = 1 + (int) Math.round(v * 47));
        int by = cy + ch - 62;
        String name = nameBox.getValue().trim(), team = teamBox.getValue().trim();
        button(g, px, by, w, 20, "spawn", spawnCount > 1 ? "Spawn " + spawnCount + " bots" : "Spawn bot", true, true, () -> {
            if (spawnCount > 1) cmd("pbx mass " + spawnCount + " " + spawnKit + " " + spawnRadius + (team.isEmpty() ? "" : " " + team));
            else {
                // A random name isn't known here, so a random bot for a team goes through the mass command.
                if (!name.isEmpty() || team.isEmpty()) cmd("pbx spawn " + (name.isEmpty() ? "random" : name) + " " + spawnKit + " " + spawnDiff.toLowerCase(Locale.ROOT));
                if (!team.isEmpty() && !name.isEmpty()) cmd("pbx team join " + name + " " + team + " " + COLOURS[colour]);
                else if (!team.isEmpty()) cmd("pbx mass 1 " + spawnKit + " 2 " + team);
            }
            toast(spawnCount > 1 ? "Spawning " + spawnCount + " bots" : "Bot on its way");
        });
        button(g, px, by + 23, w, 15, "sword", "Commander's Baton", false, true, () -> cmd("pbx baton"));
        tip(px, by + 23, w, 15, "Right click bots to talk, sneak + right click to select, then click blocks or creatures to command them");
        button(g, px, by + 40, w, 15, "trophy", "Bot battle...", false, true, () -> go(Page.PRACTICE));
    }

    private void newLogo(String id) {
        ClientState.settings.put("clientLogos", id);
        cmd("pbx client new " + id);
    }

    private static int indexOf(List<String> l, String v) {
        for (int i = 0; i < l.size(); i++) if (l.get(i).equalsIgnoreCase(v)) return i;
        return -1;
    }

    private void colourButton(GuiGraphicsExtractor g, int x, int y) {
        var f = net.minecraft.world.scores.TeamColor.byName(COLOURS[colour]);
        Ui.pane(g, x, y, 18, 16, Math.min(Ui.R, 5), f == null ? TEXT : 0xFF000000 | f.rgb(), hovered(x, y, 18, 16) ? TEXT : Ui.LINE);
        tip(x, y, 18, 16, "Team colour: " + ClientState.pretty(COLOURS[colour]));
        region(x, y, 18, 16, () -> colour = (colour + 1) % COLOURS.length, () -> colour = Math.floorMod(colour - 1, COLOURS.length));
    }

    // ---------------------------------------------------------------- Orders

    private int row(GuiGraphicsExtractor g, String name, int x, int y, int w, int perRow, List<String> labels, List<Runnable> run) {
        section(g, name, x, y, w);
        y += 12;
        int bw = (w - (perRow - 1) * 3) / perRow;
        for (int i = 0; i < labels.size(); i++) button(g, x + i % perRow * (bw + 3), y + i / perRow * 19, bw, 16, labels.get(i), run.get(i));
        return y + (labels.size() + perRow - 1) / perRow * 19 + 5;
    }

    private void orders(GuiGraphicsExtractor g) {
        int y = cy, x = cx;
        List<String> sels = new ArrayList<>(List.of("all", "near", "look", "mass", "r.16", "r.48"));
        for (BotView b : ClientState.bots) if (!b.team.isEmpty() && !sels.contains("team." + b.team)) sels.add("team." + b.team);
        for (String k : ClientState.kits) for (BotView b : ClientState.bots) if (b.kit.equals(k)) {
            sels.add("kit." + k);
            break;
        }
        if (!sels.contains(squadSel)) squadSel = "all";
        panel(g, x, y, cw, 24);
        label(g, "Who", x + 8, y + 9, MUTED);
        cycler(g, x + 34, y + 4, 150, 16, says(squadSel), () -> squadSel = sels.get((sels.indexOf(squadSel) + 1) % sels.size()),
                () -> squadSel = sels.get(Math.floorMod(sels.indexOf(squadSel) - 1, sels.size())));
        label(g, fit("Everything below applies to them", cw - 200), x + 194, y + 9, MUTED);
        y += 30;
        String s = squadSel;
        int h = cy + ch - y, off = scrollStart(g, "orders", x, y, cw, h), top = y, w = cw - 8;
        y += off + 2;
        y = row(g, "Orders", x, y, w, 5, List.of("Follow me", "Hold here", "Guard here", "Protect me", "Bring", "Respawn", "Heal", "New skins", "Stand down", "Despawn"),
                List.of(c("order " + s + " follow"), c("order " + s + " hold"), c("guard " + s), c("bodyguard " + s), c("bring " + s), c("respawn-now " + s),
                        c("heal " + s), c("skin " + s + " random"), c("order " + s + " none"), c("despawn " + s)));
        List<String> l = new ArrayList<>();
        List<Runnable> r = new ArrayList<>();
        for (var f : org.altarsmp.pbx.ai.team.Formations.Shape.values()) {
            l.add(ClientState.pretty(f.id()));
            r.add(c("formation " + s + " " + f.id()));
        }
        y = row(g, "Formation while following", x, y, w, 6, l, r);
        l = new ArrayList<>();
        r = new ArrayList<>();
        for (String m : ClientState.modes) {
            l.add(ClientState.pretty(m));
            r.add(c("mode " + s + " " + m.toLowerCase(Locale.ROOT)));
        }
        y = row(g, "Attitude", x, y, w, Math.max(4, l.size()), l, r);
        l = new ArrayList<>();
        r = new ArrayList<>();
        for (String d : ClientState.difficulties) {
            l.add(ClientState.pretty(d));
            r.add(c("difficulty " + s + " " + d.toLowerCase(Locale.ROOT)));
        }
        y = row(g, "Difficulty", x, y, w, Math.max(4, l.size()), l, r);

        section(g, "Kit", x, y, w);
        y += 12;
        List<String> kits = ClientState.kits;
        int cols = Math.max(4, w / 92), kw = (w - (cols - 1) * 3) / cols;
        for (int i = 0; i < kits.size(); i++) {
            String k = kits.get(i);
            kitButton(g, x + i % cols * (kw + 3), y + i / cols * 21, kw, 18, k, false, () -> cmd("pbx kit apply " + s + " " + k));
        }
        y += (kits.size() + cols - 1) / cols * 21 + 5;
        section(g, "Client logo", x, y, w);
        y += 12;
        ClientBrand[] all = ClientBrand.values();
        int bw = (w - all.length * 3) / (all.length + 1);
        for (int i = 0; i <= all.length; i++) {
            ClientBrand b = i == all.length ? null : all[i];
            int bx = x + i * (bw + 3);
            button(g, bx, y, bw, 18, "", false, true, c("client " + s + " " + (b == null ? "random" : b.id())));
            if (b == null) Ui.icon(g, "dice", bx + bw / 2 - 5, y + 4, 10, TEXT);
            else logo(g, b, bx + bw / 2 - 6, y + 3, 12);
            tip(bx, y, bw, 18, b == null ? "A natural mix: most bots without a logo" : b.label);
        }
        y += 24;
        section(g, "Team", x, y, w);
        y += 12;
        place(g, teamBox, x, y, 110);
        colourButton(g, x + 114, y);
        String team = teamBox.getValue().trim();
        button(g, x + 136, y, 60, 16, "Join", false, !team.isEmpty(), c("team join " + s + " " + team + " " + COLOURS[colour]));
        button(g, x + 199, y, 60, 16, "Leave", c("team leave " + s));
        boolean arm = armed("clear");
        danger(g, x + w - 120, y, 120, 16, arm ? "Click again to confirm" : "Despawn ALL bots", arm, () -> {
            if (arm) cmd("pbx clear");
            else arm("clear");
        });
        y += 22;
        scrollEnd(g, y - off - top);
    }

    private static String says(String sel) {
        return switch (sel) {
            case "all" -> "Every bot";
            case "near" -> "Nearest bot";
            case "look" -> "The bot you look at";
            case "mass" -> "Mass-spawned bots";
            case "r.16" -> "Within 16 blocks";
            case "r.48" -> "Within 48 blocks";
            default -> sel.startsWith("team.") ? "Team " + sel.substring(5) : sel.startsWith("kit.") ? "Kit " + sel.substring(4) : sel;
        };
    }

    private Runnable c(String command) {
        return () -> cmd("pbx " + command);
    }

    // ---------------------------------------------------------------- Settings

    /** key, label, hint, group, and for numbers min / max / step, for lists the choices. */
    private record Opt(int group, String key, String label, String hint, int min, int max, String... choices) {
        static Opt sw(int g, String key, String label, String hint) {
            return new Opt(g, key, label, hint, 0, 0);
        }

        static Opt num(int g, String key, String label, String hint, int min, int max) {
            return new Opt(g, key, label, hint, min, max);
        }

        static Opt pick(int g, String key, String label, String hint, String... choices) {
            return new Opt(g, key, label, hint, 0, 0, choices);
        }
    }

    private static final String[] GROUPS = {"Fighting", "Behaviour", "Chat & looks", "Spawning", "Performance"};
    private static final List<Opt> OPTIONS = List.of(
            Opt.sw(0, "relentless", "Never give up a fight", "Bots hunt the same enemy until one of them is dead, wherever it goes"),
            Opt.sw(0, "packTactics", "Pack tactics", "Bots after the same player split up: one in front, others flank and cut off the way out"),
            Opt.sw(0, "botsFightPlayers", "Fight players", "Hostile bots attack players"),
            Opt.sw(0, "botsFightBots", "Fight other bots", "Hostile bots on different teams attack each other"),
            Opt.sw(0, "botsFightMobs", "Fight mobs", "Bots attack hostile mobs nearby"),
            Opt.sw(0, "ignoreCreative", "Leave creative players alone", "Creative and spectator players are not attacked"),
            Opt.num(0, "pursuitRange", "Chase distance", "How many blocks a bot follows its enemy", 16, 256),
            Opt.num(0, "sightRange", "Sight", "How far hostile bots notice enemies, in blocks", 8, 128),
            Opt.num(0, "maxMeleeAttackers", "Attackers at once", "The rest hold a ring round the target and wait for an opening. 0 = everyone at once", 0, 20),
            Opt.num(0, "retreatHealth", "Pull back below", "Health at which a bot that can heal backs off for a moment. 0 = never", 0, 18),
            Opt.sw(1, "botsTeamwork", "Squad teamwork", "Focus fire, surrounding, helping hurt team-mates, sharing gear"),
            Opt.sw(1, "botsRoam", "Roam around", "With nothing to do, bots stroll about, chop wood and mine a little"),
            Opt.num(1, "roamRadius", "Roaming distance", "How far from home a roaming bot goes", 4, 128),
            Opt.sw(1, "botsLifeSkills", "Survival skills", "Bots loot, craft, cook and gather between fights"),
            Opt.sw(1, "botsBreakBlocks", "Break blocks", "Bots may mine through walls to reach someone or somewhere"),
            Opt.sw(1, "autoRestock", "Refill kits", "Bots get their kit back once they have been out of a fight for ten seconds"),
            Opt.sw(1, "followTeleport", "Followers catch up", "Bots following you teleport when far behind, portals included"),
            Opt.sw(1, "botFallDamage", "Fall damage", "Needed for honest mace and elytra fights"),
            Opt.sw(1, "dropsOnDeath", "Drop loot", "Bots drop their inventory on death"),
            Opt.sw(2, "chatter", "Bots talk in chat", "Off: not a word from any bot. No kill messages, no team calls, no mission calls"),
            Opt.pick(2, "missionCallouts", "Mission calls go to", "Who sees what teams on missions report", "ops", "team", "off"),
            Opt.sw(2, "joinMessages", "Join messages", "Show the usual join message for bots"),
            Opt.sw(2, "quitMessages", "Leave messages", "Show the usual leave message for bots"),
            Opt.pick(2, "clientLogos", "Client logo on new bots", "Random leaves most bots without one; anything else is for every new bot", "random", "none", "lunar", "essential", "dawn", "oneclient", "norisk"),
            Opt.num(2, "clientLogoChance", "Bots with a logo", "With Random: how many new bots in 100 show a client logo", 0, 100),
            Opt.sw(2, "fakePing", "Believable ping", "Bots show a normal ping in the tab list instead of 0"),
            Opt.sw(2, "randomSkins", "Real player skins", "New random bots get a random real player's skin"),
            Opt.sw(2, "randomBotsUseSkinOwnerName", "...and their name", "Random bots also borrow the name that belongs to the skin"),
            Opt.num(3, "maxBots", "Most bots at once", "Raise it if your machine can take it", 1, 1000),
            Opt.num(3, "respawnSeconds", "Respawn after", "Seconds", 0, 120),
            Opt.pick(3, "defaultDifficulty", "Usual difficulty", "For bots spawned without one", "EASY", "NORMAL", "HARD", "ELITE", "INSANE"),
            Opt.pick(3, "massMode", "Mass-spawned bots are", "Neutral ones only fight back", "NEUTRAL", "HOSTILE", "PEACEFUL"),
            Opt.sw(3, "massDespawnOnDeath", "Mass bots die for good", "They are removed when they die instead of respawning"),
            Opt.num(3, "massLifetimeMinutes", "Mass bots leave after", "Minutes. 0 = never", 0, 240),
            Opt.sw(4, "autoPerformance", "Ease off when it lags", "Above 42 ms a tick, bots nobody is looking at do less, step by step, until it is smooth again"),
            Opt.sw(4, "botsWakeMobs", "Bots attract mobs", "Off: only real players make mobs spawn, which saves a lot with many bots"),
            Opt.num(4, "botDropSeconds", "Clear bot loot after", "Seconds until items of dead bots vanish. 0 = five minutes, like all items", 0, 300),
            Opt.num(4, "farThinkDistance", "Think less beyond", "Fighting bots with no real player this close think every other tick. 0 = off", 0, 512),
            Opt.num(4, "dormantDistance", "Doze beyond", "Idle bots with no real player this close think four times less often", 16, 512),
            Opt.num(4, "pathSearchesPerTick", "Path searches per tick", "Shared by all bots; the rest wait a tick", 1, 40),
            Opt.num(4, "botViewDistance", "Bot view distance", "Chunks each bot keeps loaded around itself", 2, 12));

    private String setting;
    private int settingTo;

    private void set(String key, String value) {
        ClientState.settings.put(key, value);
        cmd("pbx config " + key + " " + value);
    }

    private void settings(GuiGraphicsExtractor g) {
        String find = searchBox.getValue().trim().toLowerCase(Locale.ROOT);
        int y = tabs(g, "settings", cx, cy, cw, GROUPS, null, find.isEmpty() ? settingsTab : -1, i -> {
            settingsTab = i;
            searchBox.setValue("");
            scrollTop("settings");
        });
        if (find.isEmpty() && settingsTab == 4) {
            int half = (cw - 14) / 2;
            performance(g, cx, y, half, 92, true);
            // These two are about drawing, so they belong to this computer and not to the server.
            Prefs p = Prefs.get();
            int sx = cx + half + 14;
            section(g, "On your screen", sx, y, half);
            slider(g, sx, y + 15, half, "Simple bots beyond", p.simpleBots == 0 ? "never" : p.simpleBots + " blocks", p.simpleBots / 192.0, v -> p.simpleBots = (int) Math.round(v * 24) * 8);
            tip(sx, y + 13, half, 20, "Further away, bots are drawn without armour, held items and the outer skin layer");
            slider(g, sx, y + 41, half, "Hide bots beyond", p.hideBots == 0 ? "never" : p.hideBots + " blocks", p.hideBots / 256.0, v -> p.hideBots = (int) Math.round(v * 16) * 16);
            tip(sx, y + 39, half, 20, "Not drawn at all past this distance. They still fight");
            y += 100;
        }
        List<Opt> list = new ArrayList<>();
        for (Opt o : OPTIONS) {
            if (!ClientState.settings.containsKey(o.key)) continue;
            if (find.isEmpty() ? o.group == settingsTab : (o.label + " " + o.hint).toLowerCase(Locale.ROOT).contains(find)) list.add(o);
        }
        int h = cy + ch - y - 22, off = scrollStart(g, "settings", cx, y, cw, h);
        int cols = cw > 430 ? 2 : 1, w = (cw - 8 - (cols - 1) * 6) / cols, rh = 32;
        for (int i = 0; i < list.size(); i++) {
            Opt o = list.get(i);
            int x = cx + i % cols * (w + 6), ry = y + off + 1 + i / cols * (rh + 5);
            option(g, o, x, ry, w, rh);
        }
        if (list.isEmpty()) label(g, ClientState.received ? "No setting matches." : "Waiting for the server...", cx, y + 6, MUTED);
        scrollEnd(g, (list.size() + cols - 1) / cols * (rh + 5) + 2);
        int by = cy + ch - 16, bw = 92;
        button(g, cx, by, bw, 16, "save", "Save now", false, true, () -> cmd("pbx save"));
        button(g, cx + bw + 4, by, bw, 16, "refresh", "Reload files", false, true, () -> cmd("pbx reload"));
        button(g, cx + 2 * (bw + 4), by, bw, 16, "appearance", "Appearance", false, true, () -> go(Page.THEMES));
        label(g, fit("Also: /pbx config <key> <value>", cw - 3 * (bw + 4) - 6), cx + 3 * (bw + 4) + 4, by + 5, MUTED);
    }

    private void option(GuiGraphicsExtractor g, Opt o, int x, int y, int w, int h) {
        String v = ClientState.settings.get(o.key);
        boolean hov = hovered(x, y, w, h);
        float lit = glow("o" + o.key, hov);
        Ui.pane(g, x, y, w, h, Ui.R, Theme.mix(Ui.CARD, Ui.HOVER, lit), Theme.mix(Ui.LINE, Ui.ACCENT, lit * 0.6f));
        tip(x, y, w, h, o.hint);
        if (o.choices.length > 0) {
            int bw = Math.min(118, w / 2 - 6), i = Math.max(0, indexOf(List.of(o.choices), v));
            label(g, fit(o.label, w - bw - 18), x + 8, y + h / 2 - 9, TEXT);
            label(g, fit(o.hint, w - bw - 18), x + 8, y + h / 2 + 2, MUTED);
            cycler(g, x + w - bw - 7, y + (h - 16) / 2, bw, 16, ClientState.pretty(o.choices[i]), () -> set(o.key, o.choices[(i + 1) % o.choices.length]),
                    () -> set(o.key, o.choices[Math.floorMod(i - 1, o.choices.length)]));
        } else if (o.max > 0) {
            int now = o.key.equals(setting) ? settingTo : parse(v);
            int bw = Math.min(130, w / 2 - 6);
            label(g, fit(o.label, w - bw - 18), x + 8, y + h / 2 - 9, TEXT);
            label(g, fit(o.hint, w - bw - 18), x + 8, y + h / 2 + 2, MUTED);
            // Wide ranges are finer at the low end, where most people want to be.
            double k = o.max > 200 ? 2 : 1, frac = Math.pow(Math.max(0, now - o.min) / (double) (o.max - o.min), 1 / k);
            slider(g, x + w - bw - 8, y + 8, bw, "", String.valueOf(now), frac, f -> {
                setting = o.key;
                settingTo = o.min + (int) Math.round(Math.pow(f, k) * (o.max - o.min));
                ClientState.settings.put(o.key, String.valueOf(settingTo));
            });
        } else {
            boolean on = Boolean.parseBoolean(v);
            label(g, fit(o.label, w - 42), x + 8, y + h / 2 - 9, TEXT);
            label(g, fit(o.hint, w - 42), x + 8, y + h / 2 + 2, MUTED);
            track(g, x + w - 28, y + h / 2 - 5, anim("opt" + o.key, on ? 1 : 0, 14));
            region(x, y, w, h, () -> set(o.key, String.valueOf(!on)));
        }
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
