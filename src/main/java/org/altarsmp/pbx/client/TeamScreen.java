package org.altarsmp.pbx.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.altarsmp.pbx.client.ClientState.AreaView;
import org.altarsmp.pbx.client.ClientState.MemberView;
import org.altarsmp.pbx.client.ClientState.StyleInfo;
import org.altarsmp.pbx.client.ClientState.SubView;
import org.altarsmp.pbx.client.ClientState.TeamView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The team menu (/pbx team): Teams, Missions and Sub-teams, drawn in the same
 * textured style as the Control Center. Every button is a /pbx command.
 */
public final class TeamScreen extends PbxScreen {

    private enum Tab { TEAMS, MISSIONS, SUB_TEAMS, RELATIONS }

    private static Tab tab = Tab.TEAMS;
    private static String selTeam, selArea, subTeam;
    private static boolean newArea;
    private static int colour;
    private static final String[] COLOURS = {"red", "blue", "green", "yellow", "aqua", "light_purple", "gold", "white", "dark_red", "dark_blue"};
    private static final String[] STRATEGIES = {"auto", "focus", "pincer", "peel", "regroup", "spread"};
    private static final String[] STRAT_TIPS = {
            "Chosen per fight from how it is going",
            "Everyone on the enemy that dies first",
            "Surround a lone enemy from every side",
            "Turn on whoever chases a low teammate",
            "Fall back together, then re-engage",
            "No coordination - each bot picks its own"};

    // Missions tab: what the next assign will send.
    private String pickTeam, pickType = "SIEGE", pickTravel = "TACTICAL", pickedFor;

    private int x0, y0, w, h, scroll, listScroll;
    private EditBox areaBox, teamBox;
    private String confirm = "";
    private long confirmAt;

    public TeamScreen() {
        super(Component.literal("PVPBOTSX Teams"));
    }

    @Override
    protected void init() {
        w = Math.min(470, width - 12);
        h = Math.min(280, height - 12);
        x0 = (width - w) / 2;
        y0 = (height - h) / 2;
        String a = areaBox == null ? "" : areaBox.getValue();
        String t = teamBox == null ? "" : teamBox.getValue();
        areaBox = addRenderableWidget(new EditBox(font, 0, 0, 110, 16, Component.literal("Area name")));
        areaBox.setMaxLength(24);
        areaBox.setHint(Component.literal("area name").withStyle(ChatFormatting.DARK_GRAY));
        areaBox.setValue(a);
        teamBox = addRenderableWidget(new EditBox(font, 0, 0, 90, 16, Component.literal("Team")));
        teamBox.setMaxLength(16);
        teamBox.setHint(Component.literal("new team").withStyle(ChatFormatting.DARK_GRAY));
        teamBox.setValue(t);
        PbxClient.request();
    }

    private boolean areaShown, teamShown;

    /** Shows a text box this frame. Boxes not placed during a frame are hidden after it. */
    private void place(EditBox box, boolean visible, int x, int y, int width) {
        if (!visible) {
            hide(box);
            return;
        }
        if (box == areaBox) areaShown = true;
        if (box == teamBox) teamShown = true;
        box.setVisible(true);
        box.active = true;
        box.setPosition(x, y);
        box.setWidth(width);
    }

    private void hide(EditBox box) {
        box.setVisible(false);
        box.active = false;
        if (box.isFocused()) box.setFocused(false);
        if (getFocused() == box) setFocused(null);
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
        // Enter in a text box does what the button beside it does.
        if (e.key() == 257 || e.key() == 335) {
            if (teamBox.isFocused() && !teamBox.getValue().isBlank() && tab == Tab.TEAMS) {
                String nt = teamBox.getValue().trim();
                click();
                cmd("pbx team join r.16 " + nt + " " + COLOURS[colour]);
                selTeam = nt;
                return true;
            }
            if (areaBox.isFocused() && !areaBox.getValue().isBlank() && !ClientState.pos1.isEmpty() && !ClientState.pos2.isEmpty()) {
                String name = areaBox.getValue().trim();
                click();
                cmd("pbx mission area create " + name);
                selArea = name;
                newArea = false;
                areaBox.setValue("");
                return true;
            }
        }
        return super.keyPressed(e);
    }

