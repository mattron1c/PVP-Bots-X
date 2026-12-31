package org.altarsmp.pbx.ai.combat;

import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.team.Squads;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

/**
 * Reading ranged attacks the way players do. An arrow or trident in flight
 * toward us gets a shield (if it lands in time) or a side-step; someone
 * drawing a bow at us gets a zig-zag approach instead of a straight line
 * they can lead. Skill decides how often each is noticed.
 */
public final class Dodge {

    private int scanTimer;
    private int sidestep;
    private int sideDir = 1;
    private int zigTimer;
    private int zigDir = 1;
    private boolean noticed;
    private int lastProjectile = -1;

    public void reset() {
        sidestep = 0;
        zigTimer = 0;
        lastProjectile = -1;
    }

    /** Ticks of side-step left (Brain moves sideways while this runs). */
    public int sidestepTicks() {
        return sidestep;
    }

    public int sideDir() {
        return sideDir;
    }

    private double sx, sz;

    /** World-space side-step direction while {@link #sidestepTicks()} runs. */
    public double sx() {
        return sx;
    }

    public double sz() {
        return sz;
    }

    /**
     * Looks for incoming projectiles every other tick.
     * @return true if the shield went up for one
     */
    public boolean tick(Ctx c, Melee melee) {
        if (sidestep > 0) sidestep--;
        if (!c.has(Style.DODGE_ARROWS)) return false;
        if (--scanTimer > 0) return false;
        scanTimer = 2;
        var self = c.self();
        Vec3 me = self.position().add(0, 1, 0);
        Projectile threat = null;
        int eta = 99;
        for (Projectile pr : c.level().getEntitiesOfClass(Projectile.class, self.getBoundingBox().inflate(14, 6, 14),
                e -> e instanceof AbstractArrow && e.isAlive())) {
            Vec3 v = pr.getDeltaMovement();
            double sp2 = v.lengthSqr();
            if (sp2 < 0.25) continue;                        // stuck in the ground or spent
            var owner = pr.getOwner();
            if (owner == self || owner instanceof net.minecraft.world.entity.LivingEntity le && Squads.allied(c.bot, le)) continue;
            Vec3 rel = me.subtract(pr.position());
            double along = rel.dot(v) / sp2;                 // ticks to closest approach
            if (along <= 0 || along > 14) continue;
            Vec3 closest = pr.position().add(v.scale(along));
            if (closest.distanceToSqr(me) > 1.6 * 1.6) continue;
            if ((int) along < eta) {
                eta = (int) along;
                threat = pr;
            }
        }
        if (threat == null) return false;
        if (threat.getId() != lastProjectile) {
            lastProjectile = threat.getId();
            noticed = c.chance(0.25f + c.d.shieldSkill * 0.6f);
        }
        if (!noticed) return false;
        // Shield: blocks after 5 ticks up, so only when there is time; it must face the arrow.
        boolean shield = c.has(Style.USE_SHIELD) && (c.body.has(Gear.SHIELD))
                && !self.getCooldowns().isOnCooldown(new ItemStack(net.minecraft.world.item.Items.SHIELD))
                && !(c.has(Style.TOTEM) && c.hp() < 12 && Gear.TOTEM.test(c.body.off()));
        if (shield && eta >= 4 && !c.body.using()) {
            c.aim.snap(c.body, threat.position());
            if (melee.raiseShield(c)) {
                c.brain.note("blocking an arrow");
                return true;
            }
        }
        // Otherwise step out of its line: the side that is already moving away from it.
        Vec3 v = threat.getDeltaMovement();
        double px = -v.z, pz = v.x;
        Vec3 mv = self.getDeltaMovement();
        sideDir = px * mv.x + pz * mv.z >= 0 ? 1 : -1;
        double l = Math.max(1.0E-4, Math.hypot(px, pz));
        sx = px / l * sideDir;
        sz = pz / l * sideDir;
        sidestep = 5;
        return false;
    }

    /** The target is drawing a bow or loading a crossbow at us: weave in, don't run straight. */
    public static boolean beingAimedAt(Ctx c) {
        var t = c.target;
        if (t == null || !t.isUsingItem() || c.dist < 5) return false;
        var use = t.getUseItem();
        if (!(Gear.BOW.test(use) || Gear.CROSSBOW.test(use) || Gear.TRIDENT.test(use))) return false;
        Vec3 look = t.getLookAngle();
        Vec3 to = c.self().getEyePosition().subtract(t.getEyePosition()).normalize();
        return look.dot(to) > 0.93;
    }

    /** Zig-zag strafe value for an approach under fire (-1..1). */
    public float zig(Ctx c) {
        if (--zigTimer <= 0) {
            zigTimer = 6 + c.self().getRandom().nextInt(8);
            zigDir = c.chance(0.75f) ? -zigDir : zigDir;
        }
        return zigDir * (0.6f + c.d.strafeSkill * 0.4f);
    }
}
