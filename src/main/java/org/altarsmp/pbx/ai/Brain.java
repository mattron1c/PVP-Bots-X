package org.altarsmp.pbx.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.combat.Approach;
import org.altarsmp.pbx.ai.combat.Duel;
import org.altarsmp.pbx.ai.combat.ElytraDive;
import org.altarsmp.pbx.ai.combat.Explosives;
import org.altarsmp.pbx.ai.combat.Mace;
import org.altarsmp.pbx.ai.combat.Melee;
import org.altarsmp.pbx.ai.combat.Ranged;
import org.altarsmp.pbx.ai.combat.Spear;
import org.altarsmp.pbx.ai.combat.Survival;
import org.altarsmp.pbx.ai.combat.Tactics;
import org.altarsmp.pbx.ai.combat.Water;
import org.altarsmp.pbx.ai.combat.Dodge;
import org.altarsmp.pbx.ai.team.Squads;
import org.altarsmp.pbx.ai.team.Teamwork;
import org.altarsmp.pbx.ai.mission.MissionAgent;
import org.altarsmp.pbx.ai.mission.Missions;
import org.altarsmp.pbx.bot.Relations;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Mode;
import org.altarsmp.pbx.bot.Order;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.core.BotPlayer;
import org.altarsmp.pbx.util.Gear;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The coordinator: senses, picks a target and a state, and hands each tick to
 * the combat modules in priority order - survival, airborne mace work, mace
 * counter, retreat, explosives, range, spear charge, wind slam, melee.
 */
public final class Brain {

    public enum State { IDLE, FIGHT, MOB, FLEE, RETREAT, FOLLOW, RETURN, MARCH, PATROL, WANDER, MISSION, SEARCH, DEAD }

    private final Bot bot;
    private final Body body = new Body();
    private final Aim aim = new Aim();
    private final Nav nav = new Nav();
    private final Build build = new Build();
    private final Dig dig = new Dig();
    private final Ctx ctx;

    private final Melee melee = new Melee();
    private final Mace mace = new Mace();
    private final ElytraDive dive = new ElytraDive();
    private final Spear spear = new Spear();
    private final Ranged ranged = new Ranged();
    private final Explosives explosives = new Explosives();
    private final Survival survival = new Survival();
    private final Tactics tactics = new Tactics();
    private final Water water = new Water();
    private final org.altarsmp.pbx.ai.life.Life life = new org.altarsmp.pbx.ai.life.Life();
    private final org.altarsmp.pbx.ai.life.Boating boating = new org.altarsmp.pbx.ai.life.Boating();
    private final Dodge dodge = new Dodge();
    private final Teamwork teamwork = new Teamwork();
    private final MissionAgent mission = new MissionAgent();
    private final Duel duel = new Duel();
    private final Approach approach = new Approach();

    private BotPlayer bound;
    private State state = State.IDLE;
    private LivingEntity target;
    private final Map<UUID, Long> threats = new HashMap<>();
    private int reaction;
    private int jumpReset;
    private int strafeDir = 1;
    private int strafeTimer;
    private int retreatTicks;
    /** Enemies minus friends within 10 blocks, re-counted twice a second. */
    private int outnumberedBy;
    private int retreatCooldown;
    private Vec3 wanderGoal;
    private int wanderPause;
    private long lastHurtTick = -1000;
    private String lastNote = "";
    private long lastNoteTick;
    private final int thinkOffset;

    public Brain(Bot bot) {
        this.bot = bot;
        this.ctx = new Ctx(bot, body, aim, nav, this, build);
        this.thinkOffset = ThreadLocalRandom.current().nextInt(5);
    }

    public State state() { return state; }

    /** What the bot is busy with outside a fight ("crafting a boat", "cooking"...), or "". */
    public String activity() {
        String a = state == State.MISSION ? mission.describe() : "";
        if (a.isEmpty()) a = life.describe();
        if (a.isEmpty()) a = teamwork.describe();
        if (a.isEmpty() && state == State.WANDER) a = "roaming";
        return a;
    }

    /** Squad strategy and role, or "". */
    public String squad() { return Squads.describe(bot); }

    /** Arrows/bolts/tridents fired this life. */
    public int shots() { return ranged.shotsFired(); }
    public LivingEntity target() { return target; }

    /** The read on the current opponent: who has momentum, what they tend to do. */
    public Duel duel() { return duel; }

    /** What the feet are up to in a fight ("flanking", "baiting"...), or "". */
    public String maneuver() { return state == State.FIGHT ? approach.mode() : ""; }

    /** Our place in the queue for this target (0 = closest); see {@link Squads#rank}. */
    public int rank;

    /** Damage we expect to take over the next {@code ticks}, going by the last few seconds. */
    public float expectedDamage(int ticks) {
        return Math.min(9f, takenEma * 0.04f / 5f * ticks);
    }

    // --- never giving up ------------------------------------------------------------------

    /** The enemy we are after, kept through losing sight of them, our own death and theirs. */
    private UUID quarry;
    private long quarryAt;
    private int stale;
    private double staleBest = Double.MAX_VALUE;
    private UUID shunned;
    private long shunnedUntil;

    public UUID quarry() { return quarry; }

    private boolean relentless() {
        if (!bot.has(Style.RELENTLESS) || !PbxMod.config().relentless) return false;
        if (bot.mode != Mode.HOSTILE && bot.mode != Mode.NEUTRAL) return false;
        Order.Type o = bot.order.type;
        return (o == Order.Type.NONE || o == Order.Type.ATTACK) && Missions.assignment(bot) == null;
    }

    /** Call the hunt off (a command, a truce, or our quarry died). */
    public void forgetQuarry() {
        if (quarry != null) threats.remove(quarry);
        quarry = null;
    }

    /** Somebody died: a bot that was only fighting back is satisfied; a hostile one waits for a player to respawn. */
    public void onDeathOf(LivingEntity who) {
        UUID id = who.getUUID();
        threats.remove(id);
        if (id.equals(quarry) && (bot.mode != Mode.HOSTILE || who instanceof BotPlayer)) quarry = null;
    }

    /**
     * Nothing has happened for a while although we have a target: they are somewhere we can't walk to, or
     * we keep trying the same thing. Try something else, in the order a person would.
     */
    private boolean unstick(BotPlayer p) {
        if (ctx.dist < staleBest - 1.5 || ctx.dist < 3.5 && p.hasLineOfSight(target)) {
            staleBest = ctx.dist;
            stale = 0;
            return false;
        }
        if (++stale < 100) return false;
        if (stale == 100) {
            nav.reset();
            dig.prime();
            strafeDir = -strafeDir;
            approach.reset();
        } else if (stale == 160 && tactics.desperatePearl(ctx)) {
            staleBest = Double.MAX_VALUE;
            return true;
        } else if (stale == 240 && Crowd.of((ServerLevel) p.level()).list(p.position(), 24).stream()
                .anyMatch(o -> o != target && isEnemy(p, o) && (bot.mode == Mode.HOSTILE || threats.containsKey(o.getUUID())))) {
            // Somebody else is easier to get at: them first, back to this one later.
            shunned = target.getUUID();
            shunnedUntil = now() + 160;
            if (shunned.equals(quarry)) quarry = null;
            stale = 0;
            staleBest = Double.MAX_VALUE;
        } else if (stale >= 300) {
            stale = 0;
            staleBest = Double.MAX_VALUE;
            nav.clearProgress();
        }
        return false;
    }
    public String lastNote() { return lastNote; }

    public void note(String what) {
        lastNote = what;
        lastNoteTick = now();
    }

