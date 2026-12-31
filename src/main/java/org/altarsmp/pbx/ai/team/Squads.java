package org.altarsmp.pbx.ai.team;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.Brain;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Mode;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.core.BotPlayer;
import org.altarsmp.pbx.util.Gear;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Team play. Bots on the same team (or with the same owner) form a squad;
 * twice a second the squad looks at the whole fight and picks a strategy the
 * way a team in voice chat would:
 * <ul>
 * <li><b>FOCUS</b> - several enemies: everyone on the weakest one, capped so
 * the rest are still covered.</li>
 * <li><b>PINCER</b> - one enemy, three or more of us: surround them, each bot
 * holding its own angle so they can only face one of us.</li>
 * <li><b>PEEL</b> - a teammate is low and being chased: whoever is free turns
 * on the chaser.</li>
 * <li><b>REGROUP</b> - outnumbered, hurt and spread out: fall back together
 * before re-engaging.</li>
 * </ul>
 * Roles come from gear: one in three bots with a bow or crossbow plays ranger
 * from the back. A hit on any member puts the attacker on everyone's list, so
 * neutral squads defend each other. All of it is computed once per squad, not
 * per bot, so it stays cheap with hundreds of bots.
 */
public final class Squads {

    public enum Strategy { IDLE, SPREAD, FOCUS, PINCER, PEEL, REGROUP, AUTO }

    public enum Role { FIGHTER, RANGER, FLANKER }

    public static final class Squad {
        public final String key;
        public final String label;
        public final List<Bot> members = new ArrayList<>();
        public Strategy strategy = Strategy.IDLE;
        public UUID focus;
        public String focusName = "";
        public UUID peelTarget;
        /** Who is holding the front while the others go round. */
        UUID bait;
        public String peelFor = "";
        public Vec3 centroid = Vec3.ZERO;
        public Bot leader;
        public int regroupTicks;
        public int enemies;
        final Map<UUID, Role> roles = new HashMap<>();
        final Map<UUID, Double> slots = new HashMap<>();
        long lastCallout = -10_000;
        Strategy lastStrategy = Strategy.IDLE;
        UUID lastFocus;

