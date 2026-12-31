package org.altarsmp.pbx.ai.mission;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.Brain;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Mode;
import org.altarsmp.pbx.bot.Order;
import org.altarsmp.pbx.core.BotPlayer;
import org.altarsmp.pbx.net.PbxNet;
import org.altarsmp.pbx.util.Gear;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Missions and sub-teams.
 *
 * <p>An operator marks out an area and hands it to a team with a mission type
 * and a way of travelling. Every two seconds each team re-plans: it shares its
 * bots out between its missions (by how much each needs), splits each share
 * into sub-teams for the jobs inside the mission (assault, overwatch,
 * engineers, flanks, shifts, patrols...) and gives every sub-team the
 * best-geared bot in it as its leader - netherite, high enchantments, a mace
 * and totems count most. Teams with no mission split into roaming groups.
 *
 * <p>Twice a second every active mission is updated: who is inside the area,
 * which phase it is in (travel, stage, execute, secured, return), enemies
 * shared as threats with every bot on the job, and the callouts a team on
 * voice would make. Bots act on all of this through {@link MissionAgent}.
 * Teammates also hand supplies to each other: a bot short of food, gapples,
 * arrows or blocks gets them brought over by a mate with spare.
 */
public final class Missions {

    private Missions() {
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Path file;

    private static final Map<String, Area> areas = new LinkedHashMap<>();
    private static final Map<String, Mission> missions = new LinkedHashMap<>();
    private static final Map<UUID, BlockPos[]> selections = new HashMap<>();
    private static final Map<String, List<SubTeam>> subteams = new LinkedHashMap<>();
    private static final Map<UUID, SubTeam> byBot = new HashMap<>();
    private static final Map<String, Integer> manualSplit = new HashMap<>();
    private static final Set<UUID> forcedLeaders = new HashSet<>();
    private static final Map<UUID, Double> scores = new HashMap<>();
    /** When each bot's gear was last scored - gear rarely changes, so it's re-read every 5 s, not every plan. */
    private static final Map<UUID, Long> scoreAt = new HashMap<>();
    private static long lastPlan = -1000;
    private static final Map<String, UUID> teamLeaders = new HashMap<>();
    private static final Map<UUID, Vec3> posts = new HashMap<>();
    private static final Map<UUID, int[]> ranks = new HashMap<>();
    private static final Map<String, List<Vec3>> routes = new HashMap<>();
    private static final Map<UUID, Delivery> deliveries = new HashMap<>();
    private static final List<Showing> showing = new ArrayList<>();
    private static final Map<String, Long> lastCallout = new HashMap<>();
    private static boolean dirty = true;

    public record Delivery(UUID to, int kind, long until) {
    }

    private record Showing(UUID player, String area, BlockPos a, BlockPos b, long until) {
    }

    public record Assignment(Mission mission, Area area, SubTeam sub, int slot) {
    }

    // --- supplies teammates hand each other ----------------------------------------------------

    @SuppressWarnings("unchecked")
    public static final Predicate<ItemStack>[] KINDS = new Predicate[]{Gear.GAPPLE, Gear.FOOD, Gear.ARROW, Nav.BUILDING_BLOCK, Gear.SPLASH_HEAL};
    public static final String[] KIND_NAMES = {"gapples", "food", "arrows", "blocks", "healing"};
    /** What a donor keeps for itself. */
    public static final int[] KEEP = {3, 8, 16, 24, 2};

    // --- storage ----------------------------------------------------------------------------------

    public static void load(Path dir) {
        file = dir.resolve("missions.json");
        areas.clear();
        missions.clear();
        try {
            if (Files.exists(file)) {
                JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                for (JsonElement e : root.getAsJsonArray("areas")) {
                    Area a = Area.fromJson(e.getAsJsonObject());
                    areas.put(a.name.toLowerCase(Locale.ROOT), a);
                }
                for (JsonElement e : root.getAsJsonArray("missions")) {
                    Mission m = Mission.fromJson(e.getAsJsonObject());
                    if (areas.containsKey(m.area.toLowerCase(Locale.ROOT))) missions.put(m.area.toLowerCase(Locale.ROOT), m);
                }
                if (root.has("split")) for (var en : root.getAsJsonObject("split").entrySet()) manualSplit.put(en.getKey(), en.getValue().getAsInt());
            }
        } catch (Exception ex) {
            PbxMod.LOG.warn("PBX: could not read {}", file, ex);
        }
        dirty = true;
    }

    public static void save() {
        if (file == null) return;
        try {
            JsonObject root = new JsonObject();
            JsonArray a = new JsonArray();
            areas.values().forEach(x -> a.add(x.toJson()));
            root.add("areas", a);
            JsonArray m = new JsonArray();
            missions.values().forEach(x -> m.add(x.toJson()));
            root.add("missions", m);
            JsonObject split = new JsonObject();
            manualSplit.forEach(split::addProperty);
            root.add("split", split);
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(root));
        } catch (Exception ex) {
            PbxMod.LOG.warn("PBX: could not save {}", file, ex);
        }
    }

    // --- areas ------------------------------------------------------------------------------------

    public static void select(ServerPlayer p, int which, BlockPos pos, long now) {
        BlockPos[] s = selections.computeIfAbsent(p.getUUID(), k -> new BlockPos[2]);
        s[which] = pos.immutable();
        if (s[0] != null && s[1] != null) showing.add(new Showing(p.getUUID(), null, s[0], s[1], now + 200));
    }

    public static BlockPos[] selection(UUID player) {
        return selections.get(player);
    }

    public static String create(ServerPlayer p, String name) {
        BlockPos[] s = selections.get(p.getUUID());
        if (s == null || s[0] == null || s[1] == null) return "Set both corners first: /pbx mission area pos1 and pos2.";
        if (!name.matches("[A-Za-z0-9_\\-]{1,24}")) return "Area names are letters, numbers, - and _ (up to 24).";
        String key = name.toLowerCase(Locale.ROOT);
        if (areas.containsKey(key)) return "There is already an area called " + name + ".";
        Area a = new Area(name, p.level().dimension().identifier().toString(), s[0], s[1]);
        if ((long) a.sizeX() * a.sizeZ() > 512L * 512L) return "That area is too big (max 512 x 512).";
        areas.put(key, a);
        selections.remove(p.getUUID());
        save();
        show(p, name, p.level().getServer().getTickCount());
        return null;
    }

    public static boolean deleteArea(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        if (areas.remove(key) == null) return false;
        missions.remove(key);
        dirty = true;
        save();
        return true;
    }

    public static Area area(String name) {
        return name == null ? null : areas.get(name.toLowerCase(Locale.ROOT));
    }

    public static Collection<Area> areas() {
        return areas.values();
    }

    public static Mission mission(String area) {
        return area == null ? null : missions.get(area.toLowerCase(Locale.ROOT));
    }

    public static Collection<Mission> missions() {
        return missions.values();
    }

    public static void show(ServerPlayer p, String area, long now) {
        Area a = area(area);
        if (a == null) return;
        showing.removeIf(s -> s.player.equals(p.getUUID()) && area.equals(s.area));
        showing.add(new Showing(p.getUUID(), area, new BlockPos(a.minX, a.minY, a.minZ), new BlockPos(a.maxX, a.maxY, a.maxZ), now + 300));
    }

    // --- missions ---------------------------------------------------------------------------------

