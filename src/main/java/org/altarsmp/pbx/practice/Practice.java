package org.altarsmp.pbx.practice;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.BotManager;
import org.altarsmp.pbx.bot.Difficulty;
import org.altarsmp.pbx.bot.Mode;
import org.altarsmp.pbx.core.BotPlayer;
import org.altarsmp.pbx.kit.Kits;
import org.altarsmp.pbx.net.PbxNet;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Practice sessions: one player, one drill, bots that exist only for it. The player's
 * inventory, health and position are put away at the start and given back at the end -
 * nobody really dies in here, and nothing from outside can interfere.
 */
public final class Practice {
    private Practice() {
    }

    private enum Phase { COUNTDOWN, LIVE, BREAK }

    /** What the last session came to; the menu shows it as a results page. */
    public record Line(String label, String value) {
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static final double FAR_HIT = 2.5;

    public static boolean any() {
        return !SESSIONS.isEmpty();
    }

    public static boolean active(ServerPlayer p) {
        return SESSIONS.containsKey(p.getUUID());
    }

    private static final class Session {
        ServerPlayer player;
        Drill drill;
        String kit;
        Difficulty difficulty;
        double skill;
        boolean adaptive;
        int need;
        Arena arena;
        Vec3 start;
        float startYaw;
        List<ItemStack> loadout;
        final List<Bot> bots = new ArrayList<>();
        final List<Bot> leaving = new ArrayList<>();
        Phase phase = Phase.COUNTDOWN;
        long phaseAt, liveAt, began;
        int round = 1, wins, losses, wave = 1;
        String endNote = "";
        // --- what the trainee did ---
        int swings, hits, crits, farHits, blocked, hitsTaken, combo, bestCombo, shields, pops, kills;
        double dealt, taken, reachSum, bestReach, bestSmash;
        boolean critNext, shieldWasDown;
        double reachNext;
        // --- re-totem ---
        long nextPop = -1, poppedAt = -1;
        int measured;
        double totemMs, bestTotem = Double.MAX_VALUE;
        int runnerTime = -1;
    }

    // --- starting and stopping --------------------------------------------------------------

    /** @return an error for the player, or null when the session is on */
    public static String start(ServerPlayer p, Drill drill, String kit, Difficulty difficulty, int rounds, boolean arena, boolean adaptive) {
        if (p instanceof BotPlayer) return "Bots can't practise.";
        if (!p.isAlive()) return "You have to be alive for that.";
        stop(p, null);
        String k = kit == null || kit.isEmpty() ? drill.kit : kit.toLowerCase(Locale.ROOT);
        if (!k.equals("mine") && !PbxMod.kits().exists(k)) return "No kit called " + k + ".";
        MinecraftServer server = p.level().getServer();
        long now = server.getTickCount();
        Session s = new Session();
        s.player = p;
        s.drill = drill;
        s.kit = k;
        s.difficulty = difficulty == null ? Difficulty.NORMAL : difficulty;
        s.skill = s.difficulty.ordinal();
        s.adaptive = adaptive;
        s.need = Math.max(1, Math.min(15, rounds) / 2 + 1);
        s.began = now;
        s.start = p.position();
        s.startYaw = p.getYRot();
        ServerLevel level = p.level();
        if (arena) s.arena = Arena.build(level, p.blockPosition(), k.contains("crystal") || k.contains("anchor"));
        try {
            Backup.save(p, s.arena);
        } catch (Exception e) {
            // No backup, no session: losing someone's inventory is not worth a drill.
            if (s.arena != null) s.arena.remove();
            PbxMod.LOG.warn("PBX practice: could not back up {}", p.getGameProfile().name(), e);
            return "Could not put your inventory away safely, so practice did not start.";
        }
        SESSIONS.put(p.getUUID(), s);
        if (p.getVehicle() != null) p.stopRiding();
        p.setGameMode(GameType.SURVIVAL);
        if (!k.equals("mine")) PbxMod.kits().apply(p, k);
        s.loadout = Kits.list(p);
        if (arena && s.arena == null) tell(p, "No room for the sky arena here - practising where you stand.", ChatFormatting.YELLOW);
        try {
            prepare(s, now);
        } catch (IllegalStateException e) {
            stop(p, null);
            return e.getMessage();
        }
        tell(p, drill.label + " - " + drill.hint, ChatFormatting.AQUA);
        tell(p, "/pbx practice stop ends it. Your own items are kept safe and come back afterwards.", ChatFormatting.GRAY);
        return null;
    }