    private boolean armed(String key) {
        return confirm.equals(key) && System.currentTimeMillis() - confirmAt < 3000;
    }

    private void arm(String key) {
        confirm = key;
        confirmAt = System.currentTimeMillis();
    }

    @Override
    protected void draw(GuiGraphics g, int mx, int my, float pt) {
        renderTransparentBackground(g);
        sprite(g, "panel", x0, y0, w, h);
        sprite(g, "crest", x0 + 8, y0 + 6, 22, 22);
        label(g, "PVPBOTSX", x0 + 34, y0 + 8, GOLD);
        label(g, "Teams & Missions", x0 + 34 + font.width("PVPBOTSX "), y0 + 8, TEXT);
        int active = 0;
        for (AreaView a : ClientState.areas) if (a.active) active++;
        String info = ClientState.received ? ClientState.teams.size() + " teams • " + ClientState.areas.size() + " areas • "
                + active + " missions running" : "Waiting for server...";
        label(g, info, x0 + 34, y0 + 18, MUTED);
        button(g, x0 + w - 22, y0 + 7, 14, 14, "x", false, true, this::onClose);
        button(g, x0 + w - 92, y0 + 7, 66, 14, "Bots menu", () -> minecraft.setScreen(new ControlCenterScreen(null)));

        int tx = x0 + 8;
        for (Tab t : Tab.values()) {
            String name = t == Tab.SUB_TEAMS ? "Sub-teams" : ClientState.pretty(t.name());
            int tw = font.width(name) + 22;
            boolean act = t == tab;
            sprite(g, act ? "tab_active" : "tab", tx, y0 + 32, tw, 18);
            g.drawString(font, name, tx + 11, y0 + 37, act ? GOLD : hovered(tx, y0 + 32, tw, 18) ? TEXT : MUTED, true);
            final Tab target = t;
            region(tx, y0 + 32, tw, 18, () -> {
                tab = target;
                scroll = 0;
                listScroll = 0;
            });
            tx += tw + 2;
        }
        int cx = x0 + 8, cy = y0 + 52, cw = w - 16, ch = h - 60;
        sprite(g, "panel_inner", cx, cy, cw, ch);
        areaShown = false;
        teamShown = false;
        switch (tab) {
            case TEAMS -> teams(g, cx, cy, cw, ch);
            case MISSIONS -> missions(g, cx, cy, cw, ch);
            case SUB_TEAMS -> subteams(g, cx, cy, cw, ch);
            case RELATIONS -> relations(g, cx, cy, cw, ch);
        }
        if (!areaShown) hide(areaBox);
        if (!teamShown) hide(teamBox);
    }

    private static int colourOf(String name) {
        ChatFormatting f = ChatFormatting.getByName(name);
        Integer c = f == null ? null : f.getColor();
        return c == null ? TEXT : 0xFF000000 | c;
    }

    private static TeamView team(String name) {
        for (TeamView t : ClientState.teams) if (t.name.equals(name)) return t;
        return null;
    }

    private static AreaView area(String name) {
        for (AreaView a : ClientState.areas) if (a.name.equals(name)) return a;
        return null;
    }

    /** A scrolling list down the left side. @return the y below the last row */
    private <T> void list(GuiGraphics g, int cx, int cy, int lw, int ch, List<T> items, java.util.function.Function<T, String> title,
                          java.util.function.Function<T, String> sub, java.util.function.Function<T, Integer> dot,
                          java.util.function.Predicate<T> selected, java.util.function.Consumer<T> pick) {
        int rowH = 22, visible = (ch - 30) / rowH;
        listScroll = Math.max(0, Math.min(listScroll, Math.max(0, items.size() - visible)));
        for (int i = 0; i < visible && i + listScroll < items.size(); i++) {
            T it = items.get(i + listScroll);
            int ry = cy + 4 + i * rowH;
            boolean sel = selected.test(it);
            if (sel) sprite(g, "button_active", cx + 4, ry, lw - 6, rowH - 2);
            else if (hovered(cx + 4, ry, lw - 6, rowH - 2)) sprite(g, "button_hover", cx + 4, ry, lw - 6, rowH - 2);
            g.fill(cx + 8, ry + 5, cx + 14, ry + 11, dot.apply(it));
            g.drawString(font, fit(title.apply(it), lw - 28), cx + 18, ry + 3, sel ? 0xFFFFFFFF : TEXT, true);
            g.drawString(font, fit(sub.apply(it), lw - 28), cx + 18, ry + 11, MUTED, false);
            region(cx + 4, ry, lw - 6, rowH - 2, () -> pick.accept(it));
        }
    }

