package org.altarsmp.pbx.ai;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.bot.Difficulty;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Human-ish aim: a slewing crosshair with a slowly drifting error, optional
 * target leading, and aiming at the closest point of the hitbox (which is what
 * reach is measured to) rather than the centre.
 */
public final class Aim {

    private float errYaw, errPitch;
    private int reroll;

    public void reset() {
        reroll = 0;
    }

    /** Where to point at a moving entity, optionally led by its velocity. */
    public static Vec3 aimPoint(Body body, Entity target, boolean predict, double leadTicks) {
        Vec3 eye = body.p().getEyePosition();
        Vec3 vel = target.getKnownMovement();
        AABB box = target.getBoundingBox();
        if (predict) box = box.move(vel.x * leadTicks, Math.max(-0.5, vel.y) * leadTicks * 0.5, vel.z * leadTicks);
        double x = Mth.clamp(eye.x, box.minX, box.maxX);
        double y = Mth.clamp(eye.y, box.minY + 0.2, box.maxY - 0.15);
        double z = Mth.clamp(eye.z, box.minZ, box.maxZ);
        return new Vec3(x, y, z);
    }

    public void at(Body body, Entity target, Difficulty d) {
        at(body, aimPoint(body, target, d.predicts, 2.0), d);
    }

    public void at(Body body, Vec3 point, Difficulty d) {
        if (--reroll <= 0) {
            reroll = 10 + ThreadLocalRandom.current().nextInt(8);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            errYaw = (r.nextFloat() * 2f - 1f) * d.aimNoise;
            errPitch = (r.nextFloat() * 2f - 1f) * d.aimNoise * 0.5f;
        }
        float[] want = body.rotationTo(point);
        float slew = Math.max(0.05f, Math.min(1f, d.aimSlew));
        ThreadLocalRandom r = ThreadLocalRandom.current();
        float dYaw = Mth.wrapDegrees(want[0] + errYaw - body.yaw());
        float s = slew;
        float overshoot = 0f;
        if (Math.abs(dYaw) > 25f) {
            // Big turns are flicks: faster, and they overshoot a little before settling.
            s = Math.min(1f, slew * 1.3f);
            overshoot = Math.signum(dYaw) * Math.min(4f, Math.abs(dYaw) * 0.06f) * Math.min(1f, d.aimNoise / 3f);
        }
        float tremor = (r.nextFloat() - 0.5f) * d.aimNoise * 0.12f;
        float yaw = body.yaw() + dYaw * s + overshoot + tremor;
        float pitch = body.pitch() + (want[1] + errPitch - body.pitch()) * slew + (r.nextFloat() - 0.5f) * d.aimNoise * 0.06f;
        body.look(yaw, pitch);
    }

    /** Snaps exactly (no error) - for item use that must be precise, like placing. */
    public void snap(Body body, Vec3 point) {
        float[] want = body.rotationTo(point);
        body.look(want[0], want[1]);
    }

    public boolean onTarget(Body body, Entity target, double tolerance) {
        float[] want = body.rotationTo(target.getBoundingBox().getCenter());
        return Math.abs(Mth.wrapDegrees(want[0] - body.yaw())) <= tolerance;
    }

    /**
     * Pitch needed to land a projectile at a horizontal distance and height
     * difference, given launch speed and per-tick gravity. Uses the low arc.
     * Returns NaN when out of range.
     */
    public static float ballisticPitch(double horizontal, double dy, double speed, double gravity) {
        // Drag-free approximation, compensated a little for air drag at range.
        double v = speed * 0.99;
        double g = gravity;
        double v2 = v * v;
        double root = v2 * v2 - g * (g * horizontal * horizontal + 2 * dy * v2);
        if (root < 0) return Float.NaN;
        double angle = Math.atan((v2 - Math.sqrt(root)) / (g * horizontal));
        double dragFix = 1.0 + horizontal / 220.0;
        return (float) -Math.toDegrees(angle * dragFix);
    }
}