    /** Ends the session and gives everything back. {@code note} null = quietly. */
    public static boolean stop(ServerPlayer p, String note) {
        Session s = SESSIONS.remove(p.getUUID());
        if (s == null) return false;
        close(s);
        if (note != null) tell(p, note, ChatFormatting.YELLOW);
        PbxNet.hud(p, new JsonObject());
        return true;
    }

    public static void stopAll() {
        flush();
        for (Session s : new ArrayList<>(SESSIONS.values())) stop(s.player, null);
        Battle.clear();
    }

    private static void close(Session s) {
        for (Bot b : s.bots) PbxMod.bots().despawn(b, true);
        for (Bot b : s.leaving) PbxMod.bots().despawn(b, true);
        s.bots.clear();
        s.leaving.clear();
        Backup.restore(s.player);
        if (s.arena != null) s.arena.remove();
    }

    // --- rounds -------------------------------------------------------------------------------

    private static void prepare(Session s, long now) {
        ServerPlayer p = s.player;
        ServerLevel level = p.level();
        if (s.arena != null) s.arena.sweep();
        Vec3 at = s.arena != null ? s.arena.corner(Math.PI, 7) : s.start;
        float yaw = s.arena != null ? -90f : s.startYaw;
        boolean first = s.phase == Phase.COUNTDOWN && s.round == 1 && s.wave == 1;
        if (s.arena != null || !first) p.teleportTo(level, at.x, at.y, at.z, java.util.Set.of(), yaw, 0f, true);
        boolean gauntlet = s.drill == Drill.GAUNTLET && s.wave > 1;
        if (!gauntlet) heal(p);
        else p.setHealth(Math.min(p.getMaxHealth(), p.getHealth() + p.getMaxHealth() * 0.6f));
        Kits.wear(p, s.loadout);
        s.combo = 0;
        s.shieldWasDown = false;

        int want = switch (s.drill) {
            case ARROWS -> 3;
            case CLUTCH -> s.wave;
            case GAUNTLET -> Math.min(10, 1 + s.wave / 2);
            default -> 1;
        };
        for (Bot b : new ArrayList<>(s.bots)) {
            if (s.bots.size() <= want && b.alive()) continue;
            s.bots.remove(b);
            PbxMod.bots().despawn(b, true);
        }
        while (s.bots.size() < want) s.bots.add(spawn(s, level, at));
        for (int i = 0; i < s.bots.size(); i++) ready(s, s.bots.get(i), i, want, at);
        s.phase = Phase.COUNTDOWN;
        s.phaseAt = now;
    }

    private static Bot spawn(Session s, ServerLevel level, Vec3 near) {
        BotManager.SpawnRequest r = new BotManager.SpawnRequest();
        r.name = "random";
        r.level = level;
        r.pos = near;
        r.kit = "none";
        r.mode = Mode.DUELIST;
        r.difficulty = s.difficulty;
        Bot b = PbxMod.bots().spawn(r);
        b.respawn = false;
        b.persistent = false;
        b.chatter = false;
        b.practice = s.player.getUUID();
        return b;
    }

    private static final String[] GAUNTLET_KITS = {"iron", "axe", "sword", "uhc", "basic-diamond", "pot", "diamond-smp", "spear", "smp", "mace", "nethop", "elytra-mace"};