    // ---------------------------------------------------------------- Teams

    private void teams(GuiGraphics g, int cx, int cy, int cw, int ch) {
        int lw = 130;
        List<TeamView> ts = ClientState.teams;
        if (selTeam == null && !ts.isEmpty()) selTeam = ts.get(0).name;
        list(g, cx, cy, lw, ch, ts, t -> t.name, t -> t.alive + "/" + t.members + " alive" + (t.missions.isEmpty() ? "" : " • " + t.missions.size() + " missions"),
                t -> colourOf(t.colour), t -> t.name.equals(selTeam), t -> selTeam = t.name);
        // New team from nearby bots.
        int by = cy + ch - 24;
        place(teamBox, true, cx + 6, by, lw - 50);
        String nt = teamBox.getValue().trim();
        button(g, cx + lw - 42, by, 38, 16, "New", false, !nt.isEmpty(), () -> {
            cmd("pbx team join r.16 " + nt + " " + COLOURS[colour]);
            selTeam = nt;
        });
        tip(cx + lw - 42, by, 38, 16, "Puts every bot within 16 blocks on a new team (colour below)");
        cycler(g, cx + 6, by - 18, lw - 10, 14, COLOURS[colour], () -> colour = (colour + 1) % COLOURS.length,
                () -> colour = Math.floorMod(colour - 1, COLOURS.length));

        int dx = cx + lw + 6, dy = cy + 6, dw = cw - lw - 12;
        TeamView t = team(selTeam);
        if (t == null) {
            wrapped(g, "No teams yet. Type a name bottom-left and press New to put the bots near you on a team, "
                    + "or use /pbx team join <bots> <team> [colour].", dx, cy + 10, dw, MUTED);
            return;
        }
        String n = t.name, sel = "team." + n;
        sprite(g, "nameplate", dx, dy, Math.min(dw, font.width(n) + 14), 13);
        label(g, n, dx + 7, dy + 3, colourOf(t.colour));
        label(g, fit(t.alive + "/" + t.members + " alive  •  leader " + (t.leader.isEmpty() ? "-" : t.leader)
                + (t.live.isEmpty() || t.live.equals("IDLE") ? "" : "  •  now: " + t.live.toLowerCase(Locale.ROOT)), dw - 80), dx + 84, dy + 3, TEXT);
        dy += 17;
        String dip = (t.allies.isEmpty() ? "" : "  •  allies " + String.join(", ", t.allies))
                + (t.enemies.isEmpty() ? "" : "  •  at war with " + String.join(", ", t.enemies));
        label(g, fit("Missions: " + (t.missions.isEmpty() ? "none" : String.join(", ", t.missions).replace("*", " (running)")) + dip, dw), dx, dy, MUTED);
        dy += 12;

        label(g, "Strategy", dx, dy + 4, GOLD);
        int sw = (dw - 54 - 5 * 2) / 6;
        for (int i = 0; i < STRATEGIES.length; i++) {
            String s = STRATEGIES[i];
            int bx = dx + 54 + i * (sw + 2);
            button(g, bx, dy, sw, 16, ClientState.pretty(s), t.strategy.equalsIgnoreCase(s), true, () -> cmd("pbx strategy " + n + " " + s));
            tip(bx, dy, sw, 16, STRAT_TIPS[i]);
        }
        dy += 20;
        label(g, "Mode", dx, dy + 4, GOLD);
        List<String> modes = ClientState.modes;
        int mw = (dw - 54 - Math.max(0, modes.size() - 1) * 2) / Math.max(1, modes.size());
        for (int i = 0; i < modes.size(); i++) {
            String m = modes.get(i).toLowerCase(Locale.ROOT);
            button(g, dx + 54 + i * (mw + 2), dy, mw, 16, ClientState.pretty(m), () -> cmd("pbx mode " + sel + " " + m));
        }
        dy += 20;
        label(g, "Skill", dx, dy + 4, GOLD);
        List<String> diffs = ClientState.difficulties;
        int dww = (dw - 54 - Math.max(0, diffs.size() - 1) * 2) / Math.max(1, diffs.size());
        for (int i = 0; i < diffs.size(); i++) {
            String d = diffs.get(i).toLowerCase(Locale.ROOT);
            button(g, dx + 54 + i * (dww + 2), dy, dww, 16, ClientState.pretty(d), () -> cmd("pbx difficulty " + sel + " " + d));
        }
        dy += 20;
        label(g, "Kit", dx, dy + 4, GOLD);
        List<String> kits = ClientState.kits;
        int cols = 6, kw = (dw - 54 - (cols - 1) * 2) / cols;
        for (int i = 0; i < kits.size() && i < 12; i++) {
            String k = kits.get(i);
            button(g, dx + 54 + (i % cols) * (kw + 2), dy + (i / cols) * 18, kw, 16, k, () -> cmd("pbx kit apply " + sel + " " + k));
        }
        dy += ((Math.min(12, kits.size()) + cols - 1) / cols) * 18 + 2;
        label(g, "Orders", dx, dy + 4, GOLD);
        String[][] orders = {{"Follow me", "order " + sel + " follow"}, {"Hold here", "order " + sel + " hold"},
                {"Stand down", "order " + sel + " none"}, {"Bring", "bring " + sel}, {"Recall", "mission recall " + n}};
        int ow = (dw - 54 - 4 * 2) / 5;
        for (int i = 0; i < orders.length; i++) {
            String c = orders[i][1];
            button(g, dx + 54 + i * (ow + 2), dy, ow, 16, orders[i][0], () -> cmd("pbx " + c));
        }
        tip(dx + 54 + 4 * (ow + 2), dy, ow, 16, "Stop every mission this team is on");
        dy += 20;
        int tw = (dw - 4) / 3;
        toggle(g, dx, dy + 2, tw, "Roam", true, () -> cmd("pbx roam " + sel + " true"));
        tip(dx, dy, tw, 12, "Click to switch roaming on for the team (right side to switch off)");
        button(g, dx + tw, dy, 40, 14, "off", () -> cmd("pbx roam " + sel + " false"));
        toggle(g, dx + tw + 46, dy + 2, tw, "Teamwork", true, () -> cmd("pbx teamwork " + sel + " true"));
        button(g, dx + 2 * tw + 46, dy, 40, 14, "off", () -> cmd("pbx teamwork " + sel + " false"));
        dy += 18;
        label(g, "Add bots", dx, dy + 4, GOLD);
        button(g, dx + 54, dy, 86, 16, "Looked-at bot", () -> cmd("pbx team join look " + n));
        button(g, dx + 142, dy, 86, 16, "All within 16", () -> cmd("pbx team join r.16 " + n));
        boolean arm = armed("disband:" + n);
        button(g, dx + 230, dy, Math.max(60, dw - 230), 16, arm ? "Click again!" : "Disband", arm, true, () -> {
            if (arm) {
                cmd("pbx mission recall " + n);
                cmd("pbx team leave " + sel);
                selTeam = null;
            } else arm("disband:" + n);
        });
    }

