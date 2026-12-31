package org.altarsmp.pbx.ai.combat;

import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Aim;
import org.altarsmp.pbx.ai.Ballistics;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.team.Squads;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

import java.util.function.Predicate;

/**
 * Bows, crossbows, tridents, wind charges and throwables.
 *
 * Aim comes from {@link Ballistics}: the game's real flight model (drag,
 * gravity, our own motion added at launch) and a lead solved from the flight
 * time. Bows draw as long as the range needs - a quick 12-tick shot up close,
 * a full draw far away - and a full draw is held, not wasted, while the
 * target hides behind a shield or a teammate is in the line of fire.
 * Crossbows are pre-loaded between fights, fired as an opener when someone
 * walks in, and several loaded crossbows are fired one after another.
 */
public final class Ranged {

    private enum Weapon { NONE, BOW, CROSSBOW, TRIDENT, RIPTIDE, PRELOAD }

    private static final Predicate<ItemStack> LOADED = s -> s.is(Items.CROSSBOW) && CrossbowItem.isCharged(s);
    private static final Predicate<ItemStack> UNLOADED = s -> s.is(Items.CROSSBOW) && !CrossbowItem.isCharged(s);

    private Weapon drawing = Weapon.NONE;
    private int drawTicks;
    private int wantDraw;
    private int heldFull;
    private int noSight;
    private int windCooldown;
    private int throwCooldown;
    private int shotCooldown;
    private int openerCooldown;
    private int shotsFired;

    public void reset(Ctx c) {
        if (drawing != Weapon.NONE && c != null) c.body.stopUsing();
        drawing = Weapon.NONE;
        drawTicks = 0;
    }

    /** A fight started while loading a crossbow between fights: hands free for the fight. */
    public void cancelPreload(Ctx c) {
        if (drawing == Weapon.PRELOAD) {
            c.body.stopUsing();
            drawing = Weapon.NONE;
        }
    }

    public boolean busy() {
        return drawing != Weapon.NONE && drawing != Weapon.PRELOAD;
    }

    public void timers() {
        if (windCooldown > 0) windCooldown--;
        if (throwCooldown > 0) throwCooldown--;
        if (shotCooldown > 0) shotCooldown--;
        if (openerCooldown > 0) openerCooldown--;
    }

    /** Shots fired this life (for /pbx info and the HUD). */
    public int shotsFired() {
        return shotsFired;
    }

    /** A ranged weapon with ammunition is on us. */
    public static boolean armed(Ctx c) {
        if (!c.has(Style.RANGED)) return false;
        return (c.body.has(Gear.BOW) || c.body.has(Gear.CROSSBOW)) && c.body.has(Gear.ARROW) || c.body.has(LOADED);
    }

    /**
     * Ranged engagement. {@code ranger} = this bot's squad role is to shoot from
     * the back, so it shoots from closer than a lone bot would.
     * @return true if it owns aim/hands this tick
     */
    public boolean tick(Ctx c, boolean ranger, boolean unreachable) {
        if (drawing == Weapon.PRELOAD) {
            c.body.stopUsing();
            drawing = Weapon.NONE;
        }
        if (drawing != Weapon.NONE) return continueDraw(c);
        if (shotCooldown > 0) return false;
        double minRange = ranger ? 5.5 : unreachable ? 3.5 : 9;
        boolean far = c.dist > minRange || (c.dy > 3.5 && c.flat < 10);
        if (!far || !c.self().hasLineOfSight(c.target)) return false;
        if (allyInLine(c)) return false;

        if (c.has(Style.TRIDENT) && c.body.has(Gear.TRIDENT)) {
            ItemStack trident = c.body.inv().getItem(Math.max(0, c.body.anywhere(Gear.TRIDENT)));
            boolean riptide = Gear.level(c.level(), trident, Enchantments.RIPTIDE) > 0;
            boolean wet = c.self().isInWaterOrRain();
            if (riptide && wet && c.dist > 8) return start(c, Gear.TRIDENT, Weapon.RIPTIDE);
            // Keep the trident if it is our only melee weapon and they are close.
            boolean onlyWeapon = !c.body.has(s -> Gear.MELEE.test(s) && !Gear.TRIDENT.test(s));
            if (!riptide && c.dist < 40 && !(onlyWeapon && c.dist < 12)) return start(c, Gear.TRIDENT, Weapon.TRIDENT);
        }
        if (!c.has(Style.RANGED)) return false;
        if (c.body.has(LOADED) && c.dist < 45) return fireLoaded(c);
        if (c.body.has(Gear.CROSSBOW) && c.body.has(Gear.ARROW) && c.dist > 7) return start(c, UNLOADED, Weapon.CROSSBOW);
        if (c.body.has(Gear.BOW) && c.body.has(Gear.ARROW) && c.dist < 70) return start(c, Gear.BOW, Weapon.BOW);
        return false;
    }