    private static void ready(Session s, Bot b, int index, int of, Vec3 me) {
        BotPlayer e = b.entity();
        if (e == null) return;
        ServerLevel level = s.player.level();
        double spread = of <= 1 ? 0 : (index - (of - 1) / 2.0) * Math.min(0.5, 2.4 / of);
        Vec3 at;
        if (s.arena != null) at = s.arena.corner(spread, s.drill == Drill.ARROWS ? 13 : 7);
        else {
            double yaw = Math.toRadians(s.startYaw) + spread, d = s.drill == Drill.ARROWS ? 16 : 7;
            at = ground(level, me.add(-Math.sin(yaw) * d, 0, Math.cos(yaw) * d), me);
        }
        Vec3 look = me.subtract(at);
        float face = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
        e.teleportTo(level, at.x, at.y, at.z, java.util.Set.of(), face, 0f, true);
        e.setYHeadRot(face);
        b.home = at;
        b.dimension = level.dimension();
        b.duelOpponent = s.player.getUUID();
        b.mode = Mode.DUELIST;
        String kit = switch (s.drill) {
            case ARROWS -> "archer";
            case SHIELD -> "axe";
            case GAUNTLET -> GAUNTLET_KITS[Math.min(GAUNTLET_KITS.length - 1, (s.wave - 1) * 2 / 3 + (index % 2))];
            case RETOTEM -> "smp";
            default -> s.kit.equals("mine") ? "netherite-smp" : s.kit;
        };
        if (s.drill == Drill.GAUNTLET) b.difficulty = Difficulty.values()[Math.min(4, (s.difficulty.ordinal() * 2 + s.wave / 2) / 2)];
        else b.difficulty = Difficulty.values()[(int) Math.round(Math.max(0, Math.min(4, s.skill)))];
        b.kit = PbxMod.kits().apply(e, kit);
        Drill.Role role = s.drill.role();
        b.drill = role;
        // Dummies soak up anything: with real health, a mace smash would end the drill on the first good hit.
        var max = e.getAttribute(Attributes.MAX_HEALTH);
        if (max != null) max.setBaseValue(role != null && role != Drill.Role.RUNNER ? 1000 : 20);
        heal(e);
        b.frozen = true;
        b.brain().reset();
    }

    /** A spot to stand on near the wanted one, or the fallback when there is none (cliff, wall). */
    private static Vec3 ground(ServerLevel level, Vec3 want, Vec3 fallback) {
        BlockPos base = BlockPos.containing(want);
        for (int i = 0; i <= 5; i++) {
            for (int dy : new int[]{i, -i}) {
                BlockPos f = base.offset(0, dy, 0);
                if (Nav.standable(level, f)) return Vec3.atBottomCenterOf(f);
            }
        }
        return fallback;
    }

    private static void heal(LivingEntity e) {
        e.removeAllEffects();
        e.setHealth(e.getMaxHealth());
        e.setAbsorptionAmount(0);
        e.clearFire();
        e.setTicksFrozen(0);
        e.resetFallDistance();
        e.setDeltaMovement(Vec3.ZERO);
        if (e instanceof ServerPlayer p) {
            p.getFoodData().setFoodLevel(20);
            p.getFoodData().setSaturation(8f);
        }
    }

    // --- every tick -----------------------------------------------------------------------------

    public static void tick(MinecraftServer server) {
        flush();
        Battle.tick(server);
        if (SESSIONS.isEmpty()) return;
        long now = server.getTickCount();
        for (Session s : new ArrayList<>(SESSIONS.values())) {
            try {
                tick(s, now);
            } catch (Exception e) {
                PbxMod.LOG.warn("PBX practice failed", e);
                stop(s.player, "Practice hit a problem and stopped. Your items are back.");
            }
        }
    }

