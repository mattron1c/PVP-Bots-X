package org.altarsmp.pbx.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.altarsmp.pbx.client.ClientState.BotView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The bot control centre: a custom-textured, tabbed menu replacing the old
 * chest-GUI HUD. Every action is an ordinary /pbx command.
 */
public final class ControlCenterScreen extends PbxScreen {

    private enum Tab { BOTS, SPAWN, SQUAD, SETTINGS }

    private enum Sub { OVERVIEW, STYLES, SKIN }

    private static Tab tab = Tab.BOTS;
    private static Sub sub = Sub.OVERVIEW;
    private static String selected;
    private static String spawnKit = "mace", spawnDiff = "hard", squadSel = "all";
    private static int spawnCount = 1, spawnRadius = 8, colour = 0;
    private static final String[] COLOURS = {"red", "blue", "green", "yellow", "aqua", "light_purple", "gold", "white", "dark_red", "dark_blue"};

    private int scroll;
    private int x0, y0, w, h;
    private EditBox nameBox, skinBox, teamBox;
    private String confirm = "";
    private long confirmAt;

    public ControlCenterScreen(String botId) {
        super(Component.literal("PVPBOTSX Control Center"));
        if (botId != null && !botId.isEmpty()) {
            selected = botId;
            tab = Tab.BOTS;
        }
    }

    @Override
    protected void init() {
        w = Math.min(460, width - 12);
        h = Math.min(270, height - 12);
        x0 = (width - w) / 2;
        y0 = (height - h) / 2;
        String n = nameBox == null ? "" : nameBox.getValue();
        String s = skinBox == null ? "" : skinBox.getValue();
        String t = teamBox == null ? "" : teamBox.getValue();
        nameBox = addRenderableWidget(new EditBox(font, 0, 0, 120, 16, Component.literal("Name")));
        nameBox.setMaxLength(16);
        nameBox.setHint(Component.literal("blank = random").withStyle(ChatFormatting.DARK_GRAY));
        nameBox.setValue(n);
        skinBox = addRenderableWidget(new EditBox(font, 0, 0, 180, 16, Component.literal("Skin")));
        skinBox.setMaxLength(40);
        skinBox.setHint(Component.literal("player name or UUID").withStyle(ChatFormatting.DARK_GRAY));
        skinBox.setValue(s);
        teamBox = addRenderableWidget(new EditBox(font, 0, 0, 90, 16, Component.literal("Team")));
        teamBox.setMaxLength(16);
        teamBox.setHint(Component.literal("team name").withStyle(ChatFormatting.DARK_GRAY));
        teamBox.setValue(t);
        PbxClient.request();
    }

    private void place(EditBox box, boolean visible, int x, int y, int width) {
        box.setVisible(visible);
        box.active = visible;
        if (!visible) {
            if (box.isFocused()) box.setFocused(false);
            if (getFocused() == box) setFocused(null);
            return;
        }
        shown.add(box);
        box.setPosition(x, y);
        box.setWidth(width);
    }

    @Override
    protected void draw(GuiGraphics g, int mx, int my, float pt) {
        renderTransparentBackground(g);
        sprite(g, "panel", x0, y0, w, h);
        sprite(g, "crest", x0 + 8, y0 + 6, 22, 22);
        label(g, "PVPBOTSX", x0 + 34, y0 + 8, GOLD);
        label(g, "Control Center", x0 + 34 + font.width("PVPBOTSX "), y0 + 8, TEXT);
        String info = ClientState.received
                ? ClientState.bots.size() + "/" + ClientState.max + " bots • " + ClientState.pool + " random skins ready"
                : "Waiting for server... (needs PVPBOTSX on the server and op)";
        label(g, info, x0 + 34, y0 + 18, MUTED);
        button(g, x0 + w - 22, y0 + 7, 14, 14, "x", false, true, this::onClose);
        button(g, x0 + w - 92, y0 + 7, 66, 14, "Team menu", () -> minecraft.setScreen(new TeamScreen()));

        int tx = x0 + 8;
        for (Tab t : Tab.values()) {
            String name = ClientState.pretty(t.name());
            int tw = font.width(name) + 22;
            boolean act = t == tab;
            sprite(g, act ? "tab_active" : "tab", tx, y0 + 32, tw, 18);
            g.drawString(font, name, tx + 11, y0 + 37, act ? GOLD : hovered(tx, y0 + 32, tw, 18) ? TEXT : MUTED, true);
            final Tab target = t;
            region(tx, y0 + 32, tw, 18, () -> { tab = target; scroll = 0; });
            tx += tw + 2;
        }
        int cx = x0 + 8, cy = y0 + 52, cw = w - 16, ch = h - 60;
        sprite(g, "panel_inner", cx, cy, cw, ch);

        shown.clear();
        if (tab == Tab.SPAWN) place(nameBox, true, cx + 52, cy + 8, 120);

        switch (tab) {
            case BOTS -> bots(g, cx, cy, cw, ch);
            case SPAWN -> spawn(g, cx, cy, cw, ch);
            case SQUAD -> squad(g, cx, cy, cw, ch);
            case SETTINGS -> settings(g, cx, cy, cw, ch);
        }
        // Boxes not placed this frame are hidden (never hide-then-show: that drops keyboard focus).
        for (EditBox box : new EditBox[]{nameBox, teamBox, skinBox}) if (!shown.contains(box)) place(box, false, 0, 0, 0);
    }