    public void reset() {
        if (bound != null) {
            melee.reset(ctx);
            spear.reset(ctx);
            ranged.reset(ctx);
            survival.reset(ctx);
        }
        build.reset(bound);
        bound = null;
        target = null;
        state = State.IDLE;
        // Nothing from the last life carries over: timers, half-finished digs, the mood.
        reaction = jumpReset = retreatTicks = retreatCooldown = celebrate = 0;
        outnumberedBy = 0;
        aggression = dealtEma = takenEma = 0;
        primed = false;
        lastHurtTick = -1000;
        digTravel = null;
        buried = false;
        ledge = null;
        wanderGoal = null;
        wanderPause = 0;
        searchAt = null;
        mace.reset();
        dive.reset();
        explosives.reset();
        tactics.reset();
        water.reset();
        dig.reset();
        life.reset();
        boating.reset();
        dodge.reset();
        duel.reset();
        approach.reset();
        stale = 0;
        staleBest = Double.MAX_VALUE;
        rank = 0;
        teamwork.reset();
        mission.reset();
        nav.reset();
        aim.reset();
        threats.clear();
    }

    // --- threat input ----------------------------------------------------------

    // --- play style ---------------------------------------------------------------------

    private float aggression;
    private float dealtEma, takenEma, lastDealt, lastTaken;
    private String playstyle = "defensive";
    private boolean primed;

    /**
     * Adapts the play style to how the fight is going, as good players do:
     * winning trades or a health lead means aggressive (more crits and pearls,
     * less waiting); losing them means passive (more shield, hit selecting and
     * s-taps, an earlier retreat). In between is defensive - both in mind.
     * -1 = passive ... +1 = aggressive.
     */
    public float aggression() {
        return aggression;
    }

    public String playstyle() {
        return playstyle;
    }

    private boolean targetHadPopEffects;

    /**
     * Their totem just popped (absorption, regeneration II and fire resistance all
     * at once): everyone pushes in hard while the second totem isn't up yet.
     */
    private void readPop(LivingEntity t) {
        var regen = t.getEffect(net.minecraft.world.effect.MobEffects.REGENERATION);
        boolean pop = regen != null && regen.getAmplifier() >= 1 && t.hasEffect(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE)
                && t.hasEffect(net.minecraft.world.effect.MobEffects.ABSORPTION) && regen.getDuration() > 800;
        if (pop && !targetHadPopEffects) {
            aggression = Math.min(1f, aggression + 0.5f);
            note("they popped - pushing");
        }
        targetHadPopEffects = pop;
    }

    private void updatePlaystyle(BotPlayer p) {
        float dealt = bot.stats.damageDealt, taken = bot.stats.damageTaken;
        if (!primed) {
            // Saved lifetime stats are not this fight.
            lastDealt = dealt;
            lastTaken = taken;
            primed = true;
        }
        dealtEma = dealtEma * 0.96f + Math.max(0, dealt - lastDealt);
        takenEma = takenEma * 0.96f + Math.max(0, taken - lastTaken);
        lastDealt = dealt;
        lastTaken = taken;
        float lead = (p.getHealth() + p.getAbsorptionAmount()) - (target.getHealth() + target.getAbsorptionAmount());
        float trade = (dealtEma - takenEma) / Math.max(6f, dealtEma + takenEma);
        float want = Mth.clamp(trade * 1.2f + lead / 20f, -1f, 1f);
        aggression += (want - aggression) * 0.15f;
        String s = aggression > 0.35f ? "aggressive" : aggression < -0.35f ? "passive" : "defensive";
        if (!s.equals(playstyle)) {
            playstyle = s;
            note("switching to " + s + " play");
        }
    }

    public void provoked(LivingEntity attacker) {
        if (attacker == null || attacker == bound) return;
        threats.put(attacker.getUUID(), now() + 400);
        lastHurtTick = now();
        Squads.alert(bot, attacker);
        if (target == null && reaction == 0) reaction = bot.difficulty.reactionTicks;
    }

    /** Called when something hurts this bot: maybe jump-reset the knockback. */
    public void hurtBy(LivingEntity attacker) {
        if (attacker == target) duel.taken(now());
        stale = 0;
        // Getting hit makes people switch strafe direction - it breaks the other player's tracking.
        if (bound != null && ThreadLocalRandom.current().nextFloat() < 0.45f) {
            strafeDir = -strafeDir;
            strafeTimer = 4 + ThreadLocalRandom.current().nextInt(6);
        }
        if (bound == null || !bot.has(Style.JUMP_RESET) || !bound.onGround()) return;
        if (ThreadLocalRandom.current().nextFloat() < bot.difficulty.combo * 0.9f) jumpReset = 1;
    }

    /** Sitting in our own bubble web. */
    public boolean webbedIn() {
        return tactics.bubbled();
    }

    /** Survival is holding a totem on purpose (a smash is coming) - the shield waits. */
    public boolean holdingTotem() {
        return survival.holdingTotem();
    }

    private boolean canHeal() {
        return body.has(Gear.GAPPLE) || body.has(Gear.SPLASH_HEAL) || body.has(Gear.DRINK_HEAL);
    }

    /** Two teams just allied: drop grudges against anyone who is now a friend. */
    public void forgetAllies() {
        ServerLevel level = bot.entity() == null ? null : (ServerLevel) bot.entity().level();
        if (level == null) return;
        threats.keySet().removeIf(id -> level.getEntity(id) instanceof LivingEntity le && org.altarsmp.pbx.ai.team.Squads.allied(bot, le));
        if (target != null && org.altarsmp.pbx.ai.team.Squads.allied(bot, target)) target = null;
    }

    public void hunt(UUID quarry, int ticks) {
        threats.put(quarry, now() + ticks);
    }

    /** Tick of the last hit taken. */
    public long lastHurt() {
        return lastHurtTick;
    }

    public boolean inDanger() {
        return now() - lastHurtTick < 60 || (target != null && ctx.dist < 6);
    }

    public boolean maceFalling() {
        return mace.busy() || dive.airborne();
    }

    private long now() {
        return bound != null ? bound.level().getServer().getTickCount() : 0;
    }

    // --- main tick ---------------------------------------------------------------

    private boolean dormant;
    private int dormantCheck;

    /** Idle with no real player anywhere near: thinking 4x less often (see /pbx perf). */
    public boolean dormant() {
        return dormant;
    }

    private boolean farAway;

    /**
     * No real (non-bot) player within the dormant distance. Also notes whether
     * the nearest one is beyond farThinkDistance: bot-vs-bot fights nobody is
     * watching re-pick targets half as often.
     */
    private boolean computeDormant(BotPlayer p) {
        double nearest2 = Double.MAX_VALUE;
        for (ServerPlayer sp : Crowd.of((ServerLevel) p.level()).humans()) {
            nearest2 = Math.min(nearest2, sp.distanceToSqr(p));
        }
        double far = Budget.eased(PbxMod.config().farThinkDistance);
        farAway = far > 0 && nearest2 > far * far;
        double r = PbxMod.config().dormantDistance;
        if (r > 0) r = Math.max(12, Budget.eased(r));
        return r > 0 && nearest2 > r * r;
    }

    public void tick() {
        BotPlayer p = bot.entity();
        if (p == null) return;
        if (bound != p) {
            bound = p;
            body.bind(p);
        }
        if (bot.frozen || PbxMod.bots().aiPaused()) {
            body.stop();
            body.holdJump(p.isInWater());
            body.apply();
            return;
        }
        long t0 = System.nanoTime();
        try {
            tickBrain(p);
        } finally {
            Budget.brainTime(System.nanoTime() - t0);
        }
    }

    private org.altarsmp.pbx.practice.DrillBrain drills;

    private boolean resting;

    /** Standing around with no player anywhere near. */
    public boolean resting() {
        return resting;
    }