    // ---------------------------------------------------------------- Missions

    private void missions(GuiGraphics g, int cx, int cy, int cw, int ch) {
        int lw = 130;
        List<AreaView> as = ClientState.areas;
        list(g, cx, cy, lw, ch, as, a -> a.name, a -> a.hasMission ? a.team + " • " + ClientState.pretty(a.type) + (a.active ? " ▶" : "")
                        : a.size + " • unassigned",
                a -> a.active ? 0xFF7BD86A : a.hasMission ? 0xFFF2D27A : 0xFF8D8A80,
                a -> !newArea && a.name.equals(selArea), a -> {
                    selArea = a.name;
                    newArea = false;
                });
        button(g, cx + 6, cy + ch - 22, lw - 10, 16, "+ New area", newArea || as.isEmpty(), true, () -> newArea = true);
        int dx = cx + lw + 6, dy = cy + 6, dw = cw - lw - 12;
        AreaView a = area(selArea);
        if (newArea || a == null) {
            newAreaPanel(g, dx, dy, dw);
            return;
        }
        if (!a.name.equals(pickedFor)) {
            pickedFor = a.name;
            pickTeam = a.hasMission ? a.team : ClientState.teams.isEmpty() ? null : ClientState.teams.get(0).name;
            if (a.hasMission) {
                pickType = a.type;
                pickTravel = a.travel;
            }
        }
        String n = a.name;
        sprite(g, "nameplate", dx, dy, Math.min(dw, font.width(n) + 14), 13);
        label(g, n, dx + 7, dy + 3, 0xFFFFFFFF);
        label(g, fit(a.size + " • " + a.dim + " • " + a.min + " to " + a.max + (a.dist >= 0 ? " • " + a.dist + "m away" : ""), dw - font.width(n) - 20),
                dx + font.width(n) + 18, dy + 3, MUTED);
        dy += 17;
        if (a.hasMission) {
            int col = a.active ? GREEN : MUTED;
            label(g, fit((a.active ? ClientState.pretty(a.phase) + ": " + a.status : "Not running" + (a.status.isEmpty() ? "" : " (" + a.status + ")")), dw), dx, dy, col);
            dy += 10;
            if (a.active) {
                label(g, fit(a.members + " bots on it • " + a.inside + " inside • " + a.enemies + " enemies • " + a.kills + " kills • "
                        + a.losses + " lost", dw), dx, dy, TEXT);
            }
            dy += 12;
        } else {
            label(g, "No team assigned - pick one below.", dx, dy, MUTED);
            dy += 22;
        }
        // Team
        label(g, "Team", dx, dy + 4, GOLD);
        List<String> names = new ArrayList<>();
        for (TeamView t : ClientState.teams) names.add(t.name);
        if (names.isEmpty()) {
            label(g, "Make a team first (Teams tab).", dx + 54, dy + 4, RED);
        } else {
            if (pickTeam == null || !names.contains(pickTeam)) pickTeam = names.get(0);
            cycler(g, dx + 54, dy, 120, 16, pickTeam, () -> {
                pickTeam = names.get(Math.floorMod(names.indexOf(pickTeam) + 1, names.size()));
                if (a.hasMission) assign(n);
            }, () -> {
                pickTeam = names.get(Math.floorMod(names.indexOf(pickTeam) - 1, names.size()));
                if (a.hasMission) assign(n);
            });
            TeamView tv = team(pickTeam);
            if (tv != null) label(g, tv.alive + " alive", dx + 180, dy + 4, colourOf(tv.colour));
        }
        dy += 20;
        // Type
        label(g, "Mission", dx, dy + 4, GOLD);
        List<StyleInfo> types = ClientState.missionTypes;
        int tw = (dw - 54 - 3 * 2) / 4;
        for (int i = 0; i < types.size(); i++) {
            StyleInfo s = types.get(i);
            int bx = dx + 54 + (i % 4) * (tw + 2), by = dy + (i / 4) * 18;
            button(g, bx, by, tw, 16, s.label(), s.id().equals(pickType), true, () -> {
                pickType = s.id();
                if (a.hasMission) assign(n);
            });
            tip(bx, by, tw, 16, s.desc());
        }
        dy += ((types.size() + 3) / 4) * 18 + 2;
        label(g, "Travel", dx, dy + 4, GOLD);
        List<StyleInfo> travels = ClientState.travels;
        int vw = (dw - 54 - Math.max(0, travels.size() - 1) * 2) / Math.max(1, travels.size());
        for (int i = 0; i < travels.size(); i++) {
            StyleInfo s = travels.get(i);
            int bx = dx + 54 + i * (vw + 2);
            button(g, bx, dy, vw, 16, s.label(), s.id().equals(pickTravel), true, () -> {
                pickTravel = s.id();
                if (a.hasMission) cmd("pbx mission travel " + n + " " + s.id().toLowerCase(Locale.ROOT));
            });
            tip(bx, dy, vw, 16, s.desc());
        }
        dy += 20;
        StyleInfo ti = null;
        for (StyleInfo s : types) if (s.id().equals(pickType)) ti = s;
        if (ti != null) dy = wrapped(g, ti.desc(), dx, dy, dw, MUTED) + 2;
        dy = Math.max(dy, cy + ch - 44);
        int bw = (dw - 8) / 5;
        boolean canGo = pickTeam != null;
        if (a.active) {
            button(g, dx, dy, bw * 2 + 2, 18, "■ Stop mission", true, true, () -> cmd("pbx mission stop " + n));
        } else {
            button(g, dx, dy, bw * 2 + 2, 18, a.hasMission ? "▶ Start mission" : "▶ Assign & start", true, canGo, () -> {
                assign(n);
                cmd("pbx mission start " + n);
            });
        }
        button(g, dx + 2 * (bw + 2), dy, bw, 18, a.hasMission ? "Restart" : "Assign only", false, canGo, () -> {
            assign(n);
            if (a.hasMission) cmd("pbx mission start " + n);
        });
        tip(dx + 2 * (bw + 2), dy, bw, 18, a.hasMission ? "Start over from the travel phase" : "Assign without starting");
        button(g, dx + 3 * (bw + 2), dy, bw, 18, "Show", () -> cmd("pbx mission area show " + n));
        tip(dx + 3 * (bw + 2), dy, bw, 18, "Outline the area with particles for 15 seconds");
        boolean arm = armed("area:" + n);
        button(g, dx + 4 * (bw + 2), dy, bw, 18, arm ? "Sure?" : "Delete", arm, true, () -> {
            if (arm) {
                cmd("pbx mission area delete " + n);
                selArea = null;
            } else arm("area:" + n);
        });
        if (a.hasMission) {
            button(g, dx, dy + 20, bw * 2 + 2, 14, "Unassign team", () -> cmd("pbx mission unassign " + n));
        }
    }

