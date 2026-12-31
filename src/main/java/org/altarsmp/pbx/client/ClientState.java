package org.altarsmp.pbx.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Last snapshot the server sent: every bot plus the lists the menus need. */
public final class ClientState {
    private ClientState() {
    }

    public static final class BotView {
        public UUID uuid;
        public String id = "", name = "", mode = "", difficulty = "", kit = "", team = "", skin = "", state = "",
                note = "", target = "", order = "", held = "", client = "", formation = "", move = "";
        public boolean alive, respawn, persistent, chatter;
        public double range, hp, absorb, max = 20, x, y, z, dist = -1, damage, bestSmash;
        public int kills, deaths, hits, crits, smashes, streak, combo;
        public Set<String> styles = new HashSet<>();
    }

    public record StyleInfo(String id, String label, String desc) {
    }

    public static final class AreaView {
        public String name = "", dim = "", min = "", max = "", size = "";
        public int cx, cy, cz, dist = -1;
        public boolean hasMission, active;
        public String team = "", type = "", travel = "", phase = "", status = "";
        public int enemies, members, inside, kills, losses;
    }

    public static final class TeamView {
        public String name = "", leader = "", colour = "white", strategy = "AUTO", live = "";
        public int members, alive, split;
        public List<String> missions = new ArrayList<>();
        public List<String> allies = new ArrayList<>(), enemies = new ArrayList<>();

        public String stance(String other) {
            for (String a : allies) if (a.equalsIgnoreCase(other)) return "ally";
            for (String e : enemies) if (e.equalsIgnoreCase(other)) return "hostile";
            return "neutral";
        }
    }

    public static final class MemberView {
        public String name = "", busy = "";
        public boolean alive;
        public double hp, score;
    }

    public static final class SubView {
        public String team = "", name = "", mission = "", role = "", leader = "";
        public double score;
        public boolean ready;
        public List<MemberView> members = new ArrayList<>();
    }

    public static List<StyleInfo> missionTypes = new ArrayList<>();
    public static List<StyleInfo> travels = new ArrayList<>();
    public static List<AreaView> areas = new ArrayList<>();
    public static List<TeamView> teams = new ArrayList<>();
    public static List<SubView> subteams = new ArrayList<>();
    public static String pos1 = "", pos2 = "";

    private static List<StyleInfo> infos(JsonObject root, String key) {
        List<StyleInfo> out = new ArrayList<>();
        if (root.has(key)) for (JsonElement e : root.getAsJsonArray(key)) {
            JsonObject o = e.getAsJsonObject();
            out.add(new StyleInfo(s(o, "id"), s(o, "label"), s(o, "desc")));
        }
        return out;
    }

    private static void acceptTeams(JsonObject root) {
        missionTypes = infos(root, "missionTypes");
        travels = infos(root, "travels");
        List<AreaView> as = new ArrayList<>();
        if (root.has("areas")) for (JsonElement e : root.getAsJsonArray("areas")) {
            JsonObject o = e.getAsJsonObject();
            AreaView a = new AreaView();
            a.name = s(o, "name");
            a.dim = s(o, "dim");
            a.min = s(o, "min");
            a.max = s(o, "max");
            a.size = s(o, "size");
            a.cx = (int) d(o, "cx");
            a.cy = (int) d(o, "cy");
            a.cz = (int) d(o, "cz");
            a.dist = o.has("dist") ? (int) d(o, "dist") : -1;
            if (o.has("mission")) {
                JsonObject m = o.getAsJsonObject("mission");
                a.hasMission = true;
                a.team = s(m, "team");
                a.type = s(m, "type");
                a.travel = s(m, "travel");
                a.active = bool(m, "active");
                a.phase = s(m, "phase");
                a.status = s(m, "status");
                a.enemies = (int) d(m, "enemies");
                a.members = (int) d(m, "members");
                a.inside = (int) d(m, "inside");
                a.kills = (int) d(m, "kills");
                a.losses = (int) d(m, "losses");
            }
            as.add(a);
        }
        areas = as;
        List<TeamView> ts = new ArrayList<>();
        if (root.has("teams")) for (JsonElement e : root.getAsJsonArray("teams")) {
            JsonObject o = e.getAsJsonObject();
            TeamView t = new TeamView();
            t.name = s(o, "name");
            t.leader = s(o, "leader");
            t.colour = s(o, "colour");
            t.strategy = s(o, "strategy");
            t.live = s(o, "live");
            t.members = (int) d(o, "members");
            t.alive = (int) d(o, "alive");
            t.split = (int) d(o, "split");
            t.missions = strings(o.getAsJsonArray("missions"));
            if (o.has("allies")) t.allies = strings(o.getAsJsonArray("allies"));
            if (o.has("enemies")) t.enemies = strings(o.getAsJsonArray("enemies"));
            ts.add(t);
        }
        ts.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        teams = ts;
        List<SubView> ss = new ArrayList<>();
        if (root.has("subteams")) for (JsonElement e : root.getAsJsonArray("subteams")) {
            JsonObject o = e.getAsJsonObject();
            SubView v = new SubView();
            v.team = s(o, "team");
            v.name = s(o, "name");
            v.mission = s(o, "mission");
            v.role = s(o, "role");
            v.leader = s(o, "leader");
            v.score = d(o, "score");
            v.ready = bool(o, "ready");
            for (JsonElement me : o.getAsJsonArray("members")) {
                JsonObject mo = me.getAsJsonObject();
                MemberView mv = new MemberView();
                mv.name = s(mo, "name");
                mv.busy = s(mo, "busy");
                mv.alive = bool(mo, "alive");
                mv.hp = d(mo, "hp");
                mv.score = d(mo, "score");
                v.members.add(mv);
            }
            ss.add(v);
        }
        subteams = ss;
        pos1 = s(root, "pos1");
        pos2 = s(root, "pos2");
    }