    private void tickBrain(BotPlayer p) {
        long tick = now();
        resting = false;
        if (bot.drill != null) {
            if (drills == null) drills = new org.altarsmp.pbx.practice.DrillBrain();
            ServerPlayer trainee = bot.practice == null ? null : p.level().getServer().getPlayerList().getPlayer(bot.practice);
            ctx.update(trainee, tick);
            drills.tick(bot, body, aim, nav, bot.drill, trainee);
            return;
        }
        if (--dormantCheck <= 0) {
            dormantCheck = 20;
            dormant = computeDormant(p);
        }
        // Level of detail: an idle bot nobody is near only needs to notice things now and then.
        boolean idleNow = target == null && (state == State.IDLE || state == State.DEAD) && celebrate == 0
                && !p.isInWater() && !p.isOnFire() && p.onGround() && life.idle();
        // Nobody around to see it: no chopping trips or strolls, just stand and notice things.
        if (dormant && life.hobby() && target == null) life.stopHobby(ctx);
        if (dormant && idleNow) {
            if ((tick + thinkOffset) % 20 == 0) think(p);
            if (target == null) {
                body.stop();
                body.apply();
                resting = true;
                return;
            }
        }
        // Under load, bots that aren't trading hits right now re-think less often; close fights stay sharp.
        int load = Budget.load();
        boolean close = target != null && ctx.dist < 8;
        int period = farAway ? 10 + load * 5 : close ? 5 : 5 + load * 3;
        if ((tick + thinkOffset) % period == 0) think(p);
        ctx.update(target, tick);
        if (retreatCooldown > 0) retreatCooldown--;
        teamwork.timers();
        mace.tickCooldown();
        ranged.timers();
        tactics.timers();
        water.timers();

        boolean fighting = target != null && (state == State.FIGHT || state == State.MOB || state == State.RETREAT);
        // Bubble web goes up before survival takes the hands to eat inside it.
        if (fighting && !tactics.bubbled() && !survival.consuming() && tactics.bubbleWeb(ctx, canHeal(), false)) {
            body.apply();
            return;
        }
        if (jumpReset > 0 && --jumpReset == 0 && p.onGround() && !tactics.bubbled()) {
            body.jump();
            body.forward(1f);
        }
        if (survival.tick(ctx, fighting)) {
            if (fighting && !tactics.bubbled()) kite(p);
            body.apply();
            return;
        }
        if (reaction > 0) {
            reaction--;
            body.stop();
            if (target != null) aim.at(body, target, bot.difficulty);
            body.apply();
            return;
        }
        if (celebrate > 0 && state != State.IDLE) {
            celebrate = 0;
            body.sneak(false);
        }
        body.keyboard(false);
        if (water.tick(ctx)) {
            body.apply();
            return;
        }
        // Feet in an enemy web: wash it out with water if we carry some, faster than cutting.
        if (state != State.DEAD && bot.has(Style.BREAK_WEBS) && !tactics.bubbled()) {
            BlockPos web = build.webOnSelf(p);
            if (web != null && !build.ownWebs.contains(web) && water.washSelf(ctx, web)) {
                body.apply();
                return;
            }
        }
        if (state != State.DEAD && bot.has(Style.BREAK_WEBS) && tactics.escapeWeb(ctx)) {
            body.apply();
            return;
        }
        // Buried (gravel or sand fell on us, a block placed in our face): dig out like anyone would.
        if ((tick + thinkOffset) % 4 == 0) buried = p.isInWall();
        if (buried && p.mayBuild()) {
            BlockPos head = BlockPos.containing(p.getEyePosition());
            if (Dig.breakTicks(ctx, head) > 0) {
                note("digging out");
                body.stop();
                if (build.mine(body, head)) buried = false;
                body.apply();
                return;
            }
        }
        if (travelDig(p)) {
            body.apply();
            return;
        }
        switch (state) {
            case FIGHT, MOB -> combat(p);
            case RETREAT -> retreat(p);
            case FLEE -> {
                if (target != null) nav.flee(body, target.position(), true);
            }
            case FOLLOW -> follow(p);
            case RETURN, MARCH -> {
                Vec3 goal = anchor();
                double left = nav.moveTo(body, goal, horizontal(p.position(), goal) > 8, true);
                // A whole squad sent to one block can't all stand on it: close enough in a crowd is there.
                boolean crowded = left < 6 && nav.stuck() && Crowd.of((ServerLevel) p.level()).list(p.position(), 2).size() > 1;
                if (left < 1.5 || crowded) {
                    body.stop();
                    if (crowded && (bot.order.type == Order.Type.MARCH || bot.order.type == Order.Type.HOLD)) {
                        bot.order.x = p.getX();
                        bot.order.y = p.getY();
                        bot.order.z = p.getZ();
                    }
                    if (state == State.MARCH) {
                        bot.order.type = Order.Type.HOLD;
                    }
                }
            }
            case PATROL -> patrol(p);
            case WANDER -> wander(p);
            case SEARCH -> search(p);
            case MISSION -> {
                if (!mission.tick(ctx, life, dig)) idle(p);
            }
            case IDLE, DEAD -> idle(p);
        }
        body.apply();
    }

    /** Our head is inside a block (checked a few times a second). */
    private boolean buried;

    /** Where a travel dig (not a fight dig) is heading, or null. */
    private Vec3 digTravel;

    /**
     * Following, returning, marching or patrolling and walking stopped getting closer (a wall, a
     * sealed cave, a hill with no way round): mine a way through with the right tools, the way a
     * player would, then go back to walking. @return true while mining owns the body
     */
    private boolean travelDig(BotPlayer p) {
        boolean travelling = state == State.FOLLOW || state == State.RETURN || state == State.MARCH || state == State.PATROL;
        if (!travelling) {
            if (digTravel != null) {
                dig.reset();
                build.stopMining(p);
                digTravel = null;
            }
            return false;
        }
        if (digTravel != null) {
            // Whoever we follow moved on: the old tunnel leads nowhere, walk again.
            Vec3 now = state == State.FOLLOW ? anchor() : null;
            if (now != null && now.distanceToSqr(digTravel) > 64) {
                dig.reset();
                build.stopMining(p);
                digTravel = null;
                nav.clearProgress();
                return false;
            }
            if (dig.toward(ctx, BlockPos.containing(digTravel))) return true;
            digTravel = null;
            nav.clearProgress();
            return false;
        }
        if (!nav.needsDig() || !Dig.allowed(ctx)) return false;
        Vec3 g = nav.travelGoal();
        nav.clearProgress();
        if (g == null) return false;
        dig.prime();
        if (dig.toward(ctx, BlockPos.containing(g))) {
            digTravel = g;
            note("mining a way through");
            return true;
        }
        return false;
    }

    // --- sensing -----------------------------------------------------------------

    private void think(BotPlayer p) {
        long tick = now();
        if (!threats.isEmpty()) threats.entrySet().removeIf(e -> e.getValue() < tick);
        if (!p.isAlive()) {
            state = State.DEAD;
            return;
        }
        Mode mode = bot.mode;
        LivingEntity chosen = choose(p, mode);
        if (mode == Mode.PEACEFUL || (mode == Mode.CIVILIAN && chosen != null && p.distanceTo(chosen) > 3)) {
            if (chosen != null && (mode == Mode.PEACEFUL || threats.containsKey(chosen.getUUID()))) {
                target = chosen;
                state = State.FLEE;
                return;
            }
            chosen = null;
        }
        if (chosen == null) {
            if (target != null) dive.abort(ctx);
            lostSight(p, mode);
            target = null;
            state = idleState(p);
            return;
        }
        if (target == null || !target.getUUID().equals(chosen.getUUID())) {
            // Noticing a fight takes a moment; turning to the next enemy in one we're already in, less.
            reaction = target == null ? bot.difficulty.reactionTicks : bot.difficulty.reactionTicks / 3;
            ledge = null;
            ledgeTimer = 0;
            aim.reset();
        }
        if (target != chosen) {
            stale = 0;
            staleBest = Double.MAX_VALUE;
        }
        target = chosen;
        if (chosen instanceof ServerPlayer && relentless()) {
            quarry = chosen.getUUID();
            quarryAt = tick;
            // The grudge lasts as long as the fight does, not a fixed 20 seconds.
            threats.merge(quarry, tick + 400, Math::max);
        }
        updatePlaystyle(p);
        readPop(chosen);
        if (retreatTicks > 0) {
            state = State.RETREAT;
        } else {
            state = chosen instanceof Player ? State.FIGHT : State.MOB;
        }
        if (--strafeTimer <= 0) {
            strafeTimer = 4 + ThreadLocalRandom.current().nextInt(10);
            if (bot.has(Style.BACKSTAB) && chosen instanceof Player && ThreadLocalRandom.current().nextFloat() < bot.difficulty.combo * 0.8f) {
                strafeDir = backstabDir(p, chosen);
            } else if (ThreadLocalRandom.current().nextFloat() < 0.6f) {
                strafeDir = -strafeDir;
            }
        }
    }