    private static void tick(Session s, long now) {
        ServerPlayer p = s.player;
        for (Bot b : s.leaving) PbxMod.bots().despawn(b, true);
        s.leaving.clear();
        if (s.arena != null && !s.arena.inside(p.position())) {
            Vec3 c = s.arena.corner(Math.PI, 7);
            p.teleportTo(p.level(), c.x, c.y, c.z, java.util.Set.of(), -90f, 0f, true);
            p.resetFallDistance();
        }
        if (s.arena != null) for (Bot b : s.bots) {
            if (!b.alive() || s.arena.inside(b.entity().position())) continue;
            Vec3 c = s.arena.corner(0, 7);
            b.entity().teleportTo(p.level(), c.x, c.y, c.z, java.util.Set.of(), 90f, 0f, true);
            b.entity().resetFallDistance();
        }
        switch (s.phase) {
            case COUNTDOWN -> {
                long left = 60 - (now - s.phaseAt);
                if (left > 0 && left % 20 == 0) {
                    title(p, String.valueOf(left / 20), ChatFormatting.GOLD);
                    beep(p, 0.9f);
                }
                if (left <= 0) {
                    s.phase = Phase.LIVE;
                    s.liveAt = now;
                    s.nextPop = now + 50 + ThreadLocalRandom.current().nextInt(60);
                    s.poppedAt = -1;
                    title(p, s.drill == Drill.GAUNTLET || s.drill == Drill.CLUTCH ? "Wave " + s.wave : "Go!", ChatFormatting.GREEN);
                    beep(p, 1.6f);
                    for (Bot b : s.bots) {
                        b.frozen = false;
                        if (b.drill == null) b.brain().hunt(p.getUUID(), 20 * 3600);
                    }
                }
            }
            case LIVE -> live(s, now);
            case BREAK -> {
                if (now - s.phaseAt >= 50) prepare(s, now);
            }
        }
        if (SESSIONS.get(p.getUUID()) == s && now % 5 == 0) PbxNet.hud(p, hud(s, now));
    }

    private static void live(Session s, long now) {
        ServerPlayer p = s.player;
        if (s.bots.stream().noneMatch(Bot::isSpawned)) {
            stop(p, "The practice bots were removed, so practice is over.");
            return;
        }
        if (p.swinging && p.swingTime <= 0) s.swings++;
        Bot b = s.bots.isEmpty() ? null : s.bots.get(0);
        if (b != null && b.drill != null && b.alive()) {
            BotPlayer e = b.entity();
            if (b.drill != Drill.Role.RUNNER && e.getHealth() < e.getMaxHealth()) e.setHealth(e.getMaxHealth());
            if (b.drill == Drill.Role.BLOCKER) {
                boolean down = e.getOffhandItem().is(Items.SHIELD) && e.getCooldowns().isOnCooldown(e.getOffhandItem());
                if (down && !s.shieldWasDown) {
                    s.shields++;
                    beep(p, 1.3f);
                }
                s.shieldWasDown = down;
                e.getOffhandItem().setDamageValue(0);
            }
        }
        if (s.drill == Drill.RETOTEM && totems(s, now)) return;
        if (s.drill.seconds > 0 && now - s.liveAt >= s.drill.seconds * 20L) {
            if (s.drill == Drill.RUNNER) s.runnerTime = s.drill.seconds;
            finish(s, "Time!");
        }
    }

    private static boolean totem(LivingEntity e) {
        return e.getMainHandItem().has(DataComponents.DEATH_PROTECTION) || e.getOffhandItem().has(DataComponents.DEATH_PROTECTION);
    }