        Squad(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    private static final Map<String, Squad> squads = new HashMap<>();
    private static final Map<UUID, Squad> byBot = new HashMap<>();
    private static final Map<String, Strategy> forced = new HashMap<>();
    private static final Map<UUID, Long> alertCooldown = new HashMap<>();

    private Squads() {
    }

    // --- membership ------------------------------------------------------------------------

    static String keyOf(Bot b) {
        if (b.team != null && !b.team.isEmpty()) return "t:" + b.team;
        if (b.owner != null) return "o:" + b.owner;
        // No team, but bots don't fight each other: whoever is on the same player works together.
        if (PbxMod.config().packTactics && !PbxMod.config().botsFightBots && b.brain().target() instanceof ServerPlayer sp && !(sp instanceof BotPlayer))
            return "p:" + sp.getUUID();
        return null;
    }

    /** Friends: same team, same owner, our owner, or a scoreboard ally. */
    public static boolean allied(Bot bot, LivingEntity e) {
        if (e == null || bot == null) return false;
        BotPlayer self = bot.entity();
        if (e == self) return false;
        if (e instanceof BotPlayer ob && ob.bot() != null) {
            Bot o = ob.bot();
            if (!bot.team.isEmpty() && bot.team.equals(o.team)) return true;
            if (!bot.team.isEmpty() && org.altarsmp.pbx.bot.Relations.any() && org.altarsmp.pbx.bot.Relations.allied(bot.team, o.team)) return true;
            return bot.owner != null && bot.owner.equals(o.owner);
        }
        if (e instanceof Player pl) {
            if (bot.owner != null && bot.owner.equals(pl.getUUID())) return true;
            if (!bot.team.isEmpty() && org.altarsmp.pbx.bot.Relations.any() && org.altarsmp.pbx.bot.Relations.allied(bot.team, org.altarsmp.pbx.bot.Relations.teamOf(pl))) return true;
            return self != null && self.isAlliedTo(pl);
        }
        return false;
    }

    public static Squad of(Bot b) {
        return byBot.get(b.id);
    }

    public static java.util.Collection<Squad> all() {
        return squads.values();
    }

    public static void force(String team, Strategy s) {
        if (s == null || s == Strategy.AUTO) forced.remove(team.toLowerCase(Locale.ROOT));
        else forced.put(team.toLowerCase(Locale.ROOT), s);
    }

    public static Strategy forcedFor(String team) {
        return forced.getOrDefault(team.toLowerCase(Locale.ROOT), Strategy.AUTO);
    }

    // --- per-bot queries (cheap map reads) -------------------------------------------------------

    private static boolean coordinated(Bot b) {
        Squad s = byBot.get(b.id);
        return s != null && s.members.size() > 1 && b.has(Style.TEAMWORK) && PbxMod.config().botsTeamwork;
    }

    public static Strategy strategy(Bot b) {
        return coordinated(b) ? byBot.get(b.id).strategy : Strategy.SPREAD;
    }

    public static UUID focus(Bot b) {
        if (!coordinated(b)) return null;
        Squad s = byBot.get(b.id);
        return s.strategy == Strategy.FOCUS || s.strategy == Strategy.PINCER ? s.focus : null;
    }

    public static UUID peelTarget(Bot b) {
        if (!coordinated(b)) return null;
        Squad s = byBot.get(b.id);
        return s.strategy == Strategy.PEEL ? s.peelTarget : null;
    }

    public static Role role(Bot b) {
        if (!coordinated(b)) return Role.FIGHTER;
        return byBot.get(b.id).roles.getOrDefault(b.id, Role.FIGHTER);
    }

    /** Surround angle (radians, around the target) this bot should hold, or NaN. */
    public static double slot(Bot b) {
        if (!coordinated(b)) return Double.NaN;
        Double a = byBot.get(b.id).slots.get(b.id);
        return a == null ? Double.NaN : a;
    }

    /** Where to fall back to, or null. */
    public static Vec3 regroupPoint(Bot b) {
        if (!coordinated(b)) return null;
        Squad s = byBot.get(b.id);
        return s.strategy == Strategy.REGROUP ? s.centroid : null;
    }

    /** The squad leader's position for pack roaming, or null if we lead (or have no squad). */
    public static Vec3 packAnchor(Bot b) {
        Squad s = byBot.get(b.id);
        if (s == null || s.leader == null || s.leader == b || !b.has(Style.TEAMWORK)) return null;
        BotPlayer lp = s.leader.entity();
        BotPlayer me = b.entity();
        if (lp == null || me == null || lp.level() != me.level() || !s.leader.alive()) return null;
        return lp.position();
    }

    /** Alive squad mates within {@code r} blocks (not us). */
    public static List<Bot> mates(Bot b, double r) {
        Squad s = byBot.get(b.id);
        BotPlayer me = b.entity();
        if (s == null || me == null) return List.of();
        List<Bot> out = new ArrayList<>(4);
        double r2 = r * r;
        for (Bot m : s.members) {
            if (m == b || !m.alive()) continue;
            BotPlayer mp = m.entity();
            if (mp.level() == me.level() && mp.distanceToSqr(me) < r2) out.add(m);
        }
        return out;
    }

    public static String describe(Bot b) {
        Squad s = byBot.get(b.id);
        if (s == null || s.members.size() < 2) return "";
        String role = role(b).name().toLowerCase(Locale.ROOT);
        return switch (s.strategy) {
            case FOCUS -> "squad: focus " + s.focusName + " (" + role + ")";
            case PINCER -> "squad: pincer " + s.focusName + " (" + role + ")";
            case PEEL -> "squad: peel for " + s.peelFor;
            case REGROUP -> "squad: regroup";
            case SPREAD -> "squad: " + role;
            default -> "squad of " + s.members.size();
        };
    }

    // --- shared threats -------------------------------------------------------------------------

    /** A member was hit: the attacker goes on every nearby mate's list (neutral squads defend each other). */
    public static void alert(Bot victim, LivingEntity attacker) {
        if (attacker == null || allied(victim, attacker) || !victim.has(Style.TEAMWORK) || !PbxMod.config().botsTeamwork) return;
        Squad s = byBot.get(victim.id);
        BotPlayer vp = victim.entity();
        if (vp == null) return;
        boolean allies = !victim.team.isEmpty() && org.altarsmp.pbx.bot.Relations.any() && !org.altarsmp.pbx.bot.Relations.with(victim.team, org.altarsmp.pbx.bot.Relations.Stance.ALLY).isEmpty();
        if ((s == null || s.members.size() < 2) && !allies) return;
        long now = vp.level().getServer().getTickCount();
        Long until = alertCooldown.get(attacker.getUUID());
        if (until != null && until > now) return;          // once a second per attacker is plenty
        alertCooldown.put(attacker.getUUID(), now + 20);
        // Allied teams nearby come to help.
        if (allies) {
            for (Bot m : PbxMod.bots().all()) {
                if (m.team.isEmpty() || m.team.equals(victim.team) || !m.alive()) continue;
                if (!org.altarsmp.pbx.bot.Relations.allied(victim.team, m.team)) continue;
                if (m.mode == Mode.PEACEFUL || m.mode == Mode.DUELIST || m.mode == Mode.CIVILIAN) continue;
                BotPlayer mp = m.entity();
                if (mp.level() != vp.level() || mp.distanceToSqr(vp) > 24 * 24) continue;
                if (allied(m, attacker)) continue;
                m.brain().hunt(attacker.getUUID(), 200);
            }
        }
        if (s == null || s.members.size() < 2) return;
        for (Bot m : s.members) {
            if (m == victim || !m.alive() || !m.has(Style.TEAMWORK)) continue;
            if (m.mode == Mode.PEACEFUL || m.mode == Mode.DUELIST) continue;
            BotPlayer mp = m.entity();
            if (mp.level() != vp.level() || mp.distanceToSqr(vp) > 32 * 32) continue;
            m.brain().hunt(attacker.getUUID(), 300);
        }
    }

    // --- the squad think (every 10 ticks) ---------------------------------------------------------

    public static void tick(MinecraftServer server, java.util.Collection<Bot> bots) {
        long now = server.getTickCount();
        if (now % 10 != 0) return;
        if (now % 200 == 0) alertCooldown.values().removeIf(t -> t < now);
        for (Squad s : squads.values()) s.members.clear();
        byBot.clear();
        for (Bot b : bots) {
            if (!b.alive()) continue;
            String k = keyOf(b);
            if (k == null) continue;
            Squad s = squads.computeIfAbsent(k, kk -> new Squad(kk, kk.startsWith("t:") ? kk.substring(2) : kk.startsWith("p:") ? "pack" : ownerName(server, b.owner)));
            s.members.add(b);
            byBot.put(b.id, s);
        }
        squads.values().removeIf(s -> s.members.isEmpty());
        for (Squad s : squads.values()) think(server, s, now);
        queue(bots);
    }

    /**
     * Who gets to swing. Per target, the bots on it are ranked by distance; whoever already has a place
     * keeps it unless they fall well behind, so the front row doesn't flicker.
     */
    private static void queue(java.util.Collection<Bot> bots) {
        int seats = PbxMod.config().maxMeleeAttackers;
        if (seats <= 0) return;
        Map<LivingEntity, List<Bot>> on = new java.util.IdentityHashMap<>();
        for (Bot b : bots) {
            if (!b.alive()) continue;
            LivingEntity t = b.brain().target();
            if (t == null) b.brain().rank = 0;
            else on.computeIfAbsent(t, k -> new ArrayList<>(4)).add(b);
        }
        for (var e : on.entrySet()) {
            List<Bot> l = e.getValue();
            if (l.size() <= seats) {
                for (Bot b : l) b.brain().rank = 0;
                continue;
            }
            Vec3 at = e.getKey().position();
            Map<Bot, Double> d = new java.util.IdentityHashMap<>();
            for (Bot b : l) {
                double hp = hp(b.entity());
                d.put(b, b.entity().position().distanceTo(at) - (b.brain().rank < seats ? 2.5 : 0) + (hp < 8 ? 4 : 0));
            }
            l.sort(Comparator.comparingDouble(d::get));
            for (int i = 0; i < l.size(); i++) l.get(i).brain().rank = i;
        }
    }

    private static String ownerName(MinecraftServer server, UUID owner) {
        ServerPlayer p = owner == null ? null : server.getPlayerList().getPlayer(owner);
        return p != null ? p.getGameProfile().name() + "'s bots" : "companions";
    }

    private static float hp(LivingEntity e) {
        return e.getHealth() + e.getAbsorptionAmount();
    }

    private static void think(MinecraftServer server, Squad s, long now) {
        s.members.sort(Comparator.comparing(b -> b.id));
        s.leader = s.members.get(0);
        s.roles.clear();
        s.slots.clear();
        if (s.members.size() < 2) {
            s.strategy = Strategy.IDLE;
            return;
        }
        double cx = 0, cy = 0, cz = 0;
        List<Bot> fighting = new ArrayList<>();
        Map<UUID, LivingEntity> enemies = new HashMap<>();
        float hpSum = 0;
        for (Bot m : s.members) {
            BotPlayer p = m.entity();
            cx += p.getX();
            cy += p.getY();
            cz += p.getZ();
            hpSum += Math.min(1f, hp(p) / 20f);
            LivingEntity t = m.brain().target();
            Brain.State st = m.brain().state();
            if (t != null && (st == Brain.State.FIGHT || st == Brain.State.MOB || st == Brain.State.RETREAT)) {
                fighting.add(m);
                enemies.put(t.getUUID(), t);
            }
        }
        int n = s.members.size();
        s.centroid = new Vec3(cx / n, cy / n, cz / n);
        float avgHp = hpSum / n;
        s.enemies = enemies.size();
        if (fighting.isEmpty()) {
            s.strategy = Strategy.IDLE;
            s.focus = null;
            s.regroupTicks = 0;
            s.lastStrategy = Strategy.IDLE;
            return;
        }
        double spread = 0;
        for (Bot m : fighting) spread = Math.max(spread, m.entity().position().distanceTo(s.centroid));

        // Who is being chased while low?
        UUID peel = null;
        String peelFor = "";
        for (Bot m : s.members) {
            BotPlayer p = m.entity();
            if (hp(p) >= 9) continue;
            LivingEntity by = p.getLastHurtByMob();
            if (by == null || !by.isAlive() || allied(m, by) || p.tickCount - p.getLastHurtByMobTimestamp() > 60) continue;
            peel = by.getUUID();
            peelFor = m.name;
            enemies.putIfAbsent(peel, by);
            break;
        }

        Strategy auto;
        if (s.regroupTicks > 0) {
            s.regroupTicks -= 10;
            auto = Strategy.REGROUP;
        } else if (enemies.size() > fighting.size() * 1.5 && avgHp < 0.5f && spread > 8) {
            s.regroupTicks = 100;
            auto = Strategy.REGROUP;
        } else if (peel != null) {
            auto = Strategy.PEEL;
        } else if (enemies.size() >= 2) {
            auto = Strategy.FOCUS;
        } else if (fighting.size() >= 3) {
            auto = Strategy.PINCER;
        } else {
            auto = Strategy.SPREAD;
        }
        Strategy f = s.key.startsWith("t:") ? forcedFor(s.label) : Strategy.AUTO;
        s.strategy = f != Strategy.AUTO ? f : auto;
        s.peelTarget = peel;
        s.peelFor = peelFor;

        // Focus: the enemy that dies first - low health, close to the squad, already being hit.
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : enemies.values()) {
            int on = 0;
            for (Bot m : fighting) if (m.brain().target() == e) on++;
            double score = hp(e) + e.position().distanceTo(s.centroid) * 0.4 - on * 1.5
                    + (Gear.TOTEM.test(e.getOffhandItem()) ? 4 : 0);
            if (score < bestScore) {
                bestScore = score;
                best = e;
            }
        }
        s.focus = best == null ? null : best.getUUID();
        s.focusName = best == null ? "" : best.getName().getString();

        // Roles: up to a third of the fighters with a bow or crossbow shoot from the back.
        int rangers = 0, maxRangers = fighting.size() >= 3 ? Math.max(1, fighting.size() / 3) : 0;
        for (Bot m : fighting) {
            var inv = m.entity().getInventory();
            boolean bow = false, arrows = false;
            for (int i = 0; i < 36 && !(bow && arrows); i++) {
                var st = inv.getItem(i);
                if (Gear.BOW.test(st) || Gear.CROSSBOW.test(st)) bow = true;
                if (Gear.ARROW.test(st)) arrows = true;
            }
            if (bow && arrows && rangers < maxRangers && m.has(Style.RANGED)) {
                s.roles.put(m.id, Role.RANGER);
                rangers++;
            }
        }

        // Surround slots. The bot the target is looking at holds the front and keeps their attention;
        // the others spread evenly round the rest, in the order they already stand so nobody has to
        // cross through the target. Two bots end up front and back, three in a triangle.
        Map<LivingEntity, List<Bot>> on = new HashMap<>();
        for (Bot m : fighting) {
            if (s.roles.get(m.id) == Role.RANGER) continue;
            on.computeIfAbsent(m.brain().target(), k -> new ArrayList<>()).add(m);
        }
        for (var e : on.entrySet()) {
            List<Bot> list = e.getValue();
            if (list.size() < 2) continue;
            Vec3 t = e.getKey().position();
            list.sort(Comparator.comparingDouble(m -> Math.atan2(m.entity().getZ() - t.z, m.entity().getX() - t.x)));
            Vec3 look = e.getKey().getLookAngle();
            double facing = Math.atan2(look.z, look.x);
            int front = 0;
            double closest = 9;
            for (int i = 0; i < list.size(); i++) {
                double a = Math.atan2(list.get(i).entity().getZ() - t.z, list.get(i).entity().getX() - t.x);
                double off = Math.abs(Math.atan2(Math.sin(a - facing), Math.cos(a - facing)))
                        - (list.get(i).id.equals(s.bait) ? 0.6 : 0);
                if (off < closest) {
                    closest = off;
                    front = i;
                }
            }
            s.bait = list.get(front).id;
            double a0 = Math.atan2(list.get(front).entity().getZ() - t.z, list.get(front).entity().getX() - t.x);
            int seats = Math.min(list.size(), Math.max(2, PbxMod.config().maxMeleeAttackers <= 0 ? list.size() : PbxMod.config().maxMeleeAttackers));
            double step = Math.PI * 2 / seats;
            for (int i = 0; i < list.size(); i++) {
                Bot m = list.get((front + i) % list.size());
                s.slots.put(m.id, a0 + step * (i % seats));
                if (i > 0) s.roles.putIfAbsent(m.id, Role.FLANKER);
            }
        }

        callouts(server, s, now);
        s.lastStrategy = s.strategy;
        s.lastFocus = s.focus;
    }