    public static Mission assign(String area, String team, MissionType type, Travel travel) {
        Area a = area(area);
        if (a == null) return null;
        String key = a.name.toLowerCase(Locale.ROOT);
        Mission m = missions.get(key);
        if (m == null) {
            m = new Mission(a.name, team, type == null ? MissionType.SIEGE : type, travel == null ? Travel.TACTICAL : travel);
            missions.put(key, m);
        } else {
            boolean newTeam = !m.team.equalsIgnoreCase(team);
            m.team = team;
            if (type != null) m.type = type;
            if (travel != null) m.travel = travel;
            if (newTeam) m.active = false;
        }
        dirty = true;
        save();
        return m;
    }

    public static void unassign(String area) {
        missions.remove(area.toLowerCase(Locale.ROOT));
        dirty = true;
        save();
    }

    public static void start(Mission m, long now) {
        m.active = true;
        m.restart(now);
        m.kills = 0;
        m.losses = 0;
        // A mission replaces whatever the team was told to do by hand.
        for (Bot b : PbxMod.bots().all()) {
            if (m.team.equals(b.team) && b.order.type != Order.Type.ATTACK) b.order.type = Order.Type.NONE;
        }
        dirty = true;
        save();
    }

    public static void stop(Mission m) {
        m.active = false;
        m.status = "stopped";
        dirty = true;
        save();
    }

    public static int recall(String team) {
        int n = 0;
        for (Mission m : missions.values()) {
            if (m.team.equalsIgnoreCase(team) && m.active) {
                stop(m);
                n++;
            }
        }
        return n;
    }

    public static void split(String team, int n) {
        if (n <= 1) manualSplit.remove(team);
        else manualSplit.put(team, Math.min(8, n));
        dirty = true;
        save();
    }

    public static int splitOf(String team) {
        return manualSplit.getOrDefault(team, 0);
    }

    public static void forceLeader(Bot b) {
        // Only one forced leader per sub-team: drop the others in the same group.
        SubTeam st = byBot.get(b.id);
        if (st != null) forcedLeaders.removeIf(st.members::contains);
        forcedLeaders.add(b.id);
        dirty = true;
    }

    public static void replan() {
        dirty = true;
    }

    // --- per-bot queries ------------------------------------------------------------------------------

    public static Assignment assignment(Bot b) {
        SubTeam st = byBot.get(b.id);
        if (st == null || st.mission == null) return null;
        Mission m = missions.get(st.mission.toLowerCase(Locale.ROOT));
        if (m == null || !m.active || m.phase == Mission.Phase.DONE) return null;
        Area a = area(m.area);
        if (a == null) return null;
        return new Assignment(m, a, st, st.slot(b.id));
    }

    /**
     * How much more a bot on a mission should want this enemy: whoever is inside the area it holds or
     * attacks comes first, and a protect/fortify team treats anyone inside as the top threat.
     */
    public static double priority(Bot b, LivingEntity e) {
        Assignment as = assignment(b);
        if (as == null || as.mission().phase == Mission.Phase.TRAVEL) return 0;
        if (!as.area().contains(e.position(), 2)) return 0;
        return switch (as.mission().type) {
            case PROTECT, FORTIFY -> 9;
            case SIEGE, RAID, HUNT -> 5;
            default -> 3;
        };
    }

    public static SubTeam subteam(Bot b) {
        return byBot.get(b.id);
    }

    public static List<SubTeam> subteams(String team) {
        return subteams.getOrDefault(team, List.of());
    }

    public static Map<String, List<SubTeam>> allSubteams() {
        return subteams;
    }

    public static Bot leaderOf(SubTeam st) {
        return st == null || st.leader == null ? null : PbxMod.bots().get(st.leader);
    }

    public static String teamLeader(String team) {
        UUID id = teamLeaders.get(team);
        Bot b = id == null ? null : PbxMod.bots().get(id);
        return b == null ? "" : b.name;
    }

    public static double score(Bot b) {
        return scores.getOrDefault(b.id, 0.0);
    }

    /** Group roaming without a mission: walk with the sub-team leader. */
    public static Vec3 groupLeaderPos(Bot b) {
        SubTeam st = byBot.get(b.id);
        if (st == null || st.mission != null) return null;
        Bot l = leaderOf(st);
        if (l == null || l == b || !l.alive() || b.entity() == null || l.entity().level() != b.entity().level()) return null;
        return l.entity().position();
    }

    public static Vec3 post(Bot b) {
        return posts.get(b.id);
    }

    public static List<Vec3> route(Mission m) {
        return routes.get(m.area.toLowerCase(Locale.ROOT));
    }

    /** Hunt: where this bot stands in the sweep line right now. */
    public static Vec3 sweepSpot(Mission m, Area a, Bot b, ServerLevel level) {
        int[] r = ranks.get(b.id);
        if (r == null) return a.centre();
        boolean alongX = a.sizeX() >= a.sizeZ();
        double t = Math.max(0, Math.min(1, m.sweepT));
        double across = (r[0] + 0.5) / Math.max(1, r[1]);
        double x = alongX ? a.minX + 1 + t * (a.sizeX() - 2) : a.minX + across * a.sizeX();
        double z = alongX ? a.minZ + across * a.sizeZ() : a.minZ + 1 + t * (a.sizeZ() - 2);
        return a.groundVec(level, x, z);
    }

    /** Stealth before the go: don't start fights, only answer them. */
    public static boolean holdFire(Bot b) {
        Assignment as = assignment(b);
        return as != null && as.mission.type == MissionType.STEALTH && !as.mission.go;
    }

    /** Protect missions (and areas a team took and holds) are never given up. */
    public static boolean neverRetreat(Bot b) {
        Assignment as = assignment(b);
        if (as == null) return false;
        return as.mission.type == MissionType.PROTECT || as.mission.phase == Mission.Phase.SECURED;
    }

    /** Defenders don't chase someone far away from what they are defending. */
    public static boolean tooFar(Bot b, Vec3 pos) {
        Assignment as = assignment(b);
        if (as == null) return false;
        Mission m = as.mission;
        boolean defending = !m.type.offensive || m.phase == Mission.Phase.SECURED;
        if (!defending || m.phase == Mission.Phase.TRAVEL) return false;
        return as.area.outside(pos) > (m.type == MissionType.PROTECT ? 14 : 22);
    }

    /** Where the bot is tied to while on a mission (its leash for target choice). */
    public static Vec3 anchor(Bot b) {
        Assignment as = assignment(b);
        if (as == null) return null;
        if (as.mission.phase == Mission.Phase.RETURN) return b.home;
        return as.area.centre();
    }

    /** Overwatch shoots from the back like a squad ranger. */
    public static boolean overwatch(Bot b) {
        SubTeam st = byBot.get(b.id);
        return st != null && st.role == SubTeam.Role.OVERWATCH;
    }

    public static Delivery delivery(Bot b, long now) {
        Delivery d = deliveries.get(b.id);
        if (d != null && d.until < now) {
            deliveries.remove(b.id);
            return null;
        }
        return d;
    }

    public static void delivered(Bot b) {
        deliveries.remove(b.id);
    }

    // --- fortify wall -------------------------------------------------------------------------------