    private Vec3 searchAt;
    private long searchUntil;

    /** They slipped out of sight: remember where they were heading instead of forgetting them on the spot. */
    private void lostSight(BotPlayer p, Mode mode) {
        if (!(target instanceof Player t) || t.level() != p.level() || !isEnemy(p, t) || state != State.FIGHT) return;
        if (mode == Mode.GUARD || mode == Mode.DUELIST || mode == Mode.CIVILIAN || mode == Mode.PEACEFUL || Missions.holdFire(bot)) return;
        Vec3 at = t.position().add(t.getKnownMovement().multiply(10, 0, 10));
        Vec3 anchor = anchor();
        if (anchor != null && anchor.distanceTo(at) > bot.leash) return;
        searchAt = at;
        searchUntil = now() + 120;
        note("looking for " + t.getName().getString());
    }

    /** Runs to where the enemy was last seen, then looks round for a moment. */
    private void search(BotPlayer p) {
        if (searchAt == null) {
            idle(p);
            return;
        }
        if (horizontal(p.position(), searchAt) > 2 && !nav.stuck()) {
            nav.moveTo(body, searchAt, true, true);
            return;
        }
        body.stop();
        body.look(body.yaw() + 11f, body.pitch() * 0.8f);
        searchUntil -= 2;
    }