    private final java.util.Set<EditBox> shown = new java.util.HashSet<>();

    // ---------------------------------------------------------------- Bots tab

    private void bots(GuiGraphics g, int cx, int cy, int cw, int ch) {
        int lw = 124;
        List<BotView> list = ClientState.bots;
        int rowH = 22, visible = (ch - 8) / rowH;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() - visible)));
        g.enableScissor(cx + 2, cy + 2, cx + lw, cy + ch - 2);
        for (int i = 0; i < visible + 1 && i + scroll < list.size(); i++) {
            BotView b = list.get(i + scroll);
            int ry = cy + 4 + i * rowH;
            boolean sel = b.id.equals(selected);
            boolean hov = hovered(cx + 4, ry, lw - 6, rowH - 2);
            if (sel) sprite(g, "button_active", cx + 4, ry, lw - 6, rowH - 2);
            else if (hov) sprite(g, "button_hover", cx + 4, ry, lw - 6, rowH - 2);
            sprite(g, !b.alive ? "pip_dead" : b.target.isEmpty() ? "pip_alive" : "pip_busy", cx + 8, ry + 4, 7, 7);
            g.drawString(font, fit(b.name, lw - 30), cx + 18, ry + 3, sel ? 0xFFFFFFFF : TEXT, true);
            g.drawString(font, fit(b.kit + " • " + b.difficulty.toLowerCase(Locale.ROOT), lw - 30), cx + 18, ry + 11, MUTED, false);
            if (b.alive && b.max > 0) {
                int fw = (int) ((lw - 34) * Math.min(1, b.hp / b.max));
                g.fill(cx + 18, ry + 19, cx + 18 + fw, ry + 20, 0xFFE0434F);
            }
            final String id = b.id;
            region(cx + 4, ry, lw - 6, rowH - 2, () -> selected = id);
        }
        g.disableScissor();
        if (list.isEmpty()) {
            wrapped(g, "No bots yet. Head to the Spawn tab, or use a Bot Summoner.", cx + 8, cy + 10, lw - 14, MUTED);
        }
        if (list.size() > visible) {
            int track = ch - 8;
            int thumb = Math.max(12, track * visible / list.size());
            int ty = cy + 4 + (track - thumb) * scroll / Math.max(1, list.size() - visible);
            g.fill(cx + lw - 2, cy + 4, cx + lw, cy + 4 + track, 0x40000000);
            g.fill(cx + lw - 2, ty, cx + lw, ty + thumb, 0xFFC9A04E);
        }

        int dx = cx + lw + 6, dy = cy + 4, dw = cw - lw - 10;
        BotView b = ClientState.byId(selected);
        if (b == null) {
            centered(g, "Select a bot", dx + dw / 2, cy + ch / 2 - 10, MUTED);
            button(g, dx + dw / 2 - 50, cy + ch / 2 + 4, 100, 18, "Spawn one", () -> tab = Tab.SPAWN);
            return;
        }
        int sx = dx;
        for (Sub s : Sub.values()) {
            String name = s == Sub.STYLES ? "Combat Style" : ClientState.pretty(s.name());
            int sw = font.width(name) + 14;
            final Sub target = s;
            button(g, sx, dy, sw, 14, name, s == sub, true, () -> sub = target);
            sx += sw + 2;
        }
        button(g, dx + dw - 46, dy, 46, 14, "Talk", () -> cmd("pbx dialog " + b.name));
        dy += 18;
        switch (sub) {
            case OVERVIEW -> overview(g, b, dx, dy, dw);
            case STYLES -> styles(g, b, dx, dy, dw);
            case SKIN -> skin(g, b, dx, dy, dw);
        }
    }

    private Player entity(BotView b) {
        if (minecraft == null || minecraft.level == null || b.uuid == null) return null;
        return minecraft.level.getPlayerByUUID(b.uuid);
    }

    private void overview(GuiGraphics g, BotView b, int dx, int dy, int dw) {
        int pw = 56, ph = 78;
        sprite(g, "portrait", dx, dy, pw, ph);
        Player e = entity(b);
        if (e != null) {
            InventoryScreen.renderEntityInInventoryFollowsMouse(g, dx + 3, dy + 3, dx + pw - 3, dy + ph - 3, 30, 0.0625f, mouseX, mouseY, e);
        } else {
            centered(g, b.alive ? "far away" : "dead", dx + pw / 2, dy + ph / 2 - 4, MUTED);
        }
        int px = dx + pw + 6, tw = dw - pw - 6;
        sprite(g, "nameplate", px, dy, Math.min(tw, font.width(b.name) + 14), 13);
        label(g, b.name, px + 7, dy + 3, 0xFFFFFFFF);
        String state = !b.alive ? "Dead" + (b.respawn ? " - respawning" : "")
                : !b.target.isEmpty() ? "Fighting " + b.target : ClientState.pretty(b.state);
        label(g, fit(state, tw), px, dy + 17, b.target.isEmpty() ? TEXT : RED);
        label(g, fit("Order: " + b.order, tw), px, dy + 27, MUTED);
        label(g, fit("Holding: " + (b.held.isEmpty() ? "-" : b.held), tw), px, dy + 37, MUTED);
        bar(g, px, dy + 48, Math.min(tw, 150), 7, b.max <= 0 ? 0 : b.hp / b.max, "bar_hp");
        label(g, String.format("%.1f/%.0f", b.hp + b.absorb, b.max), px + Math.min(tw, 150) + 4, dy + 47, TEXT);
        label(g, fit(String.format("K %d  D %d  Streak %d  Crits %d  Smashes %d  Best %.1f", b.kills, b.deaths, b.streak,
                b.crits, b.smashes, b.bestSmash), tw), px, dy + 59, GOLD);
        if (!b.team.isEmpty()) label(g, fit("Team " + b.team, tw), px, dy + 69, BLUE);

        int y = dy + ph + 6;
        int bw = (dw - 4) / 3;
        cycler(g, dx, y, bw, 16, ClientState.pretty(b.mode), () -> cycleMode(b, 1), () -> cycleMode(b, -1));
        tip(dx, y, bw, 16, "Mode - left click next, right click previous");
        cycler(g, dx + bw + 2, y, bw, 16, ClientState.pretty(b.difficulty), () -> cycleDiff(b, 1), () -> cycleDiff(b, -1));
        tip(dx + bw + 2, y, bw, 16, "Difficulty: reaction time, aim, combos, shield & totem skill");
        cycler(g, dx + 2 * (bw + 2), y, bw, 16, "Kit: " + b.kit, () -> cycleKit(b, 1), () -> cycleKit(b, -1));
        tip(dx + 2 * (bw + 2), y, bw, 16, "Re-gear with a kit (applies immediately)");
        y += 19;
        button(g, dx, y, 16, 16, "-", () -> cmd("pbx range " + b.name + " " + String.format(Locale.ROOT, "%.1f", Math.max(1, b.range - 0.25))));
        label(g, String.format("Reach %.2f", b.range), dx + 20, y + 4, TEXT);
        button(g, dx + 76, y, 16, 16, "+", () -> cmd("pbx range " + b.name + " " + String.format(Locale.ROOT, "%.1f", Math.min(6, b.range + 0.25))));
        int tx = dx + 98, tw2 = (dw - 98) / 3;
        toggle(g, tx, y + 2, tw2, "Respawn", b.respawn, () -> cmd("pbx respawn " + b.name + " " + !b.respawn));
        toggle(g, tx + tw2, y + 2, tw2, "Persist", b.persistent, () -> cmd("pbx persist " + b.name + " " + !b.persistent));
        toggle(g, tx + 2 * tw2, y + 2, tw2, "Chatter", b.chatter, () -> cmd("pbx chatter " + b.name + " " + !b.chatter));
        y += 19;
        int ow = (dw - 10) / 6;
        String n = b.name;
        button(g, dx, y, ow, 16, "Follow", () -> cmd("pbx order " + n + " follow"));
        button(g, dx + (ow + 2), y, ow, 16, "Hold", () -> cmd("pbx order " + n + " hold"));
        button(g, dx + 2 * (ow + 2), y, ow, 16, "Bring", () -> cmd("pbx bring " + n));
        button(g, dx + 3 * (ow + 2), y, ow, 16, "Go to", () -> cmd("pbx tp " + n));
        button(g, dx + 4 * (ow + 2), y, ow, 16, "Duel me", () -> cmd("pbx duel " + n));
        button(g, dx + 5 * (ow + 2), y, ow, 16, "Stop", () -> cmd("pbx order " + n + " none"));
        y += 19;
        int hw = (dw - 4) / 3;
        button(g, dx, y, hw, 16, "Respawn now", () -> cmd("pbx respawn-now " + n));
        button(g, dx + hw + 2, y, hw, 16, "Guard here", () -> cmd("pbx guard " + n));
        boolean armed = confirm.equals("despawn:" + n) && System.currentTimeMillis() - confirmAt < 3000;
        button(g, dx + 2 * (hw + 2), y, hw, 16, armed ? "Click again!" : "Despawn", armed, true, () -> {
            if (armed) {
                cmd("pbx despawn " + n);
                selected = null;
                confirm = "";
            } else {
                confirm = "despawn:" + n;
                confirmAt = System.currentTimeMillis();
            }
        });
    }

    private void styles(GuiGraphics g, BotView b, int dx, int dy, int dw) {
        List<ClientState.StyleInfo> list = ClientState.styles;
        int cols = list.size() > 42 ? 4 : 3, colW = dw / cols;
        for (int i = 0; i < list.size(); i++) {
            ClientState.StyleInfo s = list.get(i);
            int x = dx + (i % cols) * colW, y = dy + (i / cols) * 12;
            boolean on = b.styles.contains(s.id());
            toggle(g, x, y, colW - 2, s.label(), on, () -> cmd("pbx style " + b.name + " " + s.id().toLowerCase(Locale.ROOT) + " " + !on));
            tip(x, y, colW - 2, 12, s.desc());
        }
        int y = dy + ((list.size() + cols - 1) / cols) * 12 + 4;
        label(g, "Changes apply instantly. Right-click a bot with the Baton to talk.", dx, y, MUTED);
    }

    private void skin(GuiGraphics g, BotView b, int dx, int dy, int dw) {
        Player e = entity(b);
        sprite(g, "portrait", dx, dy, 70, 96);
        if (e != null) InventoryScreen.renderEntityInInventoryFollowsMouse(g, dx + 3, dy + 3, dx + 67, dy + 93, 38, 0.0625f, mouseX, mouseY, e);
        int px = dx + 78, tw = dw - 78;
        label(g, "Current skin", px, dy, MUTED);
        label(g, fit(b.skin, tw), px, dy + 10, GOLD);
        label(g, "Copy any Minecraft player's skin:", px, dy + 26, TEXT);
        place(skinBox, true, px, dy + 38, Math.min(180, tw));
        int bw = (tw - 4) / 3;
        String v = skinBox.getValue().trim();
        boolean has = !v.isEmpty();
        button(g, px, dy + 58, bw, 16, "By name", false, has, () -> cmd("pbx skin " + b.name + " name " + v));
        button(g, px + bw + 2, dy + 58, bw, 16, "By UUID", false, has, () -> cmd("pbx skin " + b.name + " uuid " + v));
        button(g, px + 2 * (bw + 2), dy + 58, bw, 16, "Default", () -> cmd("pbx skin " + b.name + " default"));
        button(g, px, dy + 78, tw, 16, "✨ Random real player skin", () -> cmd("pbx skin " + b.name + " random"));
        wrapped(g, "Random skins come from real Minecraft accounts (Mojang API), not just players on this server. "
                + "The pool refills in the background.", dx, dy + 102, dw, MUTED);
    }

    private void cycleMode(BotView b, int dir) {
        List<String> m = ClientState.modes;
        if (m.isEmpty()) return;
        int i = Math.floorMod(m.indexOf(b.mode) + dir, m.size());
        cmd("pbx mode " + b.name + " " + m.get(i).toLowerCase(Locale.ROOT));
    }

    private void cycleDiff(BotView b, int dir) {
        List<String> m = ClientState.difficulties;
        if (m.isEmpty()) return;
        int i = Math.floorMod(m.indexOf(b.difficulty) + dir, m.size());
        cmd("pbx difficulty " + b.name + " " + m.get(i).toLowerCase(Locale.ROOT));
    }

    private void cycleKit(BotView b, int dir) {
        List<String> k = ClientState.kits;
        if (k.isEmpty()) return;
        int i = Math.floorMod(k.indexOf(b.kit) + dir, k.size());
        cmd("pbx kit apply " + b.name + " " + k.get(i));
    }

    // ---------------------------------------------------------------- Spawn tab

    private void spawn(GuiGraphics g, int cx, int cy, int cw, int ch) {
        int x = cx + 8, y = cy + 8;
        label(g, "Name", x, y + 4, TEXT);
        label(g, "Team", x + 184, y + 4, TEXT);
        place(teamBox, true, x + 214, y, 90);
        y += 22;
        label(g, "Kit", x, y, GOLD);
        y += 11;
        List<String> kits = ClientState.kits;
        int cols = 6, kw = (cw - 16 - (cols - 1) * 2) / cols;
        for (int i = 0; i < kits.size(); i++) {
            String k = kits.get(i);
            button(g, x + (i % cols) * (kw + 2), y + (i / cols) * 18, kw, 16, k, k.equals(spawnKit), true, () -> spawnKit = k);
        }
        y += ((kits.size() + cols - 1) / cols) * 18 + 4;
        label(g, "Difficulty", x, y, GOLD);
        y += 11;
        List<String> diffs = ClientState.difficulties;
        int dw = (cw - 16 - Math.max(0, diffs.size() - 1) * 2) / Math.max(1, diffs.size());
        for (int i = 0; i < diffs.size(); i++) {
            String d = diffs.get(i).toLowerCase(Locale.ROOT);
            button(g, x + i * (dw + 2), y, dw, 16, ClientState.pretty(d), d.equals(spawnDiff), true, () -> spawnDiff = d);
        }
        y += 22;
        label(g, "Count", x, y + 4, TEXT);
        button(g, x + 36, y, 16, 16, "-", () -> spawnCount = Math.max(1, spawnCount - (net.minecraft.client.Minecraft.getInstance().hasShiftDown() ? 5 : 1)));
        centered(g, String.valueOf(spawnCount), x + 66, y + 4, GOLD);
        button(g, x + 80, y, 16, 16, "+", () -> spawnCount = Math.min(100, spawnCount + (net.minecraft.client.Minecraft.getInstance().hasShiftDown() ? 5 : 1)));
        label(g, "Spread", x + 110, y + 4, TEXT);
        button(g, x + 148, y, 16, 16, "-", () -> spawnRadius = Math.max(1, spawnRadius - 2));
        centered(g, String.valueOf(spawnRadius), x + 178, y + 4, GOLD);
        button(g, x + 192, y, 16, 16, "+", () -> spawnRadius = Math.min(64, spawnRadius + 2));
        label(g, spawnCount > 1 ? "(mass spawn uses random names & skins)" : "", x + 216, y + 4, MUTED);
        y += 24;
        String name = nameBox.getValue().trim();
        String team = teamBox.getValue().trim();
        button(g, x, y, 150, 20, spawnCount > 1 ? "⚔ Spawn " + spawnCount + " bots" : "⚔ Spawn bot", true, true, () -> {
            if (spawnCount > 1) {
                cmd("pbx mass " + spawnCount + " " + spawnKit + " " + spawnRadius + (team.isEmpty() ? "" : " " + team));
            } else {
                String n = name.isEmpty() ? "random" : name;
                cmd("pbx spawn " + n + " " + spawnKit + " " + spawnDiff);
                if (!team.isEmpty() && !name.isEmpty()) cmd("pbx team join " + name + " " + team + " " + COLOURS[colour]);
            }
        });
        button(g, x + 156, y, 110, 20, "Commander's Baton", () -> cmd("pbx baton"));
        tip(x + 156, y, 110, 20, "Right-click bots to talk, sneak-right-click to select, then click blocks/creatures to command them.");
        button(g, x + 272, y, 80, 20, "Kit menu", () -> cmd("pbx kits"));
        tip(x + 272, y, 80, 20, "Save, edit, preview and hand out kits - to you, nearby bots, a team or a % of bots.");
        label(g, "Tip: Bot Summoners (creative tab) spawn a random-skin bot where you click.", x, y + 26, MUTED);
    }

    // ---------------------------------------------------------------- Squad tab

    private void squad(GuiGraphics g, int cx, int cy, int cw, int ch) {
        int x = cx + 8, y = cy + 8;
        label(g, "Applies to", x, y + 4, TEXT);
        List<String> sels = new ArrayList<>(List.of("all", "near", "look", "r.16", "r.48"));
        for (BotView b : ClientState.bots) if (!b.team.isEmpty() && !sels.contains("team." + b.team)) sels.add("team." + b.team);
        for (String k : ClientState.kits) if (ClientState.bots.stream().anyMatch(b -> b.kit.equals(k))) sels.add("kit." + k);
        if (!sels.contains(squadSel)) squadSel = "all";
        cycler(g, x + 60, y, 130, 16, squadSel, () -> squadSel = sels.get(Math.floorMod(sels.indexOf(squadSel) + 1, sels.size())),
                () -> squadSel = sels.get(Math.floorMod(sels.indexOf(squadSel) - 1, sels.size())));
        tip(x + 60, y, 130, 16, "all - every bot, near - within 32 blocks, look - the bot you look at, r.N - radius, team.X, kit.X");
        y += 22;
        String s = squadSel;
        int bw = (cw - 16 - 6 * 2) / 7;
        String[][] orders = {{"Follow me", "order " + s + " follow"}, {"Hold here", "order " + s + " hold"},
                {"Stop", "order " + s + " none"}, {"Bring", "bring " + s}, {"Guard", "guard " + s},
                {"Respawn", "respawn-now " + s}, {"New skins", "skin " + s + " random"}};
        for (int i = 0; i < orders.length; i++) {
            String c = orders[i][1];
            button(g, x + i * (bw + 2), y, bw, 16, orders[i][0], () -> cmd("pbx " + c));
        }
        y += 22;
        label(g, "Mode", x, y + 4, GOLD);
        List<String> modes = ClientState.modes;
        int mw = (cw - 60 - Math.max(0, modes.size() - 1) * 2) / Math.max(1, modes.size());
        for (int i = 0; i < modes.size(); i++) {
            String m = modes.get(i).toLowerCase(Locale.ROOT);
            button(g, x + 50 + i * (mw + 2), y, mw, 16, ClientState.pretty(m), () -> cmd("pbx mode " + s + " " + m));
        }
        y += 20;
        label(g, "Skill", x, y + 4, GOLD);
        List<String> diffs = ClientState.difficulties;
        int dw = (cw - 60 - Math.max(0, diffs.size() - 1) * 2) / Math.max(1, diffs.size());
        for (int i = 0; i < diffs.size(); i++) {
            String d = diffs.get(i).toLowerCase(Locale.ROOT);
            button(g, x + 50 + i * (dw + 2), y, dw, 16, ClientState.pretty(d), () -> cmd("pbx difficulty " + s + " " + d));
        }
        y += 20;
        label(g, "Kit", x, y + 4, GOLD);
        List<String> kits = ClientState.kits;
        int cols = 8, kw = (cw - 60 - (cols - 1) * 2) / cols;
        for (int i = 0; i < kits.size(); i++) {
            String k = kits.get(i);
            button(g, x + 50 + (i % cols) * (kw + 2), y + (i / cols) * 18, kw, 16, k, () -> cmd("pbx kit apply " + s + " " + k));
        }
        y += ((kits.size() + cols - 1) / cols) * 18 + 4;
        label(g, "Team", x, y + 4, GOLD);
        place(teamBox, true, x + 50, y, 90);
        cycler(g, x + 144, y, 96, 16, COLOURS[colour], () -> colour = (colour + 1) % COLOURS.length,
                () -> colour = Math.floorMod(colour - 1, COLOURS.length));
        String team = teamBox.getValue().trim();
        button(g, x + 244, y, 50, 16, "Join", false, !team.isEmpty(), () -> cmd("pbx team join " + s + " " + team + " " + COLOURS[colour]));
        button(g, x + 296, y, 50, 16, "Leave", () -> cmd("pbx team leave " + s));
        y += 22;
        boolean armed = confirm.equals("clear") && System.currentTimeMillis() - confirmAt < 3000;
        button(g, x, y, 140, 16, armed ? "Click again to confirm" : "Despawn ALL bots", armed, true, () -> {
            if (armed) {
                cmd("pbx clear");
                confirm = "";
            } else {
                confirm = "clear";
                confirmAt = System.currentTimeMillis();
            }
        });
        button(g, x + 144, y, 100, 16, "Despawn selection", () -> cmd("pbx despawn " + s));
    }

    // ---------------------------------------------------------------- Settings tab

    private static final String[][] CONFIG_LABELS = {
            {"joinMessages", "Join/leave messages", "Show vanilla join and leave messages for bots"},
            {"botFallDamage", "Bots take fall damage", "Real fall damage - needed for honest mace and elytra fights"},
            {"botsFightBots", "Bots fight other bots", "Hostile bots on different teams attack each other"},
            {"botsFightPlayers", "Bots fight players", "Hostile bots attack players"},
            {"botsFightMobs", "Bots fight mobs", "Bots attack hostile mobs nearby"},
            {"ignoreCreative", "Ignore creative/spectator", "Bots leave creative and spectator players alone"},
            {"randomSkins", "Random real skins", "New random bots get a random real player's skin"},
            {"chatter", "Bot chatter", "Bots talk in chat on kills and deaths"},
            {"dropsOnDeath", "Bots drop loot", "Bots drop their inventory on death"},
    };

    private void settings(GuiGraphics g, int cx, int cy, int cw, int ch) {
        int x = cx + 8, y = cy + 8, colW = (cw - 16) / 2;
        label(g, "Server settings", x, y, GOLD);
        y += 12;
        for (int i = 0; i < CONFIG_LABELS.length; i++) {
            String[] c = CONFIG_LABELS[i];
            boolean on = ClientState.config.getOrDefault(c[0], false);
            int tx = x + (i % 2) * colW, ty = y + (i / 2) * 15;
            toggle(g, tx, ty, colW - 4, c[1], on, () -> cmd("pbx config " + c[0] + " " + !on));
            tip(tx, ty, colW - 4, 12, c[2]);
        }
        y += ((CONFIG_LABELS.length + 1) / 2) * 15 + 8;
        label(g, "This client", x, y, GOLD);
        y += 12;
        toggle(g, x, y, colW - 4, "Bot HUD card (H)", PbxClient.hudEnabled, () -> PbxClient.hudEnabled = !PbxClient.hudEnabled);
        y += 20;
        button(g, x, y, 90, 18, "Save now", () -> cmd("pbx save"));
        button(g, x + 94, y, 90, 18, "Reload config", () -> cmd("pbx reload"));
        button(g, x + 188, y, 90, 18, "Help", () -> cmd("pbx help"));
        y += 26;
        wrapped(g, "Keys: B - this menu, V - talk to the bot you're looking at, H - toggle the HUD card. "
                + "Everything here runs /pbx commands, so it also works from chat and command blocks. "
                + "More options: /pbx config <key> <value>.", x, y, cw - 16, MUTED);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (tab == Tab.BOTS) {
            scroll -= (int) Math.signum(sy);
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }
}
