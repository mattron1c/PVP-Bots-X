package org.altarsmp.pbx.ai;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Projectile aim that matches the game's own flight model instead of a
 * drag-free parabola: every tick a projectile moves by its velocity, then
 * loses 1% of it to air drag and drops by its gravity. The shooter's own
 * motion is added at launch (vanilla does that), and the target is led by
 * where it will be when the shot lands - solved a couple of times, since the
 * lead changes the distance, which changes the flight time.
 */
public final class Ballistics {

    private Ballistics() {
    }

    /** Result: look angles, flight time in ticks, and whether the target is in range at all. */
    public record Shot(float yaw, float pitch, int ticks, boolean reachable) {
    }

    /**
     * @param speed   launch speed (bow: power*3, crossbow arrow 3.15, trident 2.5)
     * @param gravity per-tick drop (arrows and tridents 0.05)
     * @param drag    per-tick velocity multiplier (0.99 in air)
     */
    public static Shot solve(LivingEntity shooter, LivingEntity target, double speed, double gravity, double drag, boolean lead) {
        Vec3 eye = shooter.getEyePosition();
        Vec3 own = shooter.getDeltaMovement();
        Vec3 ownLaunch = new Vec3(own.x, shooter.onGround() ? 0 : own.y, own.z);
        Vec3 vel = target.getKnownMovement();
        Vec3 aim = target.position().add(0, target.getBbHeight() * 0.55, 0);
        Shot shot = null;
        int ticks = 0;
        for (int pass = 0; pass < 3; pass++) {
            Vec3 point = aim;
            if (lead && ticks > 0) {
                double t = Math.min(ticks, 40);
                double y = target.onGround() ? 0 : Mth.clamp(vel.y * t - 0.04 * t * t * 0.5, -3, 3);
                point = aim.add(vel.x * t, y, vel.z * t);
            }
            shot = solvePoint(eye, point, ownLaunch, speed, gravity, drag);
            if (shot.ticks == ticks) break;
            ticks = shot.ticks;
        }
        return shot;
    }

    /** Low-arc pitch that lands a shot on {@code point}: coarse scan, then bisection. */
    public static Shot solvePoint(Vec3 eye, Vec3 point, Vec3 launchAdd, double speed, double gravity, double drag) {
        double dx = point.x - eye.x, dz = point.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        double dy = point.y - eye.y;
        if (horizontal < 0.5) return new Shot(yaw, (float) -Math.toDegrees(Math.atan2(dy, Math.max(0.01, horizontal))), 1, true);
        // Height error at the target's distance, by elevation (radians, up positive). The low arc is
        // monotonic from straight down up to the max-range angle, so a sign change brackets the answer.
        double lo = Math.toRadians(-80), hi = Math.toRadians(-80);
        double errLo = heightError(lo, horizontal, dy, speed, gravity, drag, launchAdd, dx, dz);
        boolean found = false;
        if (errLo >= 0) return new Shot(yaw, 80f, flightTicks(lo, horizontal, speed, gravity, drag, launchAdd, dx, dz), true);
        for (int deg = -75; deg <= 50; deg += 5) {
            double a = Math.toRadians(deg);
            double e = heightError(a, horizontal, dy, speed, gravity, drag, launchAdd, dx, dz);
            if (errLo < 0 && e >= 0) {
                lo = Math.toRadians(deg - 5);
                hi = a;
                found = true;
                break;
            }
            errLo = e;
        }
        if (!found) {
            // Out of range: the max-range lob, so it lands as close as it can.
            double a = Math.toRadians(35);
            return new Shot(yaw, (float) -Math.toDegrees(a), flightTicks(a, horizontal, speed, gravity, drag, launchAdd, dx, dz), false);
        }
        for (int i = 0; i < 12; i++) {
            double mid = (lo + hi) / 2;
            if (heightError(mid, horizontal, dy, speed, gravity, drag, launchAdd, dx, dz) < 0) lo = mid;
            else hi = mid;
        }
        double a = (lo + hi) / 2;
        return new Shot(yaw, (float) -Math.toDegrees(a), flightTicks(a, horizontal, speed, gravity, drag, launchAdd, dx, dz), true);
    }

    /** Height of the projectile minus the target height when it has covered the horizontal distance. */
    private static double heightError(double elev, double horizontal, double dy, double speed, double gravity, double drag,
                                      Vec3 add, double dx, double dz) {
        double ux = dx / horizontal, uz = dz / horizontal;
        double vh = Math.cos(elev) * speed + add.x * ux + add.z * uz;
        double vy = Math.sin(elev) * speed + add.y;
        double h = 0, y = 0;
        for (int t = 0; t < 120; t++) {
            h += vh;
            y += vy;
            if (h >= horizontal) {
                double back = (h - horizontal) / Math.max(1.0E-4, vh);
                return y - vy * back - dy;
            }
            vh *= drag;
            vy = vy * drag - gravity;
            if (vh < 0.02) break;
        }
        return -1000;     // never got there
    }

    private static int flightTicks(double elev, double horizontal, double speed, double gravity, double drag, Vec3 add, double dx, double dz) {
        double ux = dx / horizontal, uz = dz / horizontal;
        double vh = Math.cos(elev) * speed + add.x * ux + add.z * uz;
        double h = 0;
        for (int t = 1; t < 120; t++) {
            h += vh;
            if (h >= horizontal) return t;
            vh *= drag;
            if (vh < 0.02) break;
        }
        return 120;
    }

    /**
     * True when a friendly bot stands near the straight line to the target -
     * the arrow would hit them first (and stop) instead of the enemy.
     */
    public static boolean allyInLine(LivingEntity shooter, LivingEntity target, java.util.function.Predicate<LivingEntity> ally) {
        Vec3 a = shooter.getEyePosition();
        Vec3 b = target.position().add(0, target.getBbHeight() * 0.5, 0);
        Vec3 ab = b.subtract(a);
        double len2 = ab.lengthSqr();
        if (len2 < 1) return false;
        var box = shooter.getBoundingBox().minmax(target.getBoundingBox()).inflate(1);
        for (LivingEntity e : shooter.level().getEntitiesOfClass(LivingEntity.class, box,
                e -> e != shooter && e != target && e.isAlive() && ally.test(e))) {
            Vec3 c = e.position().add(0, e.getBbHeight() * 0.5, 0);
            double t = Mth.clamp(c.subtract(a).dot(ab) / len2, 0, 1);
            if (t < 0.05 || t > 0.95) continue;
            if (a.add(ab.scale(t)).distanceToSqr(c) < 0.9 * 0.9) return true;
        }
        return false;
    }
}