    private void assign(String area) {
        if (pickTeam == null) return;
        cmd("pbx mission assign " + area + " " + pickTeam + " " + pickType.toLowerCase(Locale.ROOT) + " " + pickTravel.toLowerCase(Locale.ROOT));
    }

    private void newAreaPanel(GuiGraphics g, int dx, int dy, int dw) {
        label(g, "New mission area", dx, dy, GOLD);
        dy += 14;
        dy = wrapped(g, "Stand at one corner and set pos 1, walk to the opposite corner and set pos 2 (height counts too), "
                + "then name it. Same as /pbx mission area pos1, pos2, create <name>.", dx, dy, dw, MUTED) + 6;
        label(g, "Pos 1: " + (ClientState.pos1.isEmpty() ? "not set" : ClientState.pos1), dx, dy + 4, ClientState.pos1.isEmpty() ? MUTED : TEXT);
        button(g, dx + 150, dy, 90, 16, "Set pos 1 here", () -> cmd("pbx mission area pos1"));
        dy += 20;
        label(g, "Pos 2: " + (ClientState.pos2.isEmpty() ? "not set" : ClientState.pos2), dx, dy + 4, ClientState.pos2.isEmpty() ? MUTED : TEXT);
        button(g, dx + 150, dy, 90, 16, "Set pos 2 here", () -> cmd("pbx mission area pos2"));
        dy += 24;
        label(g, "Name", dx, dy + 4, TEXT);
        place(areaBox, true, dx + 40, dy, 110);
        String name = areaBox.getValue().trim();
        boolean ready = !name.isEmpty() && !ClientState.pos1.isEmpty() && !ClientState.pos2.isEmpty();
        button(g, dx + 156, dy, 84, 16, "Create", ready, ready, () -> {
            cmd("pbx mission area create " + name);
            selArea = name;
            newArea = false;
            areaBox.setValue("");
        });
        dy += 26;
        wrapped(g, "Then pick the area on the left, choose a team, a mission (Siege, Stealth, Protect, Raid, Patrol, Hunt, Fortify, Gather) "
                + "and how they get there (Frantic, March, Tactical, Leisure), and start it. A team with several missions splits "
                + "itself into sub-teams to run them at the same time.", dx, dy, dw, MUTED);
    }

