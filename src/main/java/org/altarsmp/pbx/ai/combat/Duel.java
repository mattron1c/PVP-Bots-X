package org.altarsmp.pbx.ai.combat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.util.Gear;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The thinking part of a sword fight. Three jobs:
 * <ul>
 *   <li><b>Phase</b> - who has the momentum: opening, neutral, we are comboing, they are comboing us,
 *       or they just made a mistake worth punishing.</li>
 *   <li><b>Habits</b> - what this opponent tends to do (swings early, holds a shield, jumps for crits,
 *       runs when hurt, always strafes one way), learned from watching them and kept for the whole
 *       fight, so the same trick works on the bot less each time.</li>
 *   <li><b>Feet</b> - nine possible steps are played forward half a second against where the opponent is
 *       heading, and scored by who would get to swing first. That is what makes the bot step in as its
 *       own swing comes back and out while theirs is ready.</li>
 * </ul>
 * Plain arithmetic on a handful of numbers, no world lookups except for the step finally chosen.
 */
public final class Duel {

    public enum Phase { OPENING, NEUTRAL, COMBO, PRESSURED, PUNISH }

    /** What the bot has learned about one opponent. Values drift between 0 and 1. */
    public static final class Habits {
        UUID who;
        public float swingsEarly = 0.3f;
        public float shields = 0.2f;
        public float jumps = 0.3f;
        public float flees = 0.1f;
        /** -1 always strafes one way ... +1 always the other. */
        public float strafeBias;
        public float strafeFlips = 0.3f;
        public int seen;

        void drift() {
            swingsEarly += (0.3f - swingsEarly) * 0.002f;
            shields += (0.2f - shields) * 0.002f;
            jumps += (0.3f - jumps) * 0.002f;
        }
    }

    private static final int HORIZON = 10;
    /** Unit steps relative to the opponent: x = toward them, y = sideways. */
    private static final double[][] STEPS = {
            {1, 0}, {0.7071, 0.7071}, {0.7071, -0.7071}, {0, 1}, {0, -1}, {-0.7071, 0.7071}, {-0.7071, -0.7071}, {-1, 0}, {0, 0}};

    private Habits habits = new Habits();
    private Phase phase = Phase.OPENING;
    private long lastOurHit = -1000, lastTheirHit = -1000, fightStart = -1000;
    private int ourChain, theirChain;
    private boolean wasSwinging, wasBlocking, wasGrounded = true;
    private double lastSide;
    private int choice = 8;
    private int hold;
    private long punishUntil;

    public Phase phase() { return phase; }
    public Habits habits() { return habits; }
    public int chain() { return ourChain; }
    public int pressure() { return theirChain; }

    public void reset() {
        phase = Phase.OPENING;
        ourChain = theirChain = 0;
        lastOurHit = lastTheirHit = fightStart = -1000;
        choice = 8;
        hold = 0;
        punishUntil = 0;
    }

    public void landed(long tick) {
        ourChain = tick - lastOurHit < 26 && lastTheirHit < lastOurHit ? ourChain + 1 : 1;
        lastOurHit = tick;
        theirChain = 0;
    }

    public void taken(long tick) {
        theirChain = tick - lastTheirHit < 26 && lastOurHit < lastTheirHit ? theirChain + 1 : 1;
        lastTheirHit = tick;
        ourChain = 0;
    }

