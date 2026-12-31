package org.altarsmp.pbx.ai.combat;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.ai.team.Squads;
import org.altarsmp.pbx.bot.Style;

import java.util.concurrent.ThreadLocalRandom;

/**
 * How a bot closes in. Running in a straight line at someone is easy to read, so:
 * <ul>
 *   <li>flankers of a squad swing wide and arrive from the side or back while the others hold the front;</li>
 *   <li>an opponent busy with somebody else gets approached from behind;</li>
 *   <li>a lone bot curves in, changes the side it curves to, and sometimes stops short to make the
 *       opponent swing first;</li>
 *   <li>a crowd chasing one player fans out instead of running in single file;</li>
 *   <li>when enough bots are already swinging, the rest keep a ring round the fight and cut off the way out.</li>
 * </ul>
 */
public final class Approach {

    private double curve, curveGoal;
    private int curveTimer;
    private int danceTicks;
    private boolean danced;
    private String mode = "";

    public void reset() {
        curve = curveGoal = 0;
        curveTimer = danceTicks = 0;
        danced = false;
        mode = "";
    }

    public String mode() {
        return mode;
    }

    /** Where to run instead of straight at them. */
    public Vec3 goal(Ctx c, Vec3 straight) {
        mode = "";
        if (c.dist < 3.6 || c.dist > 30 || Math.abs(c.dy) > 2.5 || c.nav.hasPath() || !c.has(Style.FLANK)) return straight;
        Vec3 me = c.self().position(), him = c.target.position();
        double tx = him.x - me.x, tz = him.z - me.z, len = Math.max(0.1, Math.hypot(tx, tz));
        tx /= len;
        tz /= len;

        // Squad flank: our own side of them, reached in an arc that never crosses their front.
        if (Squads.role(c.bot) == Squads.Role.FLANKER) {
            double slot = Squads.slot(c.bot);
            if (!Double.isNaN(slot)) {
                double r = Math.max(2.2, Math.min(7.5, len * 0.6));
                Vec3 at = arc(him, Math.atan2(me.z - him.z, me.x - him.x), slot, r);
                if (free(c, at)) {
                    mode = "flanking";
                    return at;
                }
            }
        }
        // They are looking at somebody else: come in from behind.
        Vec3 look = c.target.getLookAngle();
        double facing = -(look.x * tx + look.z * tz);
        if (c.target instanceof Player && c.d.combo >= 0.55f && facing < 0.2 && len < 14 && len > 4.5) {
            Vec3 at = him.subtract(look.x * 2.2, 0, look.z * 2.2);
            if (free(c, at)) {
                mode = "going for their back";
                return at;
            }
        }
        // A crowd on one player: fan out by a fixed lane per bot.
        int crowd = PbxMod.bots().attackersOn(c.target.getUUID(), c.bot);
        if (crowd >= 2) {
            int lane = Math.floorMod(c.bot.id.hashCode(), 7) - 3;
            double fan = Math.min(1, (len - 3) / 9) * lane * Math.min(1.6, 0.5 + crowd * 0.15);
            Vec3 at = straight.add(-tz * fan, 0, tx * fan);
            if (Math.abs(fan) > 0.4 && free(c, at)) return at;
            return straight;
        }
        if (c.d.strafeSkill < 0.4f) return straight;
        // Alone: curve in, wider against a raised shield or a drawn bow.
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (--curveTimer <= 0) {
            curveTimer = 20 + r.nextInt(30);
            double wide = Melee.shieldInTheWay(c) || Dodge.beingAimedAt(c) ? 4.5 : 2.6;
            curveGoal = (r.nextBoolean() ? 1 : -1) * r.nextDouble(0.4, 1) * wide * c.d.strafeSkill;
        }
        curve += (curveGoal - curve) * 0.07;
        double fade = Math.min(1, Math.max(0, (len - 3.4) / 5));
        Vec3 at = straight.add(-tz * curve * fade, 0, tx * curve * fade);
        return free(c, at) ? at : straight;
    }