    // ---------------------------------------------------------------- Sub-teams

    private void subteams(GuiGraphics g, int cx, int cy, int cw, int ch) {
        int x = cx + 8, y = cy + 6;
        List<String> names = new ArrayList<>();
        for (TeamView t : ClientState.teams) names.add(t.name);
        if (names.isEmpty()) {
            wrapped(g, "No teams yet. Sub-teams form on their own once a team has two or more bots.", x, y + 4, cw - 16, MUTED);
            return;
        }
        if (subTeam == null || !names.contains(subTeam)) subTeam = selTeam != null && names.contains(selTeam) ? selTeam : names.get(0);
        label(g, "Team", x, y + 4, GOLD);
        cycler(g, x + 34, y, 120, 16, subTeam, () -> subTeam = names.get(Math.floorMod(names.indexOf(subTeam) + 1, names.size())),
                () -> subTeam = names.get(Math.floorMod(names.indexOf(subTeam) - 1, names.size())));
        TeamView tv = team(subTeam);
        int split = tv == null ? 0 : tv.split;
        label(g, "Groups when idle", x + 162, y + 4, TEXT);
        String t = subTeam;
        button(g, x + 250, y, 16, 16, "-", () -> cmd("pbx subteam split " + t + " " + Math.max(1, split - 1)));
        centered(g, split <= 1 ? "auto" : String.valueOf(split), x + 284, y + 4, GOLD);
        button(g, x + 302, y, 16, 16, "+", () -> cmd("pbx subteam split " + t + " " + Math.min(8, Math.max(2, split + 1))));
        tip(x + 250, y, 70, 16, "With no mission, the team roams as this many groups (auto: one per ~6 bots)");
        button(g, x + 326, y, 60, 16, "Re-plan", () -> cmd("pbx subteam replan"));
        y += 20;
        label(g, fit("Leaders are the best-geared bot in each group (netherite, enchantments, mace, totems, skill). Click a member to make them lead.",
                cw - 16), x, y, MUTED);
        y += 12;
        List<SubView> subs = new ArrayList<>();
        for (SubView s : ClientState.subteams) if (s.team.equals(subTeam)) subs.add(s);
        if (subs.isEmpty()) {
            label(g, "No sub-teams yet - the team needs at least two bots.", x, y + 6, MUTED);
            return;
        }
        int colW = (cw - 20) / 2, top = y, bottom = cy + ch - 4;
        // Lay cards out in two columns, scrolled.
        int[] colY = {top - scroll, top - scroll};
        g.enableScissor(cx + 2, top, cx + cw - 2, bottom);
        for (SubView s : subs) {
            int col = colY[0] <= colY[1] ? 0 : 1;
            int bx = x + col * (colW + 4), by = colY[col];
            int cardH = 26 + s.members.size() * 11;
            sprite(g, "button", bx, by, colW, cardH);
            label(g, s.name, bx + 5, by + 4, GOLD);
            label(g, fit(s.role + (s.mission.isEmpty() ? "" : " @ " + s.mission) + (s.ready ? " ✔" : ""), colW - font.width(s.name) - 14),
                    bx + 10 + font.width(s.name), by + 4, TEXT);
            label(g, fit("Leader " + s.leader + " (gear " + s.score + ")", colW - 10), bx + 5, by + 14, BLUE);
            int my = by + 25;
            for (MemberView m : s.members) {
                boolean hov = hovered(bx + 3, my - 1, colW - 6, 11) && my >= top && my < bottom;
                if (hov) g.fill(bx + 3, my - 1, bx + colW - 3, my + 10, 0x30F2D27A);
                int hpW = 30;
                g.fill(bx + 6, my + 3, bx + 6 + hpW, my + 6, 0x60000000);
                if (m.alive) g.fill(bx + 6, my + 3, bx + 6 + (int) (hpW * Math.min(1, m.hp / 20)), my + 6, 0xFFE0434F);
                int nameCol = !m.alive ? MUTED : m.name.equals(s.leader) ? 0xFFFFFFFF : TEXT;
                g.drawString(font, fit(m.name, 70), bx + 40, my, nameCol, false);
                g.drawString(font, fit(m.busy.isEmpty() ? String.valueOf(m.score) : m.busy, colW - 120), bx + 114, my, MUTED, false);
                if (my >= top && my + 10 < bottom) {
                    String name = m.name;
                    region(bx + 3, my - 1, colW - 6, 11, () -> cmd("pbx subteam leader " + name));
                    tip(bx + 3, my - 1, colW - 6, 11, "Make " + name + " lead " + s.name + " (gear score " + m.score + ")");
                }
                my += 11;
            }
            colY[col] += cardH + 4;
        }
        g.disableScissor();
        int content = Math.max(colY[0], colY[1]) + scroll - top;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, content - (bottom - top))));
    }

    // ---------------------------------------------------------------- Relations

    private void relations(GuiGraphics g, int cx, int cy, int cw, int ch) {
        int x = cx + 8, y = cy + 6;
        List<String> names = new ArrayList<>();
        for (TeamView t : ClientState.teams) names.add(t.name);
        if (names.size() < 2) {
            wrapped(g, "Relations need at least two teams. Allied teams never fight each other and come to help when one is attacked; "
                    + "hostile teams attack each other on sight. Teams start out neutral. Player teams can be set too with "
                    + "/pbx team ally|hostile|neutral <teamA> <teamB>.", x, y + 4, cw - 16, MUTED);
            return;
        }
        if (subTeam == null || !names.contains(subTeam)) subTeam = selTeam != null && names.contains(selTeam) ? selTeam : names.get(0);
        label(g, "Team", x, y + 4, GOLD);
        cycler(g, x + 34, y, 120, 16, subTeam, () -> subTeam = names.get(Math.floorMod(names.indexOf(subTeam) + 1, names.size())),
                () -> subTeam = names.get(Math.floorMod(names.indexOf(subTeam) - 1, names.size())));
        TeamView me = team(subTeam);
        if (me == null) return;
        label(g, fit("Allies: " + me.allies.size() + "  •  at war with: " + me.enemies.size(), cw - 180), x + 162, y + 4, TEXT);
        y += 22;
        label(g, "Allied teams never target each other and help when one is attacked. Hostile teams attack on sight.", x, y, MUTED);
        y += 14;
        int rowH = 20, visible = Math.max(1, (cy + ch - 4 - y) / rowH);
        List<String> others = new ArrayList<>(names);
        others.remove(subTeam);
        listScroll = Math.max(0, Math.min(listScroll, Math.max(0, others.size() - visible)));
        String[] st = {"ally", "neutral", "hostile"};
        String[] lbl = {"Ally", "Neutral", "Hostile"};
        int bw = 70;
        for (int i = 0; i < visible && i + listScroll < others.size(); i++) {
            String o = others.get(i + listScroll);
            TeamView ov = team(o);
            int ry = y + i * rowH;
            String cur = me.stance(o);
            g.fill(x + 2, ry + 5, x + 8, ry + 11, ov == null ? TEXT : colourOf(ov.colour));
            label(g, fit(o, 110), x + 12, ry + 4, TEXT);
            if (ov != null) label(g, ov.alive + "/" + ov.members, x + 126, ry + 4, MUTED);
            for (int k = 0; k < 3; k++) {
                String s = st[k];
                int bx = x + 170 + k * (bw + 2);
                boolean on = cur.equals(s);
                int col = k == 0 ? GREEN : k == 2 ? RED : TEXT;
                button(g, bx, ry, bw, 16, lbl[k], on, true, () -> cmd("pbx team " + s + " " + subTeam + " " + o));
                if (on) g.fill(bx + 3, ry + 13, bx + bw - 3, ry + 14, col);
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (tab == Tab.SUB_TEAMS) scroll -= (int) Math.signum(sy) * 14;
        else listScroll -= (int) Math.signum(sy);
        return true;
    }
}