    /**
     * The crossbow opener: a loaded crossbow fires the moment someone walks into
     * range, before the sword comes out - then any other loaded one in the hotbar.
     */
    public boolean opener(Ctx c) {
        if (!c.has(Style.RANGED) || drawing != Weapon.NONE || openerCooldown > 0) return false;
        if (c.dist < 3.2 || c.dist > 24 || !c.body.has(LOADED)) return false;
        if (!c.self().hasLineOfSight(c.target) || allyInLine(c) || Gear.isBlocking(c.target) && facingUs(c)) return false;
        boolean fired = fireLoaded(c);
        if (fired) openerCooldown = c.ticksScaled(6);
        return fired;
    }

    private boolean fireLoaded(Ctx c) {
        if (!c.body.equip(LOADED)) return false;
        // The swap needs a tick before the shot, as on a client.
        if (!c.body.heldSinceLastTick()) {
            aim(c, 3.15);
            return true;
        }
        aim(c, 3.15);
        c.body.use(InteractionHand.MAIN_HAND);
        shotsFired++;
        shotCooldown = c.body.has(LOADED) ? 2 : c.ticksScaled(8);
        c.brain.note("crossbow shot");
        return true;
    }

    /**
     * Between fights: load any empty crossbow so the next fight starts with a
     * shot ready, as players do. @return true while loading
     */
    public boolean preload(Ctx c) {
        if (!c.has(Style.RANGED) || !c.body.has(Gear.ARROW)) {
            if (drawing == Weapon.PRELOAD) reset(c);
            return false;
        }
        if (drawing == Weapon.PRELOAD) {
            drawTicks++;
            if (!c.body.using() || drawTicks > 60) {
                drawing = Weapon.NONE;
                return false;
            }
            if (CrossbowItem.isCharged(c.body.main()) || drawTicks > CrossbowItem.getChargeDuration(c.body.main(), c.self()) + 1) {
                c.body.release();
                drawing = Weapon.NONE;
            }
            return true;
        }
        if (c.body.hotbar(UNLOADED) < 0 || c.body.using()) return false;
        if (!c.body.equip(UNLOADED)) return false;
        c.body.use(InteractionHand.MAIN_HAND);
        if (!c.body.using()) return false;
        drawing = Weapon.PRELOAD;
        drawTicks = 0;
        return true;
    }

    private boolean start(Ctx c, Predicate<ItemStack> item, Weapon w) {
        if (!c.body.equip(item)) return false;
        c.body.use(InteractionHand.MAIN_HAND);
        if (!c.body.using()) return false;
        drawing = w;
        drawTicks = 0;
        heldFull = 0;
        noSight = 0;
        // A quick shot up close, a full draw at range; better players time it tighter.
        if (w == Weapon.BOW) {
            wantDraw = c.dist < 12 ? 11 + c.self().getRandom().nextInt(4) : c.dist < 22 ? 16 + c.self().getRandom().nextInt(4) : 20;
            if (c.d.combo < 0.5f) wantDraw = Math.max(wantDraw, 18);
        }
        return true;
    }

    private boolean continueDraw(Ctx c) {
        drawTicks++;
        if (!c.body.using()) {
            drawing = Weapon.NONE;
            return false;
        }
        boolean sight = c.self().hasLineOfSight(c.target);
        noSight = sight ? 0 : noSight + 1;
        switch (drawing) {
            case BOW -> {
                float power = BowItem.getPowerForTime(drawTicks + 1);
                aim(c, power * 3.0);
                // They closed in: shoot what we have, or drop it for the sword.
                if (c.dist < 3.5) {
                    if (drawTicks >= 8) fire(c, 6);
                    else cancel(c);
                    return drawing != Weapon.NONE;
                }
                if (noSight > 30) {
                    cancel(c);
                    return false;
                }
                if (drawTicks < wantDraw) return true;
                if (drawTicks >= 20) heldFull++;
                // Hold a full draw instead of wasting it: shield facing us, a friend in the way,
                // no sight, or the aim still swinging on - up to two seconds, then shoot anyway.
                boolean hold = heldFull < 40 && (!sight || allyInLine(c) || Gear.isBlocking(c.target) && facingUs(c)
                        || !c.aim.onTarget(c.body, c.target, 4 + c.dist * 0.1));
                if (!hold) fire(c, c.dist < 12 ? 8 : 14);
            }
            case CROSSBOW -> {
                aim(c, 3.15);
                if (CrossbowItem.isCharged(c.body.main())) {
                    c.body.release();
                    drawing = Weapon.NONE;
                } else if (drawTicks > CrossbowItem.getChargeDuration(c.body.main(), c.self()) + 2) {
                    c.body.release();
                    drawing = Weapon.NONE;
                }
            }
            case TRIDENT -> {
                aimRaw(c, 2.5, 0.05);
                if (drawTicks >= 11 && sight && !allyInLine(c)) fire(c, 30);
                else if (noSight > 30 || c.dist < 3) cancel(c);
            }
            case RIPTIDE -> {
                Vec3 at = c.target.getEyePosition().add(0, 1.5, 0);
                c.aim.snap(c.body, at);
                if (drawTicks >= 11) fire(c, 25);
            }
            default -> {
            }
        }
        return true;
    }