    /**
     * Stopping short on the way in, side-stepping at the edge of the fight for a moment. Players do it
     * to make the other one commit first. @return true while it owns the feet
     */
    public boolean dance(Ctx c, int strafeDir) {
        if (c.dist > 12) danced = false;
        if (danceTicks > 0) {
            danceTicks--;
            Vec3 to = c.target.position().subtract(c.self().position());
            // The moment they commit (or turn away) the dance is over and we go.
            Vec3 v = c.target.getKnownMovement();
            double toward = -(v.x * to.x + v.z * to.z) / Math.max(0.1, Math.hypot(to.x, to.z));
            if (c.dist < 4.2 || toward < -0.12 || c.target.isUsingItem()) {
                danceTicks = 0;
                return false;
            }
            double radial = c.dist - 5.2;
            c.body.keyboard(true);
            c.body.moveToward(to.x * radial * 0.3 - to.z * strafeDir, to.z * radial * 0.3 + to.x * strafeDir, 1f);
            c.body.sprint(false);
            mode = "baiting";
            return true;
        }
        if (danced || c.dist > 6.5 || c.dist < 4.6 || c.d.combo < 0.85f || !(c.target instanceof Player) || !c.target.onGround()) return false;
        danced = true;
        boolean humanNear = c.brain.aggression() < 0.35f && PbxMod.bots().attackersOn(c.target.getUUID(), c.bot) == 0;
        if (!humanNear || !c.has(Style.FLANK) || c.target.isUsingItem() || !c.chance(0.35f)) return false;
        danceTicks = 8 + ThreadLocalRandom.current().nextInt(14);
        return true;
    }

    /** Enough bots are on them already: hold the ring, keep facing in, step into the gap they'd run through. */
    public void ring(Ctx c, int rank, int strafeDir) {
        Vec3 me = c.self().position(), him = c.target.position(), v = c.target.getKnownMovement();
        double radius = 5.2 + (rank % 3) * 1.1;
        double a = Math.atan2(me.z - him.z, me.x - him.x);
        // Slide round toward wherever they are running.
        double run = Math.hypot(v.x, v.z) > 0.1 ? Math.atan2(v.z, v.x) : a + strafeDir * 0.6;
        double diff = Math.atan2(Math.sin(run - a), Math.cos(run - a));
        double goal = a + Math.max(-0.7, Math.min(0.7, diff));
        Vec3 at = new Vec3(him.x + Math.cos(goal) * radius, him.y, him.z + Math.sin(goal) * radius);
        mode = "holding the ring";
        if (c.nav.hasPath() || c.dist > radius + 3) {
            c.nav.moveTo(c.body, at, true, false);
            return;
        }
        double dx = at.x - me.x, dz = at.z - me.z;
        c.body.keyboard(true);
        if (Math.hypot(dx, dz) < 0.5) c.body.stop();
        else c.body.moveToward(dx, dz, 1f);
        c.body.sprint(c.dist > radius + 1.5);
    }

    /** A point on the way round from angle a to the slot, at most 70 degrees further on. */
    private static Vec3 arc(Vec3 centre, double a, double slot, double r) {
        double diff = Math.atan2(Math.sin(slot - a), Math.cos(slot - a));
        double step = a + Math.max(-1.2, Math.min(1.2, diff));
        // Wide while there is still a way to go round, tight once we are on our side.
        double rr = Math.abs(diff) > 0.6 ? Math.max(r, 4.5) : r;
        return new Vec3(centre.x + Math.cos(step) * rr, centre.y, centre.z + Math.sin(step) * rr);
    }

    /** Somewhere to stand near this point, give or take a block of height. */
    private static boolean free(Ctx c, Vec3 at) {
        ServerLevel lvl = c.level();
        BlockPos p = BlockPos.containing(at.x, at.y + 0.1, at.z);
        for (int dy = 1; dy >= -2; dy--) {
            BlockPos q = p.above(dy);
            if (Nav.standable(lvl, q)) return true;
        }
        return false;
    }
}