    /** Watches the opponent once a tick while fighting. */
    public void watch(Ctx c) {
        LivingEntity t = c.target;
        if (t == null) return;
        if (habits.who == null || !habits.who.equals(t.getUUID())) {
            // A new face: start from a blank page.
            habits = new Habits();
            habits.who = t.getUUID();
            reset();
        }
        if (c.dist < 8) habits.seen++;
        if (fightStart < 0 || c.tick - Math.max(lastOurHit, lastTheirHit) > 100 && c.dist > 10) fightStart = c.tick;
        habits.drift();
        boolean swinging = t.swinging;
        if (swinging && !wasSwinging && c.dist < 7) {
            boolean outside = c.dist - 0.3 > 3.05;
            habits.swingsEarly += ((outside ? 1f : 0f) - habits.swingsEarly) * 0.12f;
            // They missed and their swing is on cooldown: that is our window.
            if (outside && c.dist < 5 && c.tick - lastTheirHit > 8) punishUntil = c.tick + 9;
        }
        wasSwinging = swinging;
        boolean blocking = t.isBlocking();
        if (blocking != wasBlocking && c.dist < 6) habits.shields += ((blocking ? 1f : 0f) - habits.shields) * 0.1f;
        wasBlocking = blocking;
        boolean ground = t.onGround();
        if (c.dist < 5 && (c.tick & 3) == 0) habits.jumps += ((ground ? 0f : 1f) - habits.jumps) * 0.04f;
        wasGrounded = ground;
        Vec3 v = t.getKnownMovement();
        Vec3 to = t.position().subtract(c.self().position());
        double len = Math.max(0.2, Math.hypot(to.x, to.z));
        double side = (-to.z * v.x + to.x * v.z) / len;
        if (Math.abs(side) > 0.05) {
            if (Math.signum(side) != Math.signum(lastSide) && lastSide != 0) habits.strafeFlips = Math.min(1f, habits.strafeFlips + 0.08f);
            else habits.strafeFlips *= 0.995f;
            habits.strafeBias += ((float) Math.signum(side) - habits.strafeBias) * 0.03f;
            lastSide = side;
        }
        double away = (to.x * v.x + to.z * v.z) / len;
        if ((c.tick & 7) == 0) habits.flees += ((away > 0.15 ? 1f : 0f) - habits.flees) * 0.05f;

        boolean busy = t.isUsingItem() && !Gear.SHIELD.test(t.getUseItem());
        if (busy || Melee.shieldDisabled(t)) punishUntil = Math.max(punishUntil, c.tick + 4);
        Phase p;
        if (c.tick < punishUntil) p = Phase.PUNISH;
        else if (ourChain >= 2 && c.tick - lastOurHit < 26) p = Phase.COMBO;
        else if (theirChain >= 2 && c.tick - lastTheirHit < 26) p = Phase.PRESSURED;
        else if (c.tick - fightStart < 60 && lastOurHit < fightStart && lastTheirHit < fightStart) p = Phase.OPENING;
        else p = Phase.NEUTRAL;
        phase = p;
    }

    /** Ticks the opponent needs before their next full swing. */
    private static double theirWait(LivingEntity t) {
        if (!(t instanceof Player pl)) return 0;
        double delay = pl.getCurrentItemAttackStrengthDelay();
        return Math.max(0, (1.0 - pl.getAttackStrengthScale(0f)) * delay - 1);
    }