    /** @return true when the drill is over */
    private static boolean totems(Session s, long now) {
        ServerPlayer p = s.player;
        if (s.poppedAt >= 0) {
            boolean back = totem(p);
            if (!back && now - s.poppedAt < 60) return false;
            double ms = (now - s.poppedAt) * 50.0;
            s.totemMs += ms;
            s.bestTotem = Math.min(s.bestTotem, ms);
            s.measured++;
            tell(p, back ? String.format(Locale.ROOT, "Re-totem in %.0f ms", ms) : "Too slow - that would have been it.", back ? ChatFormatting.GREEN : ChatFormatting.RED);
            s.poppedAt = -1;
            heal(p);
            if (s.measured >= 10) {
                finish(s, "Done!");
                return true;
            }
            // Keep a few spares coming, in places you have to look for.
            int have = 0;
            for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING)) have++;
            for (int tries = 0; have < 4 && tries < 40; tries++) {
                int slot = ThreadLocalRandom.current().nextInt(36);
                if (!p.getInventory().getItem(slot).isEmpty()) continue;
                p.getInventory().setItem(slot, new ItemStack(Items.TOTEM_OF_UNDYING));
                have++;
            }
            s.nextPop = now + 30 + ThreadLocalRandom.current().nextInt(70);
        } else if (now >= s.nextPop) {
            if (!totem(p)) {
                if (now - s.nextPop == 0) tell(p, "Hold a totem to start.", ChatFormatting.YELLOW);
                return false;
            }
            p.invulnerableTime = 0;
            popping = p;
            try {
                p.hurtServer(p.level(), p.level().damageSources().magic(), 500f);
            } finally {
                popping = null;
            }
            s.poppedAt = now;
        }
        return false;
    }

    private static ServerPlayer popping;

    private static void roundOver(Session s, boolean won) {
        long now = s.player.level().getServer().getTickCount();
        if (s.phase != Phase.LIVE) return;
        ServerPlayer p = s.player;
        for (Bot b : s.bots) b.frozen = true;
        switch (s.drill) {
            case DUEL -> {
                if (won) s.wins++;
                else s.losses++;
                title(p, s.wins + " : " + s.losses, won ? ChatFormatting.GREEN : ChatFormatting.RED);
                if (s.adaptive) s.skill = Math.max(0, Math.min(4, s.skill + (won ? 0.6 : -0.6)));
                if (s.wins >= s.need || s.losses >= s.need) {
                    finish(s, s.wins > s.losses ? "You won the duel!" : "The bot takes this one.");
                    return;
                }
                s.round++;
            }
            case CLUTCH, GAUNTLET -> {
                if (!won) {
                    finish(s, "You got to wave " + s.wave + ".");
                    return;
                }
                s.wave++;
                title(p, "Cleared!", ChatFormatting.GREEN);
            }
            default -> {
                finish(s, "Done!");
                return;
            }
        }
        s.phase = Phase.BREAK;
        s.phaseAt = now;
    }

    // --- what the game tells us -----------------------------------------------------------------

    /** Before a swing lands: was it a crit, and from how far. */
    public static void onAttack(ServerPlayer p, Entity target) {
        Session s = SESSIONS.get(p.getUUID());
        if (s == null) return;
        s.critNext = p.getAttackStrengthScale(0.5f) > 0.9f && p.fallDistance > 0 && !p.onGround() && !p.onClimbable()
                && !p.isInWater() && !p.isPassenger() && !p.isSprinting();
        s.reachNext = Math.sqrt(target.getBoundingBox().distanceToSqr(p.getEyePosition()));
    }

    /** Outside bots, mobs and early swings can't touch a session. */
    public static boolean allowDamage(LivingEntity victim, DamageSource source) {
        if (SESSIONS.isEmpty()) return true;
        Entity from = source.getEntity();
        Bot vb = BotManager.of(victim), ab = BotManager.of(from);
        UUID vs = vb != null ? vb.practice : SESSIONS.containsKey(victim.getUUID()) ? victim.getUUID() : null;
        UUID as = ab != null ? ab.practice : from != null && SESSIONS.containsKey(from.getUUID()) ? from.getUUID() : null;
        if (vs == null) return as == null;
        Session s = SESSIONS.get(vs);
        if (s == null) return true;
        if (victim == popping) return true;
        if (s.phase != Phase.LIVE) return false;
        if (from == null || from == victim) return vb == null || vb.drill == null;
        return vs.equals(as) && !(vb != null && ab != null);
    }

    public static void afterDamage(LivingEntity victim, DamageSource source, float taken, boolean blocked) {
        if (SESSIONS.isEmpty() || source.getEntity() == null || source.getEntity() == victim) return;
        Session s = SESSIONS.get(victim.getUUID());
        if (s != null) {
            if (blocked || taken <= 0) return;
            s.hitsTaken++;
            s.taken += taken;
            s.combo = 0;
            return;
        }
        s = SESSIONS.get(source.getEntity().getUUID());
        Bot vb = BotManager.of(victim);
        if (s == null || vb == null || !s.bots.contains(vb)) return;
        if (blocked || taken <= 0) {
            s.blocked++;
            return;
        }
        boolean melee = source.getDirectEntity() == source.getEntity();
        s.hits++;
        s.dealt += taken;
        s.combo++;
        s.bestCombo = Math.max(s.bestCombo, s.combo);
        if (melee) {
            if (s.critNext) s.crits++;
            s.reachSum += s.reachNext;
            s.bestReach = Math.max(s.bestReach, s.reachNext);
            if (s.reachNext >= FAR_HIT) s.farHits++;
            if (s.player.getMainHandItem().is(Items.MACE)) s.bestSmash = Math.max(s.bestSmash, taken);
        }
        s.critNext = false;
        // A dummy that lands and walks free has broken the combo.
        if (s.drill == Drill.COMBO && s.combo > 2) comboTone(s);
    }

    private static void comboTone(Session s) {
        beep(s.player, Math.min(2f, 0.8f + s.combo * 0.06f));
    }

    /** @return false to call off the death (the round ends instead) */
    public static boolean allowDeath(LivingEntity e, DamageSource source) {
        if (SESSIONS.isEmpty()) return true;
        Session s = SESSIONS.get(e.getUUID());
        Bot b = s == null ? BotManager.of(e) : null;
        if (s == null && b != null && b.practice != null) s = SESSIONS.get(b.practice);
        if (s == null) return true;
        if (!source.is(DamageTypeTags.BYPASSES_INVULNERABILITY) && totem(e)) {
            if (b == null) s.pops++;
            return true;
        }
        if (b == null) {
            heal(e);
            if (s.drill.role() != null || s.drill == Drill.ARROWS) return false;     // drills run to the end
            roundOver(s, false);
            return false;
        }
        e.setHealth(e.getMaxHealth());
        if (s.phase != Phase.LIVE) return false;
        s.kills++;
        ServerLevel level = s.player.level();
        level.sendParticles(ParticleTypes.POOF, e.getX(), e.getY() + 1, e.getZ(), 25, 0.3, 0.6, 0.3, 0.05);
        level.playSound(null, e.getX(), e.getY(), e.getZ(), SoundEvents.PLAYER_DEATH, SoundSource.PLAYERS, 1f, 1f);
        if (s.drill == Drill.RUNNER) {
            s.runnerTime = (int) ((level.getServer().getTickCount() - s.liveAt) / 20);
            finish(s, "Caught!");
        } else if (s.drill == Drill.DUEL) {
            roundOver(s, true);
        } else {
            b.frozen = true;
            s.bots.remove(b);
            s.leaving.add(b);
            if (s.bots.isEmpty()) roundOver(s, true);
        }
        return false;
    }

    public static void leave(ServerPlayer p) {
        flush();
        stop(p, null);
    }

    public static void join(ServerPlayer p) {
        if (!SESSIONS.containsKey(p.getUUID()) && Backup.exists(p.getUUID())) {
            Backup.restore(p);
            tell(p, "Practice ended unexpectedly last time - your items and place are back.", ChatFormatting.YELLOW);
        }
    }

    // --- scores ------------------------------------------------------------------------------------

    private static double score(Session s) {
        return switch (s.drill) {
            case DUEL -> s.wins;
            case COMBO -> s.bestCombo;
            case TRACKING -> s.hits;
            case CRITS -> s.crits;
            case REACH -> s.farHits;
            case SHIELD -> s.shields;
            case RETOTEM -> s.measured == 0 ? 0 : s.totemMs / s.measured;
            case MACE -> s.bestSmash;
            case RUNNER -> s.runnerTime < 0 ? s.drill.seconds : s.runnerTime;
            case ARROWS -> s.hitsTaken;
            case CLUTCH, GAUNTLET -> s.wave - 1;
        };
    }

    private static void finish(Session s, String note) {
        ServerPlayer p = s.player;
        if (SESSIONS.get(p.getUUID()) != s) return;
        double score = score(s);
        Double old = Records.best(p.getUUID(), s.drill);
        boolean record = Records.offer(p.getUUID(), s.drill, score);
        List<Line> lines = lines(s);
        JsonObject o = new JsonObject();
        o.addProperty("result", true);
        o.addProperty("drill", s.drill.id());
        o.addProperty("label", s.drill.label);
        o.addProperty("note", note);
        o.addProperty("score", num(score));
        o.addProperty("unit", s.drill.unit);
        o.addProperty("record", record);
        o.addProperty("best", num(record || old == null ? score : old));
        o.addProperty("kit", s.kit);
        o.addProperty("difficulty", s.difficulty.name().toLowerCase(Locale.ROOT));
        o.addProperty("arena", s.arena != null);
        o.addProperty("tip", Coach.tip(s.drill, s.hits, s.swings, s.crits, s.bestCombo, s.hitsTaken, s.dealt, s.taken,
                s.hits == 0 ? 0 : s.reachSum / s.hits, s.blocked));
        JsonArray arr = new JsonArray();
        for (Line l : lines) {
            JsonObject lo = new JsonObject();
            lo.addProperty("l", l.label);
            lo.addProperty("v", l.value);
            arr.add(lo);
        }
        o.add("lines", arr);
        SESSIONS.remove(p.getUUID());
        // Taking the arena down from inside a damage event would pull the floor out from under the game: next tick.
        LATER.add(() -> {
            close(s);
            title(p, note, ChatFormatting.GOLD);
            PbxNet.hud(p, o);
            tell(p, s.drill.label + ": " + num(score) + " " + s.drill.unit + (record ? "  -  new personal best!" : old == null ? "" : "  (best " + num(old) + ")"),
                    record ? ChatFormatting.GREEN : ChatFormatting.AQUA);
            if (!PbxNet.hasMod(p)) for (Line l : lines) tell(p, l.label + ": " + l.value, ChatFormatting.GRAY);
        });
    }

    private static final List<Runnable> LATER = new ArrayList<>();

    private static void flush() {
        if (LATER.isEmpty()) return;
        List<Runnable> run = new ArrayList<>(LATER);
        LATER.clear();
        run.forEach(Runnable::run);
    }

    /** During practice only the bots of the session and its player are each other's business. */
    public static boolean offLimits(Bot bot, LivingEntity other) {
        if (bot.practice != null) return !bot.practice.equals(other.getUUID());
        if (SESSIONS.isEmpty()) return false;
        if (SESSIONS.containsKey(other.getUUID())) return true;
        Bot o = BotManager.of(other);
        return o != null && o.practice != null;
    }

    static String num(double v) {
        return Math.abs(v - Math.rint(v)) < 0.05 ? String.valueOf((long) Math.rint(v)) : String.format(Locale.ROOT, "%.1f", v);
    }

    private static List<Line> lines(Session s) {
        List<Line> l = new ArrayList<>();
        if (s.drill == Drill.DUEL) l.add(new Line("Rounds", s.wins + " won, " + s.losses + " lost"));
        if (s.drill == Drill.RETOTEM) {
            l.add(new Line("Pops", String.valueOf(s.measured)));
            l.add(new Line("Fastest", s.bestTotem == Double.MAX_VALUE ? "-" : num(s.bestTotem) + " ms"));
            return l;
        }
        if (s.drill == Drill.ARROWS) {
            l.add(new Line("Arrows taken", String.valueOf(s.hitsTaken)));
            l.add(new Line("Damage taken", num(s.taken)));
            return l;
        }
        int shots = Math.max(s.swings, s.hits + s.blocked);
        l.add(new Line("Hits", s.hits + (shots > 0 ? " of " + shots + " swings (" + Math.round(100.0 * s.hits / shots) + "%)" : "")));
        l.add(new Line("Critical hits", s.crits + (s.hits > 0 ? " (" + Math.round(100.0 * s.crits / s.hits) + "%)" : "")));
        l.add(new Line("Longest combo", String.valueOf(s.bestCombo)));
        l.add(new Line("Average reach", s.hits == 0 ? "-" : String.format(Locale.ROOT, "%.2f blocks (best %.2f)", s.reachSum / s.hits, s.bestReach)));
        l.add(new Line("Damage dealt", num(s.dealt)));
        l.add(new Line("Damage taken", num(s.taken) + " in " + s.hitsTaken + " hits"));
        if (s.bestSmash > 0) l.add(new Line("Biggest mace hit", num(s.bestSmash)));
        if (s.shields > 0) l.add(new Line("Shields broken", String.valueOf(s.shields)));
        if (s.kills > 0) l.add(new Line("Bots beaten", String.valueOf(s.kills)));
        if (s.pops > 0) l.add(new Line("Totems popped", String.valueOf(s.pops)));
        return l;
    }

    /** What the client's practice card shows; players without the mod get one line above the hotbar. */
    private static JsonObject hud(Session s, long now) {
        JsonObject o = new JsonObject();
        o.addProperty("label", s.drill.label);
        o.addProperty("drill", s.drill.id());
        o.addProperty("phase", s.phase.name());
        String head = switch (s.drill) {
            case DUEL -> s.wins + " : " + s.losses + "  first to " + s.need;
            case CLUTCH, GAUNTLET -> "Wave " + s.wave + "  -  " + s.bots.size() + " left";
            case RETOTEM -> s.measured + " / 10";
            default -> num(score(s)) + " " + s.drill.unit;
        };
        o.addProperty("head", head);
        if (s.drill.seconds > 0 && s.phase == Phase.LIVE) {
            o.addProperty("left", Math.max(0, s.drill.seconds - (now - s.liveAt) / 20.0));
            o.addProperty("of", s.drill.seconds);
        }
        o.addProperty("hits", s.hits);
        o.addProperty("swings", Math.max(s.swings, s.hits + s.blocked));
        o.addProperty("crits", s.crits);
        o.addProperty("combo", s.combo);
        o.addProperty("bestCombo", s.bestCombo);
        o.addProperty("reach", s.hits == 0 ? 0 : Math.round(s.reachSum / s.hits * 100) / 100.0);
        o.addProperty("dealt", Math.round(s.dealt));
        o.addProperty("taken", Math.round(s.taken));
        if (!s.bots.isEmpty() && s.bots.get(0).alive() && s.bots.get(0).drill == null && s.bots.size() == 1) {
            o.addProperty("level", s.bots.get(0).difficulty.label);
        }
        return o;
    }

    // --- small helpers ----------------------------------------------------------------------------

    static void tell(ServerPlayer p, String text, ChatFormatting colour) {
        p.sendSystemMessage(Component.literal("[Practice] ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(colour)));
    }

    static void title(ServerPlayer p, String text, ChatFormatting colour) {
        if (p.connection == null) return;
        p.connection.send(new ClientboundSetTitlesAnimationPacket(0, 16, 6));
        p.connection.send(new ClientboundSetTitleTextPacket(Component.literal(text).withStyle(colour)));
    }

    private static void beep(ServerPlayer p, float pitch) {
        p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.4f, pitch);
    }

    /** Best scores for the menu. */
    public static Map<String, String> bests(UUID player) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Drill d : Drill.values()) {
            Double b = Records.best(player, d);
            if (b != null) out.put(d.id(), num(b) + " " + d.unit);
        }
        return out;
    }

    static Collection<Session> sessions() {
        return SESSIONS.values();
    }
}