    private void fire(Ctx c, int cooldown) {
        c.body.release();
        drawing = Weapon.NONE;
        shotsFired++;
        shotCooldown = c.ticksScaled(cooldown);
    }

    private void cancel(Ctx c) {
        c.body.stopUsing();
        drawing = Weapon.NONE;
        shotCooldown = 4;
    }

    private static boolean facingUs(Ctx c) {
        Vec3 look = c.target.getLookAngle();
        Vec3 to = c.self().position().subtract(c.target.position()).normalize();
        return look.x * to.x + look.z * to.z > 0.3;
    }

    private static boolean allyInLine(Ctx c) {
        // No squad, no friends to worry about - and no entity query.
        if (Squads.of(c.bot) == null && c.bot.owner == null) return false;
        return Ballistics.allyInLine(c.self(), c.target, e -> Squads.allied(c.bot, e));
    }

    /** Arrow aim through the real flight model. */
    private void aim(Ctx c, double speed) {
        aimRaw(c, speed, 0.05);
    }

    private void aimRaw(Ctx c, double speed, double gravity) {
        Ballistics.Shot s = Ballistics.solve(c.self(), c.target, Math.max(0.3, speed), gravity, 0.99, c.d.predicts);
        float noise = c.d.aimNoise * 0.25f;
        float curYaw = c.body.yaw();
        float slew = Math.max(0.3f, c.d.aimSlew);
        var r = c.self().getRandom();
        c.body.look(curYaw + Mth.wrapDegrees(s.yaw() + (r.nextFloat() - 0.5f) * noise - curYaw) * slew,
                c.body.pitch() + (s.pitch() + (r.nextFloat() - 0.5f) * noise * 0.5f - c.body.pitch()) * slew);
    }

    /** Old drag-free aim, kept for slow throwables where the difference doesn't matter. */
    private void aimLob(Ctx c, double speed, double gravity) {
        Vec3 eye = c.self().getEyePosition();
        Vec3 vel = c.target.getKnownMovement();
        double t = c.dist / (speed * 0.95);
        Vec3 point = c.target.position().add(0, c.target.getBbHeight() * 0.6, 0);
        if (c.d.predicts) point = point.add(vel.x * t, 0, vel.z * t);
        double dx = point.x - eye.x, dz = point.z - eye.z;
        float pitch = Aim.ballisticPitch(Math.sqrt(dx * dx + dz * dz), point.y - eye.y, speed, gravity);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        if (Float.isNaN(pitch)) pitch = -45f;
        c.body.look(yaw, pitch);
    }

    /**
     * Wind charge knockback: fired at the target's feet from mid range it pops
     * them into the air (fall damage, a free crit window, or off a ledge), and it
     * interrupts eating. @return true if a charge was thrown
     */
    public boolean windKnockback(Ctx c) {
        if (!c.has(Style.WIND_KNOCKBACK) || windCooldown > 0 || c.dist < 3.5 || c.dist > 14) return false;
        if (c.body.count(Items.WIND_CHARGE) < 3) return false;      // keep charges for slams
        if (c.self().getCooldowns().isOnCooldown(new ItemStack(Items.WIND_CHARGE))) return false;
        boolean eating = c.target.isUsingItem() && !c.target.isBlocking();
        boolean ledge = !c.target.onGround() || c.chance(0.1f);
        if (!eating && !ledge && !c.chance(0.04f)) return false;
        if (!c.body.equip(Gear.WIND_CHARGE)) return false;
        Vec3 feet = c.target.position().add(c.target.getKnownMovement().scale(c.dist / 1.5));
        c.aim.snap(c.body, feet);
        c.body.use(InteractionHand.MAIN_HAND);
        windCooldown = c.ticksScaled(60);
        return true;
    }

    /** Snowballs/eggs to break an enemy's sprint or interrupt them. */
    public boolean throwable(Ctx c) {
        if (throwCooldown > 0 || c.dist < 4 || c.dist > 20) return false;
        Predicate<ItemStack> t = s -> s.is(Items.SNOWBALL) || s.is(Items.EGG);
        if (!c.body.has(t) || !c.chance(0.15f)) return false;
        if (!c.body.equip(t)) return false;
        aimLob(c, 1.5, 0.03);
        c.body.use(InteractionHand.MAIN_HAND);
        throwCooldown = c.ticksScaled(12);
        return true;
    }
}