    /**
     * Picks this tick's step. The result is a world direction (x, z), or null to let the ordinary
     * footwork decide (no player to read, or a skill level that doesn't plan ahead).
     *
     * @param slotSide -1/+1 when the squad wants us further round them, 0 when it doesn't care
     */
    public double[] step(Ctx c, double reach, int strafeDir, double slotSide) {
        if (c.d.combo < 0.8f || !(c.target instanceof Player t) || c.dist > 7) return null;
        if (hold > 0) hold--;
        Vec3 me = c.self().position(), him = t.position(), v = t.getKnownMovement();
        double tx = him.x - me.x, tz = him.z - me.z;
        double dist = Math.max(0.05, Math.hypot(tx, tz));
        tx /= dist;
        tz /= dist;
        // Their movement, in the same toward/sideways frame.
        double vf = v.x * tx + v.z * tz, vs = -v.x * tz + v.z * tx;
        double delay = c.self().getCurrentItemAttackStrengthDelay();
        double myWait = Math.max(0, (c.d.chargeThreshold - c.body.charge()) * delay);
        if (t.invulnerableTime > 10) myWait = Math.max(myWait, t.invulnerableTime - 10);
        double hisWait = theirWait(t);
        if (c.self().invulnerableTime > 10) hisWait = Math.max(hisWait, c.self().invulnerableTime - 10);
        // How much their swing matters: a lot when we are hurt or losing trades, nothing while they eat.
        float aggro = c.brain.aggression();
        double fear = 7.0 - 3.0 * aggro + (c.hp() < 9 ? 3 : 0);
        if (phase == Phase.PUNISH) fear *= 0.25;
        if (phase == Phase.COMBO) fear *= 0.55;
        if (phase == Phase.PRESSURED) fear *= 1.4;
        Vec3 look = t.getLookAngle();
        boolean facing = -(look.x * tx + look.z * tz) > 0.3;
        if (!facing) fear *= 0.3;
        var range = t.getMainHandItem().get(DataComponents.ATTACK_RANGE);
        double hisReach = range != null ? range.maxReach() : 3.0;
        double yGap = Math.max(0, Math.abs(c.dy) - 1.0);
        double mySpeed = c.self().getSpeed() * 2.0;            // sprinting on open ground, blocks per tick
        double bestScore = -1.0E9;
        int best = 8;
        for (int i = 0; i < STEPS.length; i++) {
            double f = STEPS[i][0], s = STEPS[i][1];
            double speed = f > 0.5 ? mySpeed * 1.25 : mySpeed * 0.95;
            double x = dist, y = 0;              // their position relative to us
            double hv = vf, hs = vs;
            double score = 0;
            boolean hit = false, struck = false;
            for (int k = 1; k <= HORIZON; k++) {
                x += hv - f * speed;
                y += hs - s * speed;
                hv *= 0.94;
                hs *= 0.94;
                double d = Math.sqrt(x * x + y * y + yGap * yGap) - 0.3;
                if (!hit && k >= myWait && d <= reach - 0.05 && d > 0.2) {
                    score += 10 - k * 0.35;
                    hit = true;
                }
                if (!struck && k >= hisWait && d <= hisReach + 0.05) {
                    score -= fear - k * 0.25;
                    struck = true;
                }
                if (d < 1.0) score -= 0.5;       // nose to nose nobody aims well
                if (k > 3 && k < myWait && d > reach + 0.1 && d < reach + 0.9) score += 0.35;
                if (d > reach + 2.0) score -= 0.4;
            }
            // Sideways steps are harder to hit and carry us round to where they aren't looking.
            if (s != 0) {
                score += 0.5 + 0.4 * c.d.strafeSkill;
                if (Math.signum(s) == strafeDir) score += 0.7;
                if (slotSide != 0 && Math.signum(s) == Math.signum(slotSide)) score += 2.2;
            }
            // Someone who swings at air is worth baiting: hover just outside their reach.
            if (phase == Phase.NEUTRAL && habits.swingsEarly > 0.45f && i == 8) score += habits.swingsEarly;
            if (phase == Phase.COMBO && f > 0) score += 1.6;
            if (i == choice) score += hold > 0 ? 2.5 : 0.8;
            if (score > bestScore && !blocked(c, tx * f - tz * s, tz * f + tx * s, i)) {
                bestScore = score;
                best = i;
            }
        }
        if (best != choice) {
            choice = best;
            hold = 3 + ThreadLocalRandom.current().nextInt(4);
        }
        double f = STEPS[best][0], s = STEPS[best][1];
        return new double[]{tx * f - tz * s, tz * f + tx * s, f};
    }

    /** Would this step put us in a wall or a web? (Edges are guarded by the body itself.) */
    private static boolean blocked(Ctx c, double dx, double dz, int i) {
        if (i == 8) return false;
        var lvl = (ServerLevel) c.self().level();
        BlockPos p = BlockPos.containing(c.self().getX() + dx * 0.8, c.self().getY() + 0.1, c.self().getZ() + dz * 0.8);
        return !Nav.passable(lvl, p.above()) || lvl.getBlockState(p).is(net.minecraft.world.level.block.Blocks.COBWEB)
                || lvl.getBlockState(p.above()).is(net.minecraft.world.level.block.Blocks.COBWEB);
    }
}