    /** The nearest wall cell still to place that nobody else is on (re-claims ours). */
    public static BlockPos claimWall(Mission m, Bot b, Vec3 from, ServerLevel level) {
        if (m.wall == null) return null;
        BlockPos mine = null;
        for (var e : m.claims.entrySet()) if (e.getValue().equals(b.id)) mine = e.getKey();
        if (mine != null) {
            if (level.getBlockState(mine).canBeReplaced()) return mine;
            m.claims.remove(mine);
        }
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos c : m.wall) {
            if (m.claims.containsKey(c) || !level.getBlockState(c).canBeReplaced()) continue;
            // Bottom row first, so the wall goes up in courses as people build it.
            double d = c.distToCenterSqr(from) + (c.getY() - groundLevel(m, c)) * 40.0;
            if (d < bd) {
                bd = d;
                best = c;
            }
        }
        if (best != null) m.claims.put(best, b.id);
        return best;
    }

    private static final Map<Long, Integer> wallBase = new HashMap<>();

    private static int groundLevel(Mission m, BlockPos c) {
        return wallBase.getOrDefault(BlockPos.asLong(c.getX(), 0, c.getZ()), c.getY());
    }

    private static void buildWall(Mission m, Area a, ServerLevel level) {
        List<BlockPos> cells = new ArrayList<>();
        for (Vec3 v : a.perimeter(Math.min(600, 2 * (a.sizeX() + a.sizeZ())), 0)) {
            BlockPos g = a.ground(level, (int) Math.floor(v.x), (int) Math.floor(v.z));
            wallBase.put(BlockPos.asLong(g.getX(), 0, g.getZ()), g.getY());
            for (int h = 0; h < 3; h++) {
                BlockPos c = g.above(h);
                if (!cells.contains(c)) cells.add(c);
            }
            if (cells.size() >= 1500) break;
        }
        m.wall = cells;
    }

    // --- the tick ------------------------------------------------------------------------------------

    public static void tick(MinecraftServer server, Collection<Bot> bots) {
        long now = server.getTickCount();
        // Re-plan on a 2 s beat, or sooner when something changed - but never more than twice a second,
        // so a burst of deaths in a big fight doesn't re-plan every tick.
        int load = org.altarsmp.pbx.ai.Budget.load();
        if ((dirty && now - lastPlan >= 10 + load * 10) || now - lastPlan >= 40 + load * 40) {
            dirty = false;
            lastPlan = now;
            plan(server, bots, now);
        }
        if (now % 10 == 5) {
            for (Mission m : missions.values()) if (m.active) update(server, m, now);
        }
        if (now % 10 == 0 && !showing.isEmpty()) particles(server, now);
    }

    // --- planning: missions -> shares -> sub-teams -> leaders ---------------------------------------

    private static void plan(MinecraftServer server, Collection<Bot> bots, long now) {
        Map<String, List<Bot>> teams = new LinkedHashMap<>();
        Set<UUID> seen = new HashSet<>();
        for (Bot b : bots) {
            if (!b.alive() || b.team == null || b.team.isEmpty()) continue;
            seen.add(b.id);
            Long at = scoreAt.get(b.id);
            if (at == null || now - at >= 100 || now < at) {
                scores.put(b.id, gearScore(b));
                scoreAt.put(b.id, now);
            }
            teams.computeIfAbsent(b.team, k -> new ArrayList<>()).add(b);
        }
        scores.keySet().retainAll(seen);
        scoreAt.keySet().retainAll(seen);
        Map<String, List<SubTeam>> old = new HashMap<>(subteams);
        subteams.clear();
        Map<UUID, SubTeam> oldBy = new HashMap<>(byBot);
        byBot.clear();
        posts.clear();
        ranks.clear();
        teamLeaders.clear();
        for (var e : teams.entrySet()) {
            String team = e.getKey();
            List<Bot> all = e.getValue();
            all.sort(Comparator.comparingDouble((Bot b) -> -scores.get(b.id)));
            teamLeaders.put(team, all.get(0).id);
            List<Bot> free = new ArrayList<>();
            for (Bot b : all) {
                if (b.order.type == Order.Type.NONE && b.mode != Mode.DUELIST && !b.frozen) free.add(b);
            }
            List<Mission> mine = new ArrayList<>();
            for (Mission m : missions.values()) if (m.active && m.team.equals(team) && m.phase != Mission.Phase.DONE) mine.add(m);
            List<SubTeam> out = new ArrayList<>();
            int[] nameIdx = {0};
            if (mine.isEmpty()) {
                if (free.size() >= 2) {
                    int n = splitOf(team);
                    if (n <= 0) n = free.size() >= 10 ? (int) Math.ceil(free.size() / 6.0) : 1;
                    n = Math.min(n, free.size());
                    for (List<Bot> g : draft(free, n)) out.add(group(team, nameIdx, null, SubTeam.Role.RESERVE, g, 0, 1));
                }
            } else {
                Map<Mission, List<Bot>> shares = share(mine, free, oldBy);
                for (Mission m : mine) {
                    List<Bot> got = shares.get(m);
                    if (got == null || got.isEmpty()) continue;
                    out.addAll(splitFor(team, nameIdx, m, got));
                    m.members = got.size();
                }
            }
            for (SubTeam st : out) for (UUID id : st.members) byBot.put(id, st);
            subteams.put(team, out);
            leaderCallouts(server, team, old.getOrDefault(team, List.of()), out, now);
        }
        for (Mission m : missions.values()) if (m.active) assignPosts(server, m);
        planDeliveries(teams, now);
    }

    /** Snake draft: the best bots spread over the groups, so every group gets a strong leader. */
    private static List<List<Bot>> draft(List<Bot> sorted, int n) {
        List<List<Bot>> g = new ArrayList<>();
        for (int i = 0; i < n; i++) g.add(new ArrayList<>());
        for (int i = 0; i < sorted.size(); i++) {
            int round = i / n, pos = i % n;
            g.get(round % 2 == 0 ? pos : n - 1 - pos).add(sorted.get(i));
        }
        g.removeIf(List::isEmpty);
        return g;
    }

    /** Shares the team out between its missions by weight, keeping bots on the job they already had. */
    private static Map<Mission, List<Bot>> share(List<Mission> mine, List<Bot> free, Map<UUID, SubTeam> oldBy) {
        Map<Mission, List<Bot>> out = new LinkedHashMap<>();
        int total = 0;
        for (Mission m : mine) total += m.type.weight;
        Map<Mission, Integer> quota = new HashMap<>();
        int left = free.size();
        for (Mission m : mine) {
            int q = Math.max(Math.min(2, free.size() / mine.size()), (int) Math.round(free.size() * m.type.weight / (double) total));
            q = Math.max(free.size() >= mine.size() ? 1 : 0, Math.min(q, left));
            quota.put(m, q);
            left -= q;
            out.put(m, new ArrayList<>());
        }
        // Leftovers go to the heaviest mission.
        if (left > 0) {
            Mission heavy = mine.stream().max(Comparator.comparingInt(m -> m.type.weight)).orElse(mine.get(0));
            quota.merge(heavy, left, Integer::sum);
        }
        List<Bot> rest = new ArrayList<>();
        for (Bot b : free) {
            SubTeam st = oldBy.get(b.id);
            Mission had = null;
            if (st != null && st.mission != null) for (Mission m : mine) if (m.area.equalsIgnoreCase(st.mission)) had = m;
            if (had != null && out.get(had).size() < quota.get(had)) out.get(had).add(b);
            else rest.add(b);
        }
        // Then best-first, always to the mission furthest below its quota.
        for (Bot b : rest) {
            Mission pick = null;
            double gap = -1;
            for (Mission m : mine) {
                double g = (quota.get(m) - out.get(m).size()) / (double) Math.max(1, quota.get(m));
                if (quota.get(m) > out.get(m).size() && g > gap) {
                    gap = g;
                    pick = m;
                }
            }
            if (pick == null) pick = mine.get(0);
            out.get(pick).add(b);
        }
        for (List<Bot> l : out.values()) l.sort(Comparator.comparingDouble((Bot b) -> -scores.get(b.id)));
        return out;
    }

    private static boolean hasRanged(Bot b) {
        var inv = b.entity().getInventory();
        boolean bow = false, arrows = false;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (Gear.BOW.test(s) || Gear.CROSSBOW.test(s)) bow = true;
            if (Gear.ARROW.test(s)) arrows = true;
        }
        return bow && arrows;
    }

    private static int blocks(Bot b) {
        var inv = b.entity().getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) if (Nav.BUILDING_BLOCK.test(inv.getItem(i))) n += inv.getItem(i).getCount();
        return n;
    }

    /** The sub-teams one mission needs, given who is on it. */
    private static List<SubTeam> splitFor(String team, int[] nameIdx, Mission m, List<Bot> got) {
        List<SubTeam> out = new ArrayList<>();
        int n = got.size();
        switch (m.type) {
            case SIEGE -> {
                List<Bot> pool = new ArrayList<>(got);
                List<Bot> over = new ArrayList<>(), eng = new ArrayList<>();
                if (n >= 4) {
                    // Archers to overwatch - but never the leader-grade fighters at the top.
                    for (int i = pool.size() - 1; i >= 1 && over.size() < Math.max(1, n / 4); i--) {
                        if (hasRanged(pool.get(i))) over.add(pool.remove(i));
                    }
                }
                if (n >= 5) {
                    pool.sort(Comparator.comparingInt((Bot b) -> -blocks(b)));
                    for (int i = 0; i < pool.size() && eng.size() < Math.max(1, n / 6); ) {
                        if (pool.size() > 2 && blocks(pool.get(i)) >= 8) eng.add(pool.remove(i));
                        else i++;
                    }
                    pool.sort(Comparator.comparingDouble((Bot b) -> -scores.get(b.id)));
                }
                List<List<Bot>> assault = draft(pool, Math.max(1, (int) Math.ceil(pool.size() / 6.0)));
                for (int i = 0; i < assault.size(); i++) out.add(group(team, nameIdx, m, SubTeam.Role.ASSAULT, assault.get(i), i, assault.size()));
                if (!over.isEmpty()) out.add(group(team, nameIdx, m, SubTeam.Role.OVERWATCH, sorted(over), 0, 1));
                if (!eng.isEmpty()) out.add(group(team, nameIdx, m, SubTeam.Role.ENGINEER, sorted(eng), 0, 1));
            }
            case STEALTH -> {
                int k = Math.max(1, Math.min(4, n / 2));
                List<List<Bot>> g = draft(got, k);
                for (int i = 0; i < g.size(); i++) out.add(group(team, nameIdx, m, SubTeam.Role.FLANK, g.get(i), i, g.size()));
            }
            case PROTECT -> {
                if (n >= 4) {
                    List<List<Bot>> g = draft(got, 2);
                    out.add(group(team, nameIdx, m, SubTeam.Role.SHIFT_A, g.get(0), 0, 2));
                    out.add(group(team, nameIdx, m, SubTeam.Role.SHIFT_B, g.get(1), 1, 2));
                } else {
                    out.add(group(team, nameIdx, m, SubTeam.Role.GUARD, got, 0, 1));
                }
            }
            case RAID -> chunk(out, team, nameIdx, m, got, 6, SubTeam.Role.RAIDER);
            case PATROL -> chunk(out, team, nameIdx, m, got, 3, SubTeam.Role.PATROL);
            case HUNT -> chunk(out, team, nameIdx, m, got, 5, SubTeam.Role.SWEEP);
            case FORTIFY -> {
                if (n >= 6) {
                    List<Bot> guards = new ArrayList<>(got.subList(0, n / 4));
                    List<Bot> rest = new ArrayList<>(got.subList(n / 4, n));
                    out.add(group(team, nameIdx, m, SubTeam.Role.GUARD, guards, 0, 1));
                    chunk(out, team, nameIdx, m, rest, 4, SubTeam.Role.BUILDER);
                } else {
                    out.add(group(team, nameIdx, m, SubTeam.Role.BUILDER, got, 0, 1));
                }
            }
            case GATHER -> chunk(out, team, nameIdx, m, got, 4, SubTeam.Role.GATHERER);
        }
        return out;
    }

    private static List<Bot> sorted(List<Bot> l) {
        l.sort(Comparator.comparingDouble((Bot b) -> -scores.get(b.id)));
        return l;
    }

    private static void chunk(List<SubTeam> out, String team, int[] nameIdx, Mission m, List<Bot> got, int size, SubTeam.Role role) {
        List<List<Bot>> g = draft(got, Math.max(1, (int) Math.ceil(got.size() / (double) size)));
        for (int i = 0; i < g.size(); i++) out.add(group(team, nameIdx, m, role, g.get(i), i, g.size()));
    }

    private static SubTeam group(String team, int[] nameIdx, Mission m, SubTeam.Role role, List<Bot> members, int index, int of) {
        SubTeam st = new SubTeam(team, SubTeam.NAMES[nameIdx[0]++ % SubTeam.NAMES.length]);
        st.mission = m == null ? null : m.area;
        st.role = role;
        st.index = index;
        st.of = of;
        Bot leader = members.get(0);
        for (Bot b : members) if (forcedLeaders.contains(b.id)) leader = b;
        st.leader = leader.id;
        st.leaderName = leader.name;
        st.leaderScore = scores.getOrDefault(leader.id, 0.0);
        st.members.add(leader.id);
        for (Bot b : members) if (b != leader) st.members.add(b.id);
        return st;
    }

    private static void leaderCallouts(MinecraftServer server, String team, List<SubTeam> before, List<SubTeam> after, long now) {
        for (SubTeam st : after) {
            for (SubTeam o : before) {
                if (!o.name.equals(st.name) || !java.util.Objects.equals(o.mission, st.mission) || o.role != st.role) continue;
                if (o.leader != null && !o.leader.equals(st.leader)) {
                    Bot nl = leaderOf(st);
                    Bot ol = o.leader == null ? null : PbxMod.bots().get(o.leader);
                    if (nl != null) say(server, team, st.name, nl, ol != null && !ol.alive() ? "lost " + o.leaderName + ", I'm leading " + st.name
                            : "I'll lead " + st.name, now, false);
                }
            }
            // Carry over per-group state so a replan doesn't reset a flank that already got there.
            for (SubTeam o : before) {
                if (o.name.equals(st.name) && java.util.Objects.equals(o.mission, st.mission) && o.role == st.role) {
                    st.ready = o.ready;
                    st.stage = o.stage;
                    st.heading = o.heading;
                    st.status = o.status;
                }
            }
        }
    }

    // --- posts, routes, sweep ranks --------------------------------------------------------------------

    private static ServerLevel levelOf(MinecraftServer server, Area a) {
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(a.dim)));
    }

    private static void assignPosts(MinecraftServer server, Mission m) {
        Area a = area(m.area);
        if (a == null) return;
        ServerLevel level = levelOf(server, a);
        if (level == null) return;
        List<SubTeam> sts = new ArrayList<>();
        for (SubTeam st : subteams.getOrDefault(m.team, List.of())) if (m.area.equals(st.mission)) sts.add(st);
        switch (m.type) {
            case PROTECT -> {
                // On duty: round the edge, facing out. Off duty: resting near the middle.
                List<UUID> duty = new ArrayList<>(), rest = new ArrayList<>();
                for (SubTeam st : sts) {
                    boolean on = st.role == SubTeam.Role.GUARD || (st.role == SubTeam.Role.SHIFT_A) != m.shiftB;
                    (on ? duty : rest).addAll(st.members);
                }
                put(level, a, duty, a.perimeter(duty.size(), 1.5));
                List<Vec3> inner = new ArrayList<>();
                Vec3 c = a.centre();
                for (int i = 0; i < rest.size(); i++) {
                    double ang = i * Math.PI * 2 / Math.max(1, rest.size());
                    double r = Math.min(4, Math.min(a.sizeX(), a.sizeZ()) / 4.0);
                    inner.add(new Vec3(c.x + Math.cos(ang) * r, 0, c.z + Math.sin(ang) * r));
                }
                put(level, a, rest, inner);
            }
            case FORTIFY -> {
                List<UUID> guards = new ArrayList<>();
                for (SubTeam st : sts) if (st.role == SubTeam.Role.GUARD || m.phase == Mission.Phase.SECURED) guards.addAll(st.members);
                put(level, a, guards, a.perimeter(guards.size(), 2.5));
            }
            case PATROL -> routes.computeIfAbsent(m.area.toLowerCase(Locale.ROOT), k -> {
                List<Vec3> r = new ArrayList<>();
                int n = Math.max(8, Math.min(48, (a.sizeX() + a.sizeZ()) / 4));
                for (Vec3 v : a.perimeter(n, 1.5)) r.add(a.groundVec(level, v.x, v.z));
                return r;
            });
            case HUNT -> {
                List<UUID> line = new ArrayList<>();
                for (SubTeam st : sts) line.addAll(st.members);
                for (int i = 0; i < line.size(); i++) ranks.put(line.get(i), new int[]{i, line.size()});
            }
            default -> {
            }
        }
        if (m.phase == Mission.Phase.SECURED && (m.type == MissionType.SIEGE || m.type == MissionType.STEALTH)) {
            // Taken: spread out over it and hold, a few on the edge facing out.
            List<UUID> all = new ArrayList<>();
            for (SubTeam st : sts) all.addAll(st.members);
            int edge = all.size() / 2;
            put(level, a, all.subList(0, edge), a.perimeter(edge, 2));
            put(level, a, all.subList(edge, all.size()), a.grid(all.size() - edge));
        }
    }

    private static void put(ServerLevel level, Area a, List<UUID> who, List<Vec3> spots) {
        for (int i = 0; i < who.size() && i < spots.size(); i++) {
            Vec3 s = spots.get(i);
            posts.put(who.get(i), a.groundVec(level, s.x, s.z));
        }
    }

    // --- mission update ------------------------------------------------------------------------------------

    private static boolean onTeam(Player p, String team) {
        String t = org.altarsmp.pbx.bot.Relations.teamOf(p);
        if (team.equals(t)) return true;
        return org.altarsmp.pbx.bot.Relations.any() && org.altarsmp.pbx.bot.Relations.allied(team, t);
    }

    private static boolean staged(MissionType t) {
        return t == MissionType.SIEGE || t == MissionType.STEALTH || t == MissionType.RAID;
    }

    private static void update(MinecraftServer server, Mission m, long now) {
        Area a = area(m.area);
        ServerLevel level = a == null ? null : levelOf(server, a);
        if (a == null || level == null) {
            m.active = false;
            m.status = "area missing";
            return;
        }
        List<Bot> team = new ArrayList<>();
        List<SubTeam> sts = new ArrayList<>();
        for (SubTeam st : subteams.getOrDefault(m.team, List.of())) {
            if (!m.area.equals(st.mission)) continue;
            sts.add(st);
            for (UUID id : st.members) {
                Bot b = PbxMod.bots().get(id);
                if (b != null && b.alive()) team.add(b);
            }
        }
        if (team.isEmpty()) {
            m.status = "no bots available";
            return;
        }
        // Who is in there?
        double margin = m.type == MissionType.PROTECT || m.type == MissionType.PATROL ? 6 : 3;
        int before = m.enemies.size();
        m.enemies.clear();
        for (ServerPlayer sp : level.players()) {
            if (!sp.isAlive() || sp.isSpectator() || (sp.isCreative() && PbxMod.config().ignoreCreative)) continue;
            if (onTeam(sp, m.team) || !a.contains(sp.position(), margin)) continue;
            m.enemies.add(sp.getUUID());
        }
        int inside = 0;
        float hp = 0;
        boolean hurt = false;
        for (Bot b : team) {
            BotPlayer p = b.entity();
            if (p.level() == level && a.contains(p.position(), 1)) inside++;
            hp += Math.min(1f, (p.getHealth() + p.getAbsorptionAmount()) / 20f);
            if (p.tickCount - p.getLastHurtByMobTimestamp() < 30 && p.getLastHurtByMob() != null) hurt = true;
        }
        m.membersInside = inside;
        m.members = team.size();
        float avgHp = hp / team.size();
        Bot speaker = leaderOf(sts.isEmpty() ? null : sts.get(0));
        if (speaker == null || !speaker.alive()) speaker = team.get(0);

        // Stage points (where each group gathers before going in).
        Vec3 centroid = Vec3.ZERO;
        for (Bot b : team) centroid = centroid.add(b.entity().position());
        centroid = centroid.scale(1.0 / team.size());
        for (SubTeam st : sts) st.stage = stagePoint(m, a, st, centroid, level);

        if (m.phase == Mission.Phase.TRAVEL && now - m.startedTick < 15) say(server, m.team, null, speaker, "moving out to " + a.name, now, true);

        switch (m.phase) {
            case TRAVEL, STAGE -> {
                if (!staged(m.type)) {
                    m.phase(Mission.Phase.EXECUTE, now);
                    m.status = "on station";
                    break;
                }
                int ready = 0;
                for (SubTeam st : sts) {
                    boolean was = st.ready;
                    st.ready = groupAt(st, st.stage, m.type == MissionType.STEALTH ? 6 : 9);
                    if (st.ready) ready++;
                    if (st.ready && !was) {
                        Bot l = leaderOf(st);
                        if (l != null) say(server, m.team, st.name, l, st.name + " in position", now, false);
                    }
                }
                m.phase(ready > 0 ? Mission.Phase.STAGE : Mission.Phase.TRAVEL, now);
                m.status = ready > 0 ? "staging " + ready + "/" + sts.size() : "travelling";
                long waited = now - m.phaseTick;
                boolean spotted = m.type == MissionType.STEALTH && hurt;
                if (ready == sts.size() || (ready > 0 && waited > (m.type == MissionType.STEALTH ? 1800 : 600)) || spotted) {
                    m.phase(Mission.Phase.EXECUTE, now);
                    m.go = true;
                    m.status = spotted ? "spotted - attacking" : "attacking";
                    say(server, m.team, null, speaker, spotted ? "we've been spotted, go go go!" : m.type == MissionType.STEALTH
                            ? "everyone's set... now, go!" : "push in, go go go!", now, false);
                }
            }
            case EXECUTE -> {
                m.go = true;
                share(m, team);
                switch (m.type) {
                    case SIEGE, STEALTH, RAID -> {
                        boolean clear = m.enemies.isEmpty() && inside > 0;
                        m.clearTicks = clear ? m.clearTicks + 10 : 0;
                        m.status = m.enemies.isEmpty() ? (inside > 0 ? "clearing" : "breaching") : m.enemies.size() + " enemies inside";
                        if (m.type == MissionType.RAID && (avgHp < 0.35f || m.clearTicks >= 200)) {
                            m.phase(Mission.Phase.RETURN, now);
                            m.status = "heading home";
                            say(server, m.team, null, speaker, avgHp < 0.35f ? "too hot, pull out!" : "grab what you can, we're heading home", now, false);
                        } else if (m.type != MissionType.RAID && m.clearTicks >= 100) {
                            m.phase(Mission.Phase.SECURED, now);
                            m.status = "secured";
                            say(server, m.team, null, speaker, a.name + " is ours - hold it", now, false);
                            dirty = true;
                        }
                    }
                    case PROTECT -> {
                        if (now - m.shiftTick > 2400 && sts.size() > 1) {
                            m.shiftTick = now;
                            m.shiftB = !m.shiftB;
                            say(server, m.team, null, speaker, "shift change", now, false);
                            dirty = true;
                        }
                        m.status = m.enemies.isEmpty() ? "guarding" + (sts.size() > 1 ? " (shift " + (m.shiftB ? "B" : "A") + ")" : "")
                                : "intruders: " + m.enemies.size();
                    }
                    case PATROL -> m.status = m.enemies.isEmpty() ? "patrolling" : "intruders: " + m.enemies.size();
                    case HUNT -> {
                        advanceSweep(m, a, team, level);
                        m.status = (m.enemies.isEmpty() ? "sweeping" : m.enemies.size() + " found") + " (sweep " + (m.sweeps + 1) + ")";
                    }
                    case FORTIFY -> {
                        if (m.wall == null) buildWall(m, a, level);
                        int built = 0;
                        for (BlockPos c : m.wall) if (!level.getBlockState(c).canBeReplaced()) built++;
                        m.wallBuilt = built;
                        m.claims.values().removeIf(id -> {
                            Bot b = PbxMod.bots().get(id);
                            return b == null || !b.alive();
                        });
                        m.status = "walls " + built + "/" + m.wall.size();
                        if (built >= m.wall.size()) {
                            m.phase(Mission.Phase.SECURED, now);
                            m.status = "fortified";
                            say(server, m.team, null, speaker, "wall's done, everyone on the walls", now, false);
                            dirty = true;
                        }
                    }
                    case GATHER -> m.status = "gathering";
                }
            }
            case SECURED -> {
                share(m, team);
                m.status = m.enemies.isEmpty() ? (m.type == MissionType.FORTIFY ? "fortified" : "holding") : "under attack: " + m.enemies.size();
            }
            case RETURN -> {
                int home = 0;
                for (Bot b : team) if (b.home != null && b.entity().position().distanceTo(b.home) < 8) home++;
                m.status = "returning " + home + "/" + team.size();
                if (home >= team.size() * 0.8 || now - m.phaseTick > 2400) {
                    m.phase(Mission.Phase.DONE, now);
                    m.active = false;
                    m.status = "complete (" + m.kills + " kills, " + m.losses + " lost)";
                    say(server, m.team, null, speaker, "raid complete, back home", now, false);
                    dirty = true;
                    save();
                }
            }
            default -> {
            }
        }
        if (before == 0 && !m.enemies.isEmpty() && (m.phase == Mission.Phase.SECURED || m.phase == Mission.Phase.EXECUTE)) {
            say(server, m.team, null, speaker, "contact! " + m.enemies.size() + " in " + a.name, now, false);
        }
    }

    /** Every enemy in the area is on every mission bot's list. */
    private static void share(Mission m, List<Bot> team) {
        if (m.enemies.isEmpty()) return;
        for (Bot b : team) {
            if (b.mode == Mode.PEACEFUL) continue;
            for (UUID e : m.enemies) b.brain().hunt(e, 80);
        }
    }

    private static boolean groupAt(SubTeam st, Vec3 at, double r) {
        if (at == null) return false;
        int near = 0, alive = 0;
        for (UUID id : st.members) {
            Bot b = PbxMod.bots().get(id);
            if (b == null || !b.alive()) continue;
            alive++;
            Vec3 p = b.entity().position();
            if (Math.hypot(p.x - at.x, p.z - at.z) < r) near++;
        }
        return alive > 0 && near * 2 >= alive + (alive > 2 ? 1 : 0);
    }

    private static Vec3 stagePoint(Mission m, Area a, SubTeam st, Vec3 centroid, ServerLevel level) {
        Vec3 c = a.centre();
        double half = Math.hypot(a.sizeX(), a.sizeZ()) / 2;
        double base = Math.atan2(centroid.z - c.z, centroid.x - c.x);
        switch (m.type) {
            case STEALTH -> {
                // Flanks spread round the area, the first one on the side we come from.
                double ang = base + st.index * Math.PI * 2 / Math.max(1, st.of);
                double r = half + 10;
                return a.groundVec(level, c.x + Math.cos(ang) * r, c.z + Math.sin(ang) * r);
            }
            case SIEGE, RAID -> {
                double r = half + 8;
                double side = st.role == SubTeam.Role.OVERWATCH ? 0.5 : st.role == SubTeam.Role.ENGINEER ? -0.35
                        : (st.index - (st.of - 1) / 2.0) * 0.45;
                double ang = base + side;
                double rr = st.role == SubTeam.Role.OVERWATCH ? r + 6 : r;
                return a.groundVec(level, c.x + Math.cos(ang) * rr, c.z + Math.sin(ang) * rr);
            }
            default -> {
                Vec3 e = a.nearestPoint(centroid);
                return a.groundVec(level, e.x, e.z);
            }
        }
    }

    private static void advanceSweep(Mission m, Area a, List<Bot> team, ServerLevel level) {
        int there = 0;
        for (Bot b : team) {
            Vec3 s = sweepSpot(m, a, b, level);
            Vec3 p = b.entity().position();
            if (Math.hypot(p.x - s.x, p.z - s.z) < 3.5) there++;
        }
        if (there * 10 < team.size() * 6) return;
        double len = Math.max(a.sizeX(), a.sizeZ());
        m.sweepT += m.sweepDir * Math.min(0.5, 4.0 / len);
        if (m.sweepT >= 1 || m.sweepT <= 0) {
            m.sweepT = Math.max(0, Math.min(1, m.sweepT));
            m.sweepDir = -m.sweepDir;
            m.sweeps++;
        }
    }

    // --- deliveries -------------------------------------------------------------------------------------

    private static int count(Player p, Predicate<ItemStack> kind) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && kind.test(s)) n += s.getCount();
        }
        return n;
    }

    /** Who is short of what, and which mate with spare brings it. */
    private static void planDeliveries(Map<String, List<Bot>> teams, long now) {
        deliveries.values().removeIf(d -> d.until < now);
        Set<UUID> busy = new HashSet<>();
        for (Delivery d : deliveries.values()) busy.add(d.to);
        for (List<Bot> team : teams.values()) {
            if (team.size() < 2) continue;
            for (Bot need : team) {
                if (busy.contains(need.id)) continue;
                BotPlayer np = need.entity();
                for (int k = 0; k < KINDS.length; k++) {
                    boolean wants = switch (k) {
                        case 0 -> count(np, Gear.GAPPLE) == 0;
                        case 1 -> count(np, Gear.FOOD) == 0 && np.getFoodData().getFoodLevel() < 18;
                        case 2 -> count(np, Gear.ARROW) == 0 && (count(np, Gear.BOW) > 0 || count(np, Gear.CROSSBOW) > 0);
                        case 3 -> count(np, Nav.BUILDING_BLOCK) < 8 && needsBlocks(need);
                        default -> count(np, Gear.SPLASH_HEAL) == 0 && np.getHealth() < 12;
                    };
                    if (!wants) continue;
                    Bot donor = null;
                    double bd = 48 * 48;
                    for (Bot d : team) {
                        if (d == need || deliveries.containsKey(d.id) || d.brain().target() != null) continue;
                        BotPlayer dp = d.entity();
                        if (dp.level() != np.level() || count(dp, KINDS[k]) <= KEEP[k] + 1) continue;
                        double dist = dp.distanceToSqr(np);
                        if (dist < bd) {
                            bd = dist;
                            donor = d;
                        }
                    }
                    if (donor == null) continue;
                    deliveries.put(donor.id, new Delivery(need.id, k, now + 400));
                    busy.add(need.id);
                    break;
                }
            }
        }
    }

    private static boolean needsBlocks(Bot b) {
        SubTeam st = byBot.get(b.id);
        if (st == null) return false;
        return st.role == SubTeam.Role.ENGINEER || st.role == SubTeam.Role.BUILDER
                || (st.mission != null && mission(st.mission) != null && mission(st.mission).travel == Travel.FRANTIC);
    }

    // --- gear score -------------------------------------------------------------------------------------------

    private static double itemScore(ItemStack s) {
        if (s.isEmpty()) return 0;
        String path = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        double tier = path.startsWith("netherite_") ? 5 : path.startsWith("diamond_") ? 4 : path.startsWith("iron_") ? 3
                : path.startsWith("golden_") || path.startsWith("chainmail_") ? 2 : path.equals("mace") || path.equals("trident") ? 4.5
                : path.startsWith("leather_") || path.startsWith("wooden_") || path.startsWith("stone_") ? 1 : 0.5;
        int ench = 0;
        for (var e : s.getEnchantments().entrySet()) ench += e.getIntValue();
        return tier + ench * 0.6;
    }

    /**
     * How strong a bot's kit is - the leader pick. Netherite and diamond armour,
     * enchantment levels, the best weapon, a mace, totems, skill and kills.
     */
    public static double gearScore(Bot b) {
        BotPlayer p = b.entity();
        if (p == null) return 0;
        double s = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            s += itemScore(p.getItemBySlot(slot));
        }
        double weapon = 0;
        int totems = Gear.TOTEM.test(p.getOffhandItem()) ? 1 : 0;
        boolean mace = false, ranged = false;
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack it = inv.getItem(i);
            if (it.isEmpty()) continue;
            if (Gear.MELEE.test(it)) weapon = Math.max(weapon, itemScore(it));
            if (Gear.MACE.test(it)) mace = true;
            if (Gear.TOTEM.test(it)) totems += it.getCount();
            if (Gear.BOW.test(it) || Gear.CROSSBOW.test(it)) ranged = true;
        }
        s += weapon * 1.5 + (mace ? 6 : 0) + Math.min(4, totems) * 1.5 + (ranged ? 1 : 0);
        s += b.difficulty.ordinal() * 2 + Math.min(5, b.stats.kills * 0.05);
        return Math.round(s * 10) / 10.0;
    }

    // --- events --------------------------------------------------------------------------------------------------

    public static void onDeath(Bot b) {
        SubTeam st = byBot.get(b.id);
        if (st == null) return;
        if (st.mission != null) {
            Mission m = mission(st.mission);
            if (m != null && m.active) m.losses++;
        }
        MinecraftServer server = PbxMod.bots().server();
        if (server == null) return;
        // A mate nearby calls it, and the group goes after whoever did it.
        LivingEntity killer = b.entity() == null ? null : b.entity().getLastHurtByMob();
        boolean called = false;
        List<UUID> group = new ArrayList<>(st.members);
        if (st.leader != null) group.add(st.leader);
        for (UUID id : group) {
            Bot o = PbxMod.bots().get(id);
            if (o == null || o == b || !o.alive()) continue;
            if (!called) {
                String who = killer instanceof Player pk ? pk.getGameProfile().name() : null;
                say(server, b.team, st.name, o, b.name + " is down!" + (who != null ? " " + who + " got them!" : ""), server.getTickCount(), false);
                called = true;
            }
            if (killer instanceof Player && killer.isAlive() && killer.level() == o.entity().level()
                    && killer.distanceToSqr(o.entity()) < 40 * 40) {
                o.brain().hunt(killer.getUUID(), 200);
            }
        }
        dirty = true;
    }

    public static void onKill(Bot killer) {
        SubTeam st = byBot.get(killer.id);
        if (st == null || st.mission == null) return;
        Mission m = mission(st.mission);
        if (m != null && m.active) m.kills++;
    }

    // --- callouts --------------------------------------------------------------------------------------------------

    /**
     * Team chat: real players on the team hear it, and so do operators (the
     * commander who sent the team out) unless missionCallouts is "team" or "off".
     */
    public static void say(MinecraftServer server, String team, String group, Bot speaker, String line, long now, boolean once) {
        String mode = PbxMod.config().missionCallouts;
        if ("off".equalsIgnoreCase(mode) || !PbxMod.config().chatter || speaker == null) return;
        String key = team + "|" + line;
        Long last = lastCallout.get(key);
        if (last != null && now - last < (once ? 600 : 100)) return;
        lastCallout.put(key, now);
        if (lastCallout.size() > 256) lastCallout.values().removeIf(t -> now - t > 1200);
        Component msg = Component.literal("[" + team + (group == null ? "" : " > " + group) + "] <" + speaker.name + "> " + line);
        boolean ops = !"team".equalsIgnoreCase(mode);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p instanceof BotPlayer) continue;
            boolean onTeam = p.getTeam() != null && p.getTeam().getName().equals(team);
            if (onTeam || (ops && PbxNet.allowed(p))) p.sendSystemMessage(msg);
        }
    }

    // --- outlines ------------------------------------------------------------------------------------------------------

    private static void particles(MinecraftServer server, long now) {
        Iterator<Showing> it = showing.iterator();
        while (it.hasNext()) {
            Showing s = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(s.player);
            if (p == null || now > s.until) {
                it.remove();
                continue;
            }
            ServerLevel lvl = (ServerLevel) p.level();
            Area a = s.area == null ? null : area(s.area);
            if (a != null && !a.dim.equals(lvl.dimension().identifier().toString())) continue;
            int x0 = Math.min(s.a.getX(), s.b.getX()), x1 = Math.max(s.a.getX(), s.b.getX()) + 1;
            int y0 = Math.min(s.a.getY(), s.b.getY()), y1 = Math.max(s.a.getY(), s.b.getY()) + 1;
            int z0 = Math.min(s.a.getZ(), s.b.getZ()), z1 = Math.max(s.a.getZ(), s.b.getZ()) + 1;
            double len = 4.0 * ((x1 - x0) + (y1 - y0) + (z1 - z0));
            double step = Math.max(1, len / 360);
            var type = s.area == null ? ParticleTypes.FLAME : ParticleTypes.END_ROD;
            int[][] edges = {{0, 0, 0, 1, 0, 0}, {0, 1, 0, 1, 1, 0}, {0, 0, 1, 1, 0, 1}, {0, 1, 1, 1, 1, 1},
                    {0, 0, 0, 0, 1, 0}, {1, 0, 0, 1, 1, 0}, {0, 0, 1, 0, 1, 1}, {1, 0, 1, 1, 1, 1},
                    {0, 0, 0, 0, 0, 1}, {1, 0, 0, 1, 0, 1}, {0, 1, 0, 0, 1, 1}, {1, 1, 0, 1, 1, 1}};
            for (int[] e : edges) {
                double ax = e[0] == 0 ? x0 : x1, ay = e[1] == 0 ? y0 : y1, az = e[2] == 0 ? z0 : z1;
                double bx = e[3] == 0 ? x0 : x1, by = e[4] == 0 ? y0 : y1, bz = e[5] == 0 ? z0 : z1;
                double l = Math.max(Math.abs(bx - ax), Math.max(Math.abs(by - ay), Math.abs(bz - az)));
                for (double t = 0; t <= l; t += step) {
                    double f = l == 0 ? 0 : t / l;
                    double x = ax + (bx - ax) * f, y = ay + (by - ay) * f, z = az + (bz - az) * f;
                    if (p.distanceToSqr(x, y, z) > 160 * 160) continue;
                    lvl.sendParticles(p, type, true, false, x, y, z, 1, 0, 0, 0, 0);
                }
            }
        }
    }

    // --- menu snapshot ------------------------------------------------------------------------------------------------

    public static void snapshot(JsonObject root, ServerPlayer viewer, MinecraftServer server) {
        JsonArray types = new JsonArray();
        for (MissionType t : MissionType.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", t.name());
            o.addProperty("label", t.label);
            o.addProperty("desc", t.description);
            types.add(o);
        }
        root.add("missionTypes", types);
        JsonArray travels = new JsonArray();
        for (Travel t : Travel.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", t.name());
            o.addProperty("label", t.label);
            o.addProperty("desc", t.description);
            travels.add(o);
        }
        root.add("travels", travels);

        JsonArray ar = new JsonArray();
        for (Area a : areas.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", a.name);
            o.addProperty("dim", a.dim.replace("minecraft:", ""));
            o.addProperty("min", a.minX + " " + a.minY + " " + a.minZ);
            o.addProperty("max", a.maxX + " " + a.maxY + " " + a.maxZ);
            o.addProperty("size", a.sizeX() + "x" + a.sizeY() + "x" + a.sizeZ());
            Vec3 c = a.centre();
            o.addProperty("cx", (int) c.x);
            o.addProperty("cy", (int) c.y);
            o.addProperty("cz", (int) c.z);
            if (viewer != null && viewer.level().dimension().identifier().toString().equals(a.dim)) {
                o.addProperty("dist", (int) viewer.position().distanceTo(c));
            }
            Mission m = mission(a.name);
            if (m != null) {
                JsonObject mo = new JsonObject();
                mo.addProperty("team", m.team);
                mo.addProperty("type", m.type.name());
                mo.addProperty("travel", m.travel.name());
                mo.addProperty("active", m.active);
                mo.addProperty("phase", m.phase.name());
                mo.addProperty("status", m.status);
                mo.addProperty("enemies", m.enemies.size());
                mo.addProperty("members", m.members);
                mo.addProperty("inside", m.membersInside);
                mo.addProperty("kills", m.kills);
                mo.addProperty("losses", m.losses);
                o.add("mission", mo);
            }
            ar.add(o);
        }
        root.add("areas", ar);

        Map<String, int[]> counts = new LinkedHashMap<>();
        for (Bot b : PbxMod.bots().all()) {
            if (b.team == null || b.team.isEmpty()) continue;
            int[] c = counts.computeIfAbsent(b.team, k -> new int[2]);
            c[0]++;
            if (b.alive()) c[1]++;
        }
        JsonArray teams = new JsonArray();
        for (var e : counts.entrySet()) {
            String t = e.getKey();
            JsonObject o = new JsonObject();
            o.addProperty("name", t);
            o.addProperty("members", e.getValue()[0]);
            o.addProperty("alive", e.getValue()[1]);
            o.addProperty("leader", teamLeader(t));
            var pt = server.getScoreboard().getPlayerTeam(t);
            o.addProperty("colour", pt == null ? "white" : pt.getColor().map(net.minecraft.world.scores.TeamColor::getSerializedName).orElse("white"));
            o.addProperty("strategy", org.altarsmp.pbx.ai.team.Squads.forcedFor(t).name());
            String live = "";
            for (var s : org.altarsmp.pbx.ai.team.Squads.all()) if (s.label.equals(t)) live = s.strategy.name();
            o.addProperty("live", live);
            o.addProperty("split", splitOf(t));
            JsonArray ms = new JsonArray();
            for (Mission m : missions.values()) if (m.team.equals(t)) ms.add(m.area + (m.active ? "*" : ""));
            o.add("missions", ms);
            JsonArray al = new JsonArray(), en = new JsonArray();
            org.altarsmp.pbx.bot.Relations.with(t, org.altarsmp.pbx.bot.Relations.Stance.ALLY).forEach(al::add);
            org.altarsmp.pbx.bot.Relations.with(t, org.altarsmp.pbx.bot.Relations.Stance.HOSTILE).forEach(en::add);
            o.add("allies", al);
            o.add("enemies", en);
            teams.add(o);
        }
        root.add("teams", teams);

        JsonArray subs = new JsonArray();
        for (var e : subteams.entrySet()) {
            for (SubTeam st : e.getValue()) {
                JsonObject o = new JsonObject();
                o.addProperty("team", st.team);
                o.addProperty("name", st.name);
                o.addProperty("mission", st.mission == null ? "" : st.mission);
                o.addProperty("role", st.role.label);
                o.addProperty("leader", st.leaderName);
                o.addProperty("score", st.leaderScore);
                o.addProperty("ready", st.ready);
                JsonArray mem = new JsonArray();
                for (UUID id : st.members) {
                    Bot b = PbxMod.bots().get(id);
                    if (b == null) continue;
                    JsonObject mo = new JsonObject();
                    mo.addProperty("name", b.name);
                    mo.addProperty("alive", b.alive());
                    mo.addProperty("hp", b.alive() ? b.entity().getHealth() : 0);
                    mo.addProperty("score", score(b));
                    mo.addProperty("busy", b.brain().target() == null ? b.brain().activity() : "fighting " + b.brain().target().getName().getString());
                    mem.add(mo);
                }
                o.add("members", mem);
                subs.add(o);
            }
        }
        root.add("subteams", subs);
        if (viewer != null) {
            BlockPos[] s = selections.get(viewer.getUUID());
            root.addProperty("pos1", s == null || s[0] == null ? "" : s[0].getX() + " " + s[0].getY() + " " + s[0].getZ());
            root.addProperty("pos2", s == null || s[1] == null ? "" : s[1].getX() + " " + s[1].getY() + " " + s[1].getZ());
        }
    }

    /** A bot was removed for good: drop everything kept about it. */
    public static void forget(Bot b) {
        forcedLeaders.remove(b.id);
        byBot.remove(b.id);
        scores.remove(b.id);
        scoreAt.remove(b.id);
        dirty = true;
    }

    public static void clear() {
        subteams.clear();
        byBot.clear();
        deliveries.clear();
        showing.clear();
    }
}