    public static List<BotView> bots = new ArrayList<>();
    public static List<String> kits = new ArrayList<>();
    public static List<String> modes = new ArrayList<>();
    public static List<String> difficulties = new ArrayList<>();
    public static List<StyleInfo> styles = new ArrayList<>();
    public static Map<String, Boolean> config = new LinkedHashMap<>();
    public static int pool, max;
    /** Kit name to the item id of its picture. */
    public static Map<String, String> kitIcons = new LinkedHashMap<>();
    /** Drill id to the viewer's best score. */
    public static Map<String, String> bests = new LinkedHashMap<>();
    /** Every server setting as text. */
    public static Map<String, String> settings = new LinkedHashMap<>();
    public static Set<String> customKits = new HashSet<>();
    /** Tick time, bot thinking time and so on, as the server measured them. */
    public static Map<String, String> perf = new LinkedHashMap<>();
    /** The last minutes of tick times, newest last. */
    public static final java.util.ArrayDeque<Float> TICKS = new java.util.ArrayDeque<>();

    public static double perf(String key) {
        try {
            return Double.parseDouble(perf.getOrDefault(key, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static Map<String, String> map(JsonObject root, String key) {
        Map<String, String> m = new LinkedHashMap<>();
        if (root.has(key)) root.getAsJsonObject(key).entrySet().forEach(e -> m.put(e.getKey(), e.getValue().getAsString()));
        return m;
    }
    public static long receivedAt;
    public static boolean received;

    public static void accept(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            List<BotView> list = new ArrayList<>();
            List<String> styleBits = new ArrayList<>();
            for (JsonElement e : root.getAsJsonArray("bots")) {
                JsonObject o = e.getAsJsonObject();
                BotView b = new BotView();
                b.id = s(o, "id");
                try {
                    b.uuid = UUID.fromString(b.id);
                } catch (Exception ignored) {
                }
                b.name = s(o, "name");
                b.mode = s(o, "mode");
                b.difficulty = s(o, "difficulty");
                b.kit = s(o, "kit");
                b.team = s(o, "team");
                b.skin = s(o, "skin");
                b.state = s(o, "state");
                b.note = s(o, "note");
                b.target = s(o, "target");
                b.order = s(o, "order");
                b.held = s(o, "held");
                b.alive = bool(o, "alive");
                b.respawn = bool(o, "respawn");
                b.persistent = bool(o, "persistent");
                b.chatter = bool(o, "chatter");
                b.range = d(o, "range");
                b.hp = d(o, "hp");
                b.absorb = d(o, "absorb");
                b.max = o.has("max") ? d(o, "max") : 20;
                b.x = d(o, "x");
                b.y = d(o, "y");
                b.z = d(o, "z");
                b.dist = o.has("dist") ? d(o, "dist") : -1;
                b.damage = d(o, "damage");
                b.bestSmash = d(o, "bestSmash");
                b.kills = (int) d(o, "kills");
                b.deaths = (int) d(o, "deaths");
                b.hits = (int) d(o, "hits");
                b.crits = (int) d(o, "crits");
                b.smashes = (int) d(o, "smashes");
                b.streak = (int) d(o, "streak");
                b.client = s(o, "client");
                b.formation = s(o, "formation");
                b.move = s(o, "move");
                b.combo = (int) d(o, "combo");
                styleBits.add(s(o, "styles"));
                list.add(b);
            }
            kits = strings(root.getAsJsonArray("kits"));
            modes = strings(root.getAsJsonArray("modes"));
            difficulties = strings(root.getAsJsonArray("difficulties"));
            List<StyleInfo> st = new ArrayList<>();
            for (JsonElement e : root.getAsJsonArray("styles")) {
                JsonObject o = e.getAsJsonObject();
                st.add(new StyleInfo(s(o, "id"), s(o, "label"), s(o, "desc")));
            }
            styles = st;
            // Most bots share one set of styles: decode each distinct one once.
            Map<String, Set<String>> known = new java.util.HashMap<>();
            for (int i = 0; i < list.size(); i++) {
                list.get(i).styles = known.computeIfAbsent(styleBits.get(i), k -> {
                    Set<String> out = new HashSet<>();
                    if (!k.isEmpty()) {
                        var bits = new java.math.BigInteger(k, 36);
                        for (int n = 0; n < st.size(); n++) if (bits.testBit(n)) out.add(st.get(n).id());
                    }
                    return out;
                });
            }
            list.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
            bots = list;
            kitIcons = map(root, "kitIcons");
            bests = map(root, "bests");
            settings = map(root, "settings");
            perf = map(root, "perf");
            if (!perf.isEmpty()) {
                TICKS.addLast((float) perf("mspt"));
                while (TICKS.size() > 60) TICKS.removeFirst();
            }
            customKits = root.has("customKits") ? new HashSet<>(strings(root.getAsJsonArray("customKits"))) : new HashSet<>();
            // Your own kits first, then the ranked ones, then the rest; "random" leads and "none" trails.
            kits.sort(java.util.Comparator.comparingInt((String k) -> k.equals("random") ? 0 : customKits.contains(k) ? 1
                    : org.altarsmp.pbx.kit.Kits.TIER.contains(k) ? 2 : k.equals("none") ? 4 : 3).thenComparing(k -> k));
            pool = (int) d(root, "pool");
            max = (int) d(root, "max");
            Map<String, Boolean> cfg = new LinkedHashMap<>();
            if (root.has("config")) root.getAsJsonObject("config").entrySet().forEach(en -> cfg.put(en.getKey(), en.getValue().getAsBoolean()));
            config = cfg;
            acceptTeams(root);
            received = true;
            receivedAt = System.currentTimeMillis();
        } catch (Exception e) {
            org.altarsmp.pbx.PbxMod.LOG.warn("Bad PBX snapshot", e);
        }
    }

    public static BotView byId(String id) {
        if (id == null) return null;
        for (BotView b : bots) if (b.id.equals(id)) return b;
        return null;
    }

    private static Map<UUID, BotView> index = new java.util.HashMap<>();
    private static List<BotView> indexed;

    public static BotView byUuid(UUID id) {
        if (id == null) return null;
        // Asked for every nearby player: keep an index, rebuilt when a new snapshot arrives.
        if (indexed != bots) {
            Map<UUID, BotView> m = new java.util.HashMap<>();
            for (BotView b : bots) if (b.uuid != null) m.put(b.uuid, b);
            index = m;
            indexed = bots;
        }
        return index.get(id);
    }

    private static List<String> strings(JsonArray a) {
        List<String> out = new ArrayList<>();
        if (a != null) for (JsonElement e : a) out.add(e.getAsString());
        return out;
    }

    private static String s(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    private static double d(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsDouble() : 0;
    }

    private static boolean bool(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() && o.get(k).getAsBoolean();
    }

    public static String pretty(String enumName) {
        if (enumName == null || enumName.isEmpty()) return "";
        String s = enumName.replace('_', ' ').toLowerCase();
        StringBuilder b = new StringBuilder();
        boolean up = true;
        for (char c : s.toCharArray()) {
            b.append(up ? Character.toUpperCase(c) : c);
            up = c == ' ' || c == '-';
        }
        return b.toString();
    }
}