    private LivingEntity choose(BotPlayer p, Mode mode) {
        ServerLevel level = (ServerLevel) p.level();
        // Explicit attack order beats everything.
        if (bot.order.type == Order.Type.ATTACK && bot.order.subject != null) {
            var e = level.getEntity(bot.order.subject);
            if (e instanceof LivingEntity le && le.isAlive() && valid(le)) return le;
        }
        if (mode == Mode.DUELIST) {
            if (bot.duelOpponent == null) return null;
            Player opp = level.getPlayerByUUID(bot.duelOpponent);
            return opp != null && opp.isAlive() && valid(opp) ? opp : null;
        }
        Vec3 anchor = anchor();
        double leash = bot.leash;
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        Crowd crowd = Crowd.of(level);
        boolean hunting = relentless();
        // Big brawls: everyone has someone close, so nobody needs to look far.
        double range = mode == Mode.GUARD ? Math.max(bot.guardRadius + 8, 16)
                : crowd.size() > 150 ? 24 : Math.max(16, PbxMod.config().sightRange);
        double range2 = range * range;
        UUID focus = Squads.focus(bot), peel = Squads.peelTarget(bot);
        boolean holdFire = Missions.holdFire(bot);
        boolean onMission = Missions.assignment(bot) != null;
        for (ServerPlayer other : crowd.list(p.position(), range)) {
            double d2 = p.distanceToSqr(other);
            if (d2 > range2 || !isEnemy(p, other)) continue;
            if (shunned != null && shunned.equals(other.getUUID())) {
                if (now() < shunnedUntil && d2 > 16) continue;
                if (now() >= shunnedUntil) shunned = null;
            }
            double d = Math.sqrt(d2);
            boolean known = hunting && other.getUUID().equals(quarry);
            boolean threat = threats.containsKey(other.getUUID());
            boolean rival = !bot.team.isEmpty() && Relations.any() && Relations.hostile(bot.team, Relations.teamOf(other));
            // Stealth before the go: only answer fights. Defenders don't chase far from what they hold.
            if (holdFire && !threat) continue;
            if (onMission && p.getLastHurtByMob() != other && Missions.tooFar(bot, other.position())) continue;
            if (mode == Mode.NEUTRAL && !threat && !rival && !known) continue;
            if (mode == Mode.CIVILIAN && !threat && mode != Mode.PEACEFUL) continue;
            if (mode == Mode.GUARD && !threat && (bot.guardPost == null
                    || other.position().distanceTo(Vec3.atCenterOf(bot.guardPost)) > bot.guardRadius)) continue;
            if (!threat && !known && anchor != null && other.position().distanceTo(anchor) > leash) continue;
            boolean isFocus = other.getUUID().equals(focus);
            boolean isPeel = other.getUUID().equals(peel) && d < 20;
            float theirHp = other.getHealth() + other.getAbsorptionAmount();
            int theirArmor = other.getArmorValue();
            double base = d - (threat ? 10 : 0) - (theirHp < 8 ? 3 : 0) - (theirHp <= 4 && d < 8 ? 6 : 0) + theirArmor * 0.12
                    - (onMission ? Missions.priority(bot, other) : 0) - (rival ? 2 : 0)
                    - (isFocus ? 8 : 0) - (isPeel ? 14 : 0)
                    + PbxMod.bots().attackersOn(other.getUUID(), bot) * (isFocus || isPeel ? 0.5 : 3.0)
                    + (target != null && target.getUUID().equals(other.getUUID()) ? -4 : 0);
            // The raycast is the expensive part: skip it for anyone who can't win even if seen.
            if (base >= bestScore) continue;
            boolean sight = p.hasLineOfSight(other);
            if (!sight && !threat && !known && d > 10) continue;
            double score = base + (sight ? 0 : 8);
            if (score < bestScore) {
                bestScore = score;
                best = other;
            }
        }
        // Nobody in sight, but we haven't finished with someone: go and find them.
        if (best == null && hunting && quarry != null) {
            Player q = level.getPlayerByUUID(quarry);
            double pr = PbxMod.config().pursuitRange;
            if (q == null) {
                if (now() - quarryAt > 6000) quarry = null;       // gone (logged out, another world)
            } else if (!q.isAlive()) {
                if (mode != Mode.HOSTILE) forgetQuarry();
            } else if (!isEnemy(p, q)) {
                if (Squads.allied(bot, q)) forgetQuarry();
            } else if (p.distanceToSqr(q) < pr * pr) {
                return q;
            }
        }
        if (best != null || mode == Mode.PEACEFUL) return best;
        if (!bot.has(Style.FIGHT_MOBS) || !PbxMod.config().botsFightMobs) return null;
        for (LivingEntity mob : level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(14),
                e -> e instanceof Enemy && e.isAlive() && !(e instanceof Player))) {
            boolean aggro = mob instanceof net.minecraft.world.entity.Mob m && m.getTarget() == p;
            double d = p.distanceTo(mob);
            if (!aggro && d > 7 && !threats.containsKey(mob.getUUID())) continue;
            if (!p.hasLineOfSight(mob) && d > 4) continue;
            double score = d - (aggro ? 5 : 0);
            if (score < bestScore) {
                bestScore = score;
                best = mob;
            }
        }
        return best;
    }

    private boolean valid(LivingEntity e) {
        if (e instanceof Player pl) return !pl.isSpectator() && !(pl.isCreative() && PbxMod.config().ignoreCreative);
        return true;
    }

    /** Teams, ownership and config decide who is an enemy. */
    public boolean isEnemy(BotPlayer self, Player other) {
        if (other == self || !other.isAlive() || other.isSpectator()) return false;
        if (org.altarsmp.pbx.practice.Practice.offLimits(bot, other)) return false;
        if (other.isCreative() && PbxMod.config().ignoreCreative) return false;
        // The owner is safe - until they start the fight themselves.
        if (bot.owner != null && bot.owner.equals(other.getUUID()) && !threats.containsKey(other.getUUID())) return false;
        if (self.isAlliedTo(other)) return false;
        // Bots following the same leader are on the same side, and a follower leaves its leader alone unless attacked.
        if (bot.order.type == Order.Type.FOLLOW && bot.order.subject != null && bot.duelOpponent == null) {
            if (bot.order.subject.equals(other.getUUID())) return threats.containsKey(other.getUUID());
            if (other instanceof BotPlayer ob && ob.bot() != null && ob.bot().duelOpponent == null
                    && ob.bot().order.type == Order.Type.FOLLOW && bot.order.subject.equals(ob.bot().order.subject)) return false;
        }
        // Team diplomacy: allied bots never fight; an allied player only if they start it.
        // Hostile teams fight on sight, whatever the bot-vs-bot / bot-vs-player switches say.
        if (!bot.team.isEmpty() && Relations.any()) {
            Relations.Stance st = Relations.get(bot.team, Relations.teamOf(other));
            if (st == Relations.Stance.ALLY) return !(other instanceof BotPlayer) && threats.containsKey(other.getUUID());
            if (st == Relations.Stance.HOSTILE) return true;
        }
        if (other instanceof BotPlayer ob && ob.bot() != null) {
            Bot o = ob.bot();
            if (!bot.team.isEmpty() && bot.team.equals(o.team)) return false;
            if (bot.owner != null && bot.owner.equals(o.owner)) return false;
            // A stray sweep or arrow in a crowd is no reason to turn on each other: only if they really are after us.
            if (!PbxMod.config().botsFightBots) return threats.containsKey(other.getUUID()) && o.brain().target() == self;
            return true;
        }
        if (!PbxMod.config().botsFightPlayers) return threats.containsKey(other.getUUID());
        return true;
    }

    private State idleState(BotPlayer p) {
        Order o = bot.order;
        switch (o.type) {
            case FOLLOW -> {
                return State.FOLLOW;
            }
            case HOLD -> {
                return p.position().distanceTo(new Vec3(o.x, o.y, o.z)) > 2.5 ? State.RETURN : State.IDLE;
            }
            case MARCH -> {
                return State.MARCH;
            }
            case PATROL -> {
                return State.PATROL;
            }
            default -> {
            }
        }
        // A team mission (orders given by hand above still win).
        if (MissionAgent.assigned(bot)) return State.MISSION;
        if (searchAt != null) {
            if (now() < searchUntil) return State.SEARCH;
            searchAt = null;
        }
        if (bot.mode == Mode.GUARD && bot.guardPost != null) {
            return p.position().distanceTo(Vec3.atBottomCenterOf(bot.guardPost)) > 3 ? State.RETURN : State.IDLE;
        }
        if (bot.mode == Mode.CIVILIAN) return dormant ? State.IDLE : State.WANDER;
        if (roams(p)) return State.WANDER;
        return State.IDLE;
    }

    /** No orders, roaming on, someone around to see it: walk about and do chores. */
    private boolean roams(BotPlayer p) {
        return bot.has(Style.ROAM) && PbxMod.config().botsRoam && Budget.strain() < 3 && bot.order.type == Order.Type.NONE
                && bot.mode != Mode.GUARD && bot.mode != Mode.DUELIST && !dormant && !p.isPassenger();
    }

    /** The point the bot is tied to: order point, leader, guard post or home. */
    private Vec3 anchor() {
        Order o = bot.order;
        switch (o.type) {
            case HOLD, MARCH -> {
                return new Vec3(o.x, o.y, o.z);
            }
            case PATROL -> {
                return o.patrolLeg ? new Vec3(o.x2, o.y2, o.z2) : new Vec3(o.x, o.y, o.z);
            }
            case FOLLOW -> {
                if (bound != null && o.subject != null) {
                    Player leader = bound.level().getPlayerByUUID(o.subject);
                    if (leader != null) return leader.position();
                }
            }
            default -> {
            }
        }
        Vec3 m = Missions.anchor(bot);
        if (m != null) return m;
        if (bot.guardPost != null) return Vec3.atBottomCenterOf(bot.guardPost);
        return bot.home;
    }

    // --- combat ------------------------------------------------------------------

    private void combat(BotPlayer p) {
        if (target == null || !target.isAlive() || target.level() != p.level() || !valid(target)) {
            target = null;
            dive.abort(ctx);
            state = State.IDLE;
            body.stop();
            return;
        }
        ranged.cancelPreload(ctx);
        if (life.hobby()) life.stopHobby(ctx);
        duel.watch(ctx);
        if (unstick(p)) return;
        // They went out on the water: get (or make) a boat and go after them. Fight from it.
        if (boating.tick(ctx, life)) {
            if (boating.riding(ctx)) {
                aim.at(body, target, bot.difficulty);
                melee.tick(ctx, mace);
            }
            return;
        }
        if (tactics.bubbled()) {
            if (tactics.bubbleWeb(ctx, canHeal(), survival.consuming())) return;
        }
        // An arrow on its way: shield it if there's time.
        if (!ranged.busy() && !farAway && dodge.tick(ctx, melee)) {
            aim.at(body, target, bot.difficulty);
            return;
        }
        // Squad call: fall back together before re-engaging.
        Vec3 regroup = Squads.regroupPoint(bot);
        if (regroup != null && ctx.dist > 4.5 && horizontal(p.position(), regroup) > 4) {
            nav.moveTo(body, regroup, true, false);
            aim.at(body, target, bot.difficulty);
            return;
        }
        if (teamwork.support(ctx)) return;
        life.urgentArmor(ctx);
        if ((p.tickCount + p.getId()) % 10 == 0) outnumberedBy = countOdds(p);
        // Low health: pull out to heal if there is anything to heal with. Badly outnumbered and hurt:
        // fall back to the team even without heals (a human doesn't 1v3 on half health).
        int pullOut = PbxMod.config().retreatHealth;
        boolean swarmed = outnumberedBy >= 2 && ctx.hp() <= 12 && bot.difficulty.ordinal() >= 1;
        // One more hit and they are dead: nobody runs from that.
        boolean nearlyWon = target.getHealth() + target.getAbsorptionAmount() <= Math.min(5f, ctx.hp()) && ctx.dist < 5
                && !Gear.TOTEM.test(target.getOffhandItem());
        if (pullOut > 0 && !nearlyWon && retreatTicks == 0 && retreatCooldown == 0 && bot.has(Style.RETREAT)
                && (swarmed || ctx.hp() <= (aggression < -0.35f ? pullOut + 3 : pullOut)) && !Missions.neverRetreat(bot)
                && (swarmed || body.has(Gear.GAPPLE) || body.has(Gear.SPLASH_HEAL) || body.has(Gear.DRINK_HEAL))) {
            retreatTicks = 120;
            retreatCooldown = 300;
            dive.newRetreat();
            state = State.RETREAT;
            note(swarmed ? "outnumbered - falling back" : "retreating to heal");
            retreat(p);
            return;
        }
        if (dive.airborne()) {
            dive.tick(ctx, mace, false, survival.consuming());
            return;
        }
        if (spear.charging()) {
            spear.tick(ctx);
            return;
        }
        if (tactics.maceCounter(ctx, melee)) return;
        if (mace.busy()) {
            mace.tick(ctx);
            return;
        }
        if (explosives.tick(ctx)) {
            keepDistance(p, 3.2);
            return;
        }
        if (tactics.pearlCatch(ctx)) return;
        boolean far = ctx.dist > 8;
        // The front row is full: keep the ring, shoot if we can, wait for a place.
        int seats = PbxMod.config().maxMeleeAttackers;
        boolean ringed = seats > 0 && rank >= seats && ctx.dist < 14 && ctx.boxDistance() > 2.2 && !swarmedRing(p);
        if (far && dive.capable(ctx) && dive.tick(ctx, mace, false, survival.consuming())) return;
        // A loaded crossbow fires as they walk in, before the sword comes out.
        if (!ranged.busy() && ranged.opener(ctx)) return;
        if (far && tactics.pearl(ctx, false)) return;
        boolean ranger = (ringed || Squads.role(bot) == Squads.Role.RANGER || Missions.overwatch(bot)) && Ranged.armed(ctx);
        boolean unreachable = ctx.dist > 3.5 && ((target.isInWater() && !p.isInWater() && ctx.flat > 4)
                || (nav.stuck() && ctx.dy > 2.5) || stale > 100);
        if (ranged.busy() || ((far || ranger || unreachable) && ranged.tick(ctx, ranger, unreachable))) {
            if (ranged.busy()) rangedFootwork(p);
            return;
        }
        if (ringed) {
            aim.at(body, target, bot.difficulty);
            approach.ring(ctx, rank, strafeDir);
            return;
        }
        // Squad ranger between shots: hang back behind the fighters.
        if (ranger && ctx.dist > 3.5 && ctx.dist < 11) {
            aim.at(body, target, bot.difficulty);
            rangedFootwork(p);
            return;
        }
        if (ranged.windKnockback(ctx) || ranged.throwable(ctx)) return;
        if (spear.tick(ctx)) return;
        if (mace.tick(ctx)) return;
        if (tactics.headWeb(ctx) || tactics.lava(ctx)) {
            aim.at(body, target, bot.difficulty);
            footwork(p);
            return;
        }
        if (water.breakBubble(ctx) || water.drain(ctx)) {
            footwork(p);
            return;
        }
        if (tactics.wallWeb(ctx)) {
            footwork(p);
            return;
        }
        tactics.webTarget(ctx);
        boolean ledgeShot = ledgeReady(p);
        melee.knockMode(tactics.wallWebCell() != null || ledgeShot);

        // Head-webbed target: aim low under the web (Melee crouches and holds sprint).
        if (Melee.headWebbed(ctx) && ctx.boxDistance() < ctx.reach() + 1.5) aim.at(body, Melee.feetPoint(ctx), bot.difficulty);
        else aim.at(body, target, bot.difficulty);
        // Digging toward them owns the hands (the pickaxe is out): no swings this tick.
        boolean digging = footwork(p);
        if (dodge.sidestepTicks() > 0 && !digging) body.moveToward(dodge.sx(), dodge.sz(), 1f);
        if (digging) return;
        melee.tick(ctx, mace);
    }

    /**
     * Back stab: circle the way that takes us out of their crosshair. A strafe
     * direction with a component along their look moves us across their front;
     * the other one walks us round to their back, where they cannot see us
     * swing (or shield what they cannot see).
     */
    private static int backstabDir(BotPlayer p, LivingEntity t) {
        Vec3 to = t.position().subtract(p.position());
        Vec3 look = t.getLookAngle();
        double sideX = -to.z, sideZ = to.x;      // the strafeDir = +1 direction
        return sideX * look.x + sideZ * look.z > 0 ? -1 : 1;
    }

    /** On the ring but somebody is right on us: that is our fight then. */
    private boolean swarmedRing(BotPlayer p) {
        return target.getLastHurtByMob() != p && now() - lastHurtTick < 20 && ctx.dist < 4;
    }

    private int jitterTimer;
    private int jitterDir;

    /**
     * Approach, then strafe and space at melee range.
     * @return true if the tick went on digging (a block is being mined)
     */
    private boolean footwork(BotPlayer p) {
        double box = ctx.boxDistance();
        double reach = melee.fightReach(ctx);
        // Stand off a mace user who is up in the air above us.
        if (bot.has(Style.MACE_COUNTER) && Gear.MACE.test(target.getMainHandItem()) && !target.onGround()
                && ctx.dy > 2 && ctx.flat < 6) {
            nav.flee(body, target.position(), true);
            return false;
        }
        if (box > reach - 0.2) {
            // Towered up out of reach: break the block under them. Walled off: dig through.
            if (dig.breakPillar(ctx)) return true;
            if (dig.tick(ctx)) return build.mining();

            Vec3 goal = target.position();
            if (bot.difficulty.predicts) goal = goal.add(target.getKnownMovement().multiply(1, 0, 1).scale(Math.min(12, ctx.dist / 2)));
            if (approach.dance(ctx, strafeDir)) return false;
            goal = approach.goal(ctx, goal);
            if (ctx.dy > 3 && ctx.flat < 4 && bot.has(Style.PLACE_BLOCKS) && !nav.hasPath()) {
                if (nav.pillar(body, aim)) return false;
            }
            nav.moveTo(body, goal, melee.maySprint(), false);
            // Someone drawing a bow at us: weave in instead of running a straight line they can lead.
            if (bot.has(Style.DODGE_ARROWS) && box > reach + 2 && Dodge.beingAimedAt(ctx)) body.strafe(dodge.zig(ctx));
            body.sprint(melee.maySprint() && body.forwardInput() > 0.5f);
            // Sprint-jumping is faster than sprinting on flat ground - players chase this way.
            if (bot.has(Style.SPRINT_JUMP) && box > reach + 2.5 && p.onGround() && p.isSprinting()
                    && Math.abs(ctx.dy) < 1.2 && !p.horizontalCollision && ThreadLocalRandom.current().nextFloat() < bot.difficulty.combo) {
                body.jump();
            }
            return false;
        }
        if (dig.active()) dig.reset();
        // S-tap: a short step back after a hit so their counter-swing whiffs.
        if (melee.stapping()) {
            body.keyboard(true);
            Vec3 away = p.position().subtract(target.position());
            body.moveToward(away.x, away.z, 1f);
            body.sprint(false);
            return false;
        }
        body.keyboard(true);
        // Wall web hung behind them: get on the far side, then drive through with a sprint hit.
        BlockPos wallWeb = tactics.wallWebCell();
        if (wallWeb != null) {
            Vec3 t = target.position();
            double wx = wallWeb.getX() + 0.5 - t.x, wz = wallWeb.getZ() + 0.5 - t.z;
            double wl = Math.hypot(wx, wz);
            if (wl > 0.05) {
                wx /= wl;
                wz /= wl;
                double sx = t.x - wx * (reach - 0.7) - p.getX(), sz = t.z - wz * (reach - 0.7) - p.getZ();
                if (Math.hypot(sx, sz) > 0.7) {
                    body.moveToward(sx, sz, 1f);
                    body.sprint(false);
                } else {
                    body.moveToward(wx, wz, 1f);
                    body.sprint(melee.maySprint());
                }
                return false;
            }
        }
        // Webbed target: they can't go anywhere - no circling. Hold the edge of reach and just
        // step a little side to side, the way a player waits on a webbed opponent.
        boolean trapped = Tactics.webbed(target) || Melee.headWebbed(ctx);
        if (trapped && --jitterTimer <= 0) {
            jitterTimer = 5 + ThreadLocalRandom.current().nextInt(9);
            int r = ThreadLocalRandom.current().nextInt(10);
            jitterDir = r < 3 ? 0 : r < 7 ? strafeDir : -strafeDir;
        }
        // In range: strafe around them, keep the gap near the edge of reach.
        // Backstab a shield: no axe to disable it, so walk round it - a shield only covers the front.
        boolean flank = !trapped && bot.has(Style.BACKSTAB) && Melee.shieldInTheWay(ctx) && !body.has(Gear.AXE);
        if (flank) strafeDir = backstabDir(p, target);
        // Squad surround: work round to our own angle so they can only face one of us.
        boolean slotting = false;
        double slot = Squads.slot(bot);
        // They're fighting with their back near a drop: get on the safe side so every hit pushes them at it.
        if (ledge != null) slot = Math.atan2(-ledge.z, -ledge.x);
        if (!trapped && !flank && !Double.isNaN(slot)) {
            double cur = Math.atan2(p.getZ() - target.getZ(), p.getX() - target.getX());
            double diff = Mth.wrapDegrees(Math.toDegrees(slot - cur));
            if (Math.abs(diff) > 25) {
                strafeDir = diff > 0 ? -1 : 1;
                slotting = true;
            }
        }
        int side = trapped ? jitterDir : strafeDir;
        // Good players read the exchange: in as our swing comes back, out while theirs is ready.
        if (!trapped && !flank && ledge == null && bot.has(Style.DUEL_SENSE)) {
            double[] step = duel.step(ctx, reach, strafeDir, slotting ? strafeDir : 0);
            if (step != null) {
                separate(p);
                double sx = step[0] + sepX, sz = step[1] + sepZ;
                if (Math.hypot(sx, sz) < 0.05) body.stop();
                else body.moveToward(sx, sz, 1f);
                body.sprint(melee.maySprint() && step[2] > 0 && body.forwardInput() > 0.3f);
                if (p.horizontalCollision && p.onGround()) body.jump();
                return false;
            }
        }
        Vec3 to = target.position().subtract(p.position());
        double sideX = -to.z * side, sideZ = to.x * side;
        double want = flank ? 1.8 : trapped ? reach - 0.45 : reach - 0.6;
        double radial = box - want;                       // >0 means too far
        float strafeSkill = flank ? 1.6f : slotting ? 1.2f : trapped ? 0.3f : bot.has(Style.STRAFE) ? bot.difficulty.strafeSkill : 0f;
        double mx = to.x * radial * 1.5 + sideX * strafeSkill * 0.8;
        double mz = to.z * radial * 1.5 + sideZ * strafeSkill * 0.8;
        separate(p);
        mx += sepX;
        mz += sepZ;
        // Never walk into a web ourselves (theirs, or the one we just put on them).
        double ml = Math.hypot(mx, mz);
        if (ml > 1.0E-3) {
            BlockPos ahead = BlockPos.containing(p.getX() + mx / ml * 0.6, p.getY() + 0.1, p.getZ() + mz / ml * 0.6);
            if (p.level().getBlockState(ahead).is(net.minecraft.world.level.block.Blocks.COBWEB)
                    || p.level().getBlockState(ahead.above()).is(net.minecraft.world.level.block.Blocks.COBWEB)) {
                mx = sideX * 0.4 - to.x * 0.2;
                mz = sideZ * 0.4 - to.z * 0.2;
            }
        }
        body.moveToward(mx, mz, 1f);
        body.sprint(melee.maySprint() && body.forwardInput() > 0.3f);
        if (p.horizontalCollision && p.onGround()) body.jump();
        return false;
    }

    private Vec3 ledge;
    private int ledgeTimer;

    /**
     * Better players use the map: a target next to a cliff, the void or lava gets knocked into it.
     * Looks for such an edge now and then, and says when we are lined up to hit them over it.
     */
    private boolean ledgeReady(BotPlayer p) {
        if (bot.difficulty.combo < 0.8f || ctx.dist > 7 || !(target instanceof Player)) {
            ledge = null;
            return false;
        }
        if (--ledgeTimer <= 0) {
            ledgeTimer = 10;
            Vec3 found = target.onGround() ? Nav.ledgeNear((ServerLevel) p.level(), target.position()) : ledge;
            if (found != null && ledge == null) note("knocking them off the edge");
            ledge = found;
        }
        if (ledge == null) return false;
        Vec3 to = target.position().subtract(p.position());
        double len = Math.hypot(to.x, to.z);
        return len > 0.3 && (to.x * ledge.x + to.z * ledge.z) / len > 0.8;
    }

    private double sepX, sepZ;

    /** Squads spread out instead of stacking inside each other. */
    private void separate(BotPlayer p) {
        if ((p.tickCount & 1) == 1) return;      // keep last tick's push
        sepX = sepZ = 0;
        for (ServerPlayer other : Crowd.of((ServerLevel) p.level()).list(p.position(), 1.8)) {
            if (other == p || !(other instanceof BotPlayer)) continue;
            double dx = p.getX() - other.getX(), dz = p.getZ() - other.getZ();
            double d2 = dx * dx + dz * dz;
            if (d2 < 2.25 && d2 > 1.0E-4) {
                double f = (1.5 - Math.sqrt(d2)) / 1.5;
                sepX += dx * f * 2;
                sepZ += dz * f * 2;
            }
        }
    }

    private void keepDistance(BotPlayer p, double gap) {
        Vec3 to = target.position().subtract(p.position());
        double d = Math.sqrt(to.x * to.x + to.z * to.z);
        double radial = d - gap;
        body.moveToward(to.x * radial + -to.z * strafeDir * 0.6, to.z * radial + to.x * strafeDir * 0.6, 1f);
        body.sprint(false);
    }

    private void rangedFootwork(BotPlayer p) {
        // Strafe sideways while drawing; back off if they close in.
        Vec3 to = target.position().subtract(p.position());
        double radial = ctx.dist < 12 ? -1 : 0.2;
        body.moveToward(to.x * radial - to.z * strafeDir, to.z * radial + to.x * strafeDir, 0.6f);
    }

    /** Backs away while eating/drinking mid-fight. */
    private void kite(BotPlayer p) {
        if (target == null) return;
        Vec3 away = p.position().subtract(target.position());
        body.moveToward(away.x - away.z * strafeDir * 0.5, away.z + away.x * strafeDir * 0.5, 1f);
        aim.at(body, target, bot.difficulty);
    }

    /** Enemies near us minus friends near us (friends count for a bit more when they're healthy). */
    private int countOdds(BotPlayer p) {
        int enemies = 0, friends = 0;
        for (ServerPlayer o : Crowd.of((ServerLevel) p.level()).list(p.position(), 10)) {
            if (o == p) continue;
            if (Squads.allied(bot, o)) {
                if (o.getHealth() + o.getAbsorptionAmount() > 8) friends++;
            } else if (isEnemy(p, o) && (threats.containsKey(o.getUUID()) || o == target)) enemies++;
        }
        return enemies - friends - 1;
    }

    /**
     * Where to run when pulling out: toward the healthiest mate who is further from the enemy than
     * we are, so the chaser runs into the team. Null when nobody fits (plain flee then).
     */
    private Vec3 fallbackPoint(BotPlayer p) {
        if (target == null) return null;
        Vec3 best = null;
        double bestScore = -Double.MAX_VALUE, myGap = p.distanceToSqr(target);
        for (Bot m : Squads.mates(bot, 28)) {
            BotPlayer mp = m.entity();
            if (mp == null || mp.getHealth() + mp.getAbsorptionAmount() < 8) continue;
            double gap = mp.distanceToSqr(target);
            if (gap < myGap + 9) continue;   // they'd lead us back into it
            double score = Math.sqrt(gap) - p.distanceTo(mp) * 0.6 + (mp.getHealth() + mp.getAbsorptionAmount()) * 0.2;
            if (score > bestScore) {
                bestScore = score;
                best = mp.position();
            }
        }
        if (best == null) {
            Vec3 pack = Missions.groupLeaderPos(bot);
            if (pack != null && pack.distanceToSqr(target.position()) > myGap + 9) best = pack;
        }
        return best;
    }

    private void retreat(BotPlayer p) {
        if (target == null) {
            retreatTicks = 0;
            return;
        }
        if (--retreatTicks <= 0 || ctx.hp() >= 15) {
            retreatTicks = 0;
            state = State.FIGHT;
            return;
        }
        if (dive.airborne() || dive.tick(ctx, mace, true, survival.consuming())) return;
        if (ctx.dist < 6 && tactics.windEscape(ctx)) return;
        if (ctx.dist < 10 && tactics.pearl(ctx, true)) return;
        if (ctx.dist < 5 && ctx.hp() < 8 && survival.chorus(ctx)) return;
        Vec3 safe = fallbackPoint(p);
        if (safe != null) nav.moveTo(body, safe, true, true);
        else nav.flee(body, target.position(), true);
        if (ctx.dist < 3.5) {
            // Cornered: swing anyway.
            aim.at(body, target, bot.difficulty);
            melee.tick(ctx, mace);
        }
    }

    // --- idle behaviours -------------------------------------------------------------

    private void follow(BotPlayer p) {
        Order o = bot.order;
        Player leader = o.subject == null ? null : p.level().getPlayerByUUID(o.subject);
        // Went through a portal: go after them.
        if (leader == null && o.subject != null && PbxMod.config().followTeleport && (now() + thinkOffset) % 40 == 0) {
            ServerPlayer away = p.level().getServer().getPlayerList().getPlayer(o.subject);
            if (away != null && away.isAlive() && away.onGround() && !away.isSpectator()) {
                p.teleportTo((ServerLevel) away.level(), away.getX(), away.getY(), away.getZ(), java.util.Set.of(), away.getYRot(), 0f, true);
                p.hasChangedDimension();       // a real client confirms the new world; we do it for the bot
                nav.reset();
                return;
            }
        }
        if (leader == null) {
            idle(p);
            return;
        }
        double d = p.distanceTo(leader);
        if (d > 48 && PbxMod.config().followTeleport && leader.onGround()) {
            p.teleportTo((ServerLevel) leader.level(), leader.getX(), leader.getY(), leader.getZ(),
                    java.util.Set.of(), leader.getYRot(), 0f, true);
            nav.reset();
            return;
        }
        double angle = (bot.id.hashCode() & 7) * (Math.PI / 4.0);
        double radius = 2.5 + ((bot.id.hashCode() >> 3) & 3);
        Vec3 spot = org.altarsmp.pbx.ai.team.Formations.slot(bot, leader, now());
        boolean shaped = spot != null;
        if (!shaped) spot = leader.position().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
        if (horizontal(p.position(), spot) > (shaped ? 0.8 : 1.5)) {
            nav.moveTo(body, spot, d > 7, true);
        } else {
            body.stop();
            lookAt(leader);
        }
    }

    private void patrol(BotPlayer p) {
        Order o = bot.order;
        Vec3 goal = o.patrolLeg ? new Vec3(o.x2, o.y2, o.z2) : new Vec3(o.x, o.y, o.z);
        if (nav.moveTo(body, goal, false, true) < 1.5) o.patrolLeg = !o.patrolLeg;
    }

    private int wanderTicks;

    /**
     * Roaming: strolls around home (squad members stay near their leader, as a
     * pack), stops to look around, now and then goes to chop a tree or mine
     * some stone, greets the bots it passes, tops up mates' supplies.
     */
    private void wander(BotPlayer p) {
        if (life.tick(ctx, true)) return;
        if (teamwork.shareGear(ctx) || teamwork.social(ctx)) return;
        if (ranged.preload(ctx)) {
            body.stop();
            return;
        }
        Vec3 pack = Missions.groupLeaderPos(bot);
        if (pack == null) pack = Squads.packAnchor(bot);
        // The leader walked off: catch up rather than finishing a pause.
        if (pack != null && horizontal(p.position(), pack) > 12) {
            wanderPause = 0;
            wanderGoal = pack;
        }
        if (wanderPause > 0) {
            wanderPause--;
            body.stop();
            idleLook(p);
            return;
        }
        if (wanderGoal == null || horizontal(p.position(), wanderGoal) < 1.5 || ++wanderTicks > 400 || nav.stuck()) {
            wanderTicks = 0;
            var r = ThreadLocalRandom.current();
            if (r.nextFloat() < (pack == null ? 0.3f : 0.12f) && life.startHobby(ctx)) {
                wanderGoal = null;
                return;
            }
            Vec3 base = pack != null ? pack : bot.home == null || bot.home.equals(Vec3.ZERO) ? p.position() : bot.home;
            double rad = pack != null ? 5 : Math.max(4, PbxMod.config().roamRadius);
            wanderGoal = base.add(r.nextDouble(-rad, rad), 0, r.nextDouble(-rad, rad));
            wanderPause = pack != null ? 10 + r.nextInt(40) : 20 + r.nextInt(100);
            return;
        }
        boolean hurry = pack != null && horizontal(p.position(), pack) > 8;
        nav.moveTo(body, wanderGoal, hurry, true);
    }

    private void idle(BotPlayer p) {
        boolean roam = bot.order.type == Order.Type.NONE && bot.mode != Mode.GUARD;
        if (state == State.IDLE && celebrate == 0) {
            if (life.tick(ctx, roam)) return;
            if (ranged.preload(ctx)) {
                body.stop();
                return;
            }
            if (teamwork.shareGear(ctx) || teamwork.social(ctx)) return;
        }
        body.stop();
        body.holdJump(p.isInWater());
        if (celebrate > 0) {
            // The crouch-spam over the loot every PvP player does.
            celebrate--;
            body.sneak(celebrate > 0 && (celebrate / 3) % 2 == 0);
            float[] r = body.rotationTo(celebrateAt);
            body.look(body.yaw() + Mth.wrapDegrees(r[0] - body.yaw()) * 0.3f, body.pitch() + (r[1] - body.pitch()) * 0.3f);
            return;
        }
        idleLook(p);
    }

    private int celebrate;
    private Vec3 celebrateAt = Vec3.ZERO;

    /** Just killed a player: maybe crouch-spam over where they died. */
    public void celebrate(Vec3 at) {
        if (ThreadLocalRandom.current().nextFloat() > 0.6f) return;
        celebrateAt = at;
        celebrate = 14 + ThreadLocalRandom.current().nextInt(16);
    }

    private int lookTimer;
    private float idleYaw;

    private Player lookPlayer;
    private int lookPlayerTimer;

    private void idleLook(BotPlayer p) {
        if (--lookPlayerTimer <= 0) {
            lookPlayerTimer = 10;
            Player near = p.level().getNearestPlayer(p, 8);
            // People glance at other players; bots at each other only some of the time.
            lookPlayer = near != null && !(near instanceof BotPlayer && ThreadLocalRandom.current().nextBoolean()) ? near : null;
        }
        if (lookPlayer != null && lookPlayer.isAlive() && lookPlayer.distanceToSqr(p) < 100) {
            lookAt(lookPlayer);
            return;
        }
        if (--lookTimer <= 0) {
            lookTimer = 40 + ThreadLocalRandom.current().nextInt(80);
            idleYaw = p.getYRot() + ThreadLocalRandom.current().nextFloat(-90, 90);
        }
        body.look(p.getYRot() + Mth.wrapDegrees(idleYaw - p.getYRot()) * 0.1f, p.getXRot() * 0.9f);
    }

    private void lookAt(LivingEntity e) {
        float[] r = body.rotationTo(e.getEyePosition());
        body.look(body.yaw() + Mth.wrapDegrees(r[0] - body.yaw()) * 0.25f, body.pitch() + (r[1] - body.pitch()) * 0.25f);
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    public Iterator<UUID> threatIds() {
        return threats.keySet().iterator();
    }
}