    // --- callouts --------------------------------------------------------------------------------

    private static void callouts(MinecraftServer server, Squad s, long now) {
        if (!PbxMod.config().chatter || now - s.lastCallout < 160) return;
        String line = null;
        if (s.strategy != s.lastStrategy) {
            line = switch (s.strategy) {
                case FOCUS -> "focus " + s.focusName;
                case PINCER -> "surround " + s.focusName;
                case PEEL -> "peel for " + s.peelFor + "!";
                case REGROUP -> "regroup, back to me";
                default -> null;
            };
        } else if (s.strategy == Strategy.FOCUS && s.focus != null && !s.focus.equals(s.lastFocus)) {
            line = "switch to " + s.focusName;
        }
        if (line == null) return;
        Bot speaker = null;
        for (Bot m : s.members) if (m.chatter) {
            speaker = m;
            break;
        }
        if (speaker == null) return;
        s.lastCallout = now;
        say(server, s, speaker, line);
    }

    /** Team chat: only real players on the same team (or the owner) hear it. */
    public static void say(MinecraftServer server, Squad s, Bot speaker, String line) {
        if (!PbxMod.config().chatter) return;
        Component msg = Component.literal("[" + s.label + "] <" + speaker.name + "> " + line);
        Set<UUID> sent = new HashSet<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p instanceof BotPlayer) continue;
            boolean hears = s.key.startsWith("t:") ? p.getTeam() != null && p.getTeam().getName().equals(s.label)
                    : s.key.equals("o:" + p.getUUID());
            if (hears && sent.add(p.getUUID())) p.sendSystemMessage(msg);
        }
    }

    public static void clear() {
        squads.clear();
        byBot.clear();
        alertCooldown.clear();
    }
}
