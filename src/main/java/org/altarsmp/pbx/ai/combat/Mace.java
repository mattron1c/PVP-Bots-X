package org.altarsmp.pbx.ai.combat;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

import java.util.function.Predicate;

/**
 * Ground-launched mace play - the heart of mace PvP.
 *
 * <ul>
 *   <li><b>Wind slam</b>: jump, pop a wind charge under our own feet on the way
 *       up (the burst adds to the jump, roughly doubling height), then hold the
 *       mace and smash on the way down. Height is damage.</li>
 *   <li><b>Double launch</b> (Hard+): a second charge at the apex for a much
 *       taller fall when two charges and the cooldown allow it.</li>
 *   <li><b>Stun slam</b>: if the target is blocking when we come down, the axe
 *       goes in first to disable the shield; a fully blocked hit gives no
 *       invulnerability frames, so the mace one tick later lands in full.</li>
 *   <li><b>Breach swap</b>: carries several maces? Breach against heavy armour,
 *       density otherwise, wind burst when we want to keep the combo going.</li>
 *   <li><b>Rebound</b>: a Wind Burst smash throws us back up - ride it and
 *       smash again on the way down.</li>
 * </ul>
 * The smash is deliberately not gated on full charge: vanilla adds the smash
 * bonus after the charge multiplier, and swapping from the wind charge wipes the
 * cooldown, which no fall is long enough to refill.
 */
public final class Mace {

    private static final double SMASH_FALL = 1.5;
    private static final float SLAM_MIN_CHARGE = 0.35f;

    private enum Phase { NONE, LAUNCH, RISE, FALL, REBOUND, PEARL_THROWN, PEARL_WAIT }

    private int pearlCooldown;
    private int pearlGap;
    private float pearlYaw, pearlPitch;

    /**
     * Wind pearl: pearl straight up, then a wind charge up the same line. Wind
     * charges are redirectable projectiles - pickable - so the pearl collides
     * with the charge mid-air, lands right there, and teleports us 10-15 blocks
     * up (pearl teleports reset fall distance, so the drop from there is all
     * smash damage). Works from further out than a wind slam since we drift in
     * on the way down, and needs no jump.
     */
    private boolean windPearlReady(Ctx c) {
        if (!c.has(Style.WIND_PEARL) || pearlCooldown > 0 || cooldown > 0 || c.d.combo < 0.55f) return false;
        var self = c.self();
        // Also the answer to someone towering up on a pillar: we arrive above them.
        if (!self.onGround() || self.isInWater() || c.flat > 7 || c.flat < 1.2 || c.dy < -3 || c.dy > (c.flat <= 4 ? 9 : 3)) return false;
        if (!c.body.has(Gear.PEARL) || !c.body.has(Gear.WIND_CHARGE)) return false;
        var cd = self.getCooldowns();
        if (cd.isOnCooldown(new ItemStack(Items.ENDER_PEARL)) || cd.isOnCooldown(new ItemStack(Items.WIND_CHARGE))) return false;
        if (!openAbove(c, 17) || !Gear.launchesWell(self)) return false;
        // Out of wind-slam range it's the only way up; in range, mix the two like a player would.
        return c.flat > 3.2 || c.chance(0.04f + c.d.combo * 0.05f);
    }

    private void startWindPearl(Ctx c) {
        var self = c.self();
        // Nearly vertical: tilt only a few degrees toward them, or gravity bends the pearl off the
        // charge's straight line and they miss. The fall's air control covers the rest.
        float yaw = c.body.rotationTo(c.target.position())[0];
        float tilt = (float) Math.min(5.0, Math.toDegrees(Math.atan2(c.flat, 14.0)));
        pearlYaw = yaw;
        pearlPitch = -90f + tilt;
        c.body.stop();
        c.body.look(pearlYaw, pearlPitch);
        if (!c.body.equip(Gear.PEARL) || !c.body.use(InteractionHand.MAIN_HAND)) {
            pearlCooldown = 20;
            return;
        }
        launchY = self.getY();
        pearlGap = c.d.combo >= 0.85f ? 1 : 2;
        phase = Phase.PEARL_THROWN;
        pearlCooldown = c.ticksScaled(200);
        cooldown = Math.max(cooldown, 30);
        c.brain.note("wind pearl: pearl up");
    }

    private Phase phase = Phase.NONE;
    private int timer;
    private int cooldown;
    private boolean secondLaunchDone;
    private int chain;
    private double launchY;

    public void reset() {
        phase = Phase.NONE;
        timer = 0;
        chain = 0;
    }

    public boolean busy() {
        return phase != Phase.NONE;
    }

    /** True while falling far enough that a mace hit would smash. */
    public boolean smashReady(Ctx c) {
        return c.self().fallDistance > SMASH_FALL && !c.self().onGround() && c.self().getDeltaMovement().y < 0
                && !c.self().isFallFlying();
    }

    /** The right mace for this target when the bot carries more than one. */
    public Predicate<ItemStack> pickMace(Ctx c) {
        if (!c.has(Style.BREACH_SWAP)) return Gear.MACE;
        var lvl = c.level();
        float armour = c.target == null ? 0 : c.target.getArmorValue();
        int bestSlot = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < 36; i++) {
            ItemStack s = c.body.inv().getItem(i);
            if (!s.is(Items.MACE)) continue;
            int score = armour >= 14 ? Gear.breach(lvl, s) * 3 : Gear.density(lvl, s) * 2;
            int wb = Gear.windBurst(lvl, s);
            if (c.has(Style.WIND_CHAIN) && c.target != null) {
                // Chain with Wind Burst to stay airborne; finish with Density/Breach once a hit could kill.
                boolean finisher = c.target.getHealth() + c.target.getAbsorptionAmount() <= 10;
                score += finisher ? -wb * 2 : wb * 6;
            } else if (phase == Phase.REBOUND || c.self().fallDistance < 6) {
                score += wb;
            }
            if (i < 9) score += 1;
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        if (bestSlot < 0) return Gear.MACE;
        final ItemStack chosen = c.body.inv().getItem(bestSlot);
        return s -> s == chosen;
    }

    public void tickCooldown() {
        if (cooldown > 0) cooldown--;
        if (timer > 0) timer--;
    }

    /**
     * @return true if the slam owns aim and attacks this tick
     */
    public boolean tick(Ctx c) {
        // Thrown up while holding a mace - our own Wind Burst off a melee smash, or their wind
        // charge - is a free rebound: ride it and smash on the way down.
        if (phase == Phase.NONE && c.has(Style.WIND_CHAIN) && !c.self().onGround() && c.self().getDeltaMovement().y > 0.45
                && c.body.has(Gear.MACE) && c.flat < 7 && !c.self().isFallFlying()) {
            phase = Phase.REBOUND;
            timer = 50;
            c.brain.note("riding a launch into a smash");
        }
        boolean wants = phase != Phase.NONE || ((c.has(Style.WIND_SLAM) || c.has(Style.WIND_PEARL))
                && (c.has(Style.FAVOR_MACE) || Gear.MACE.test(c.body.main())));
        if (!wants || !c.body.has(Gear.MACE)) {
            phase = Phase.NONE;
            return false;
        }
        var self = c.self();
        if (pearlCooldown > 0) pearlCooldown--;
        switch (phase) {
            case NONE -> {
                if (windPearlReady(c)) {
                    startWindPearl(c);
                    return true;
                }
                if (!c.has(Style.WIND_SLAM)) return false;
                boolean ready = cooldown == 0 && self.onGround() && c.flat <= 3.2 && c.dy > -2 && c.dy < 3
                        && c.body.has(Gear.WIND_CHARGE) && !self.getCooldowns().isOnCooldown(new ItemStack(Items.WIND_CHARGE))
                        && openAbove(c, 6) && Gear.launchesWell(self);
                if (!ready || !c.body.equip(Gear.WIND_CHARGE)) return false;
                c.body.jump();
                launchY = self.getY();
                secondLaunchDone = false;
                phase = Phase.LAUNCH;
                timer = 6;
                return true;
            }
            case PEARL_THROWN -> {
                // A tick (two for slower hands) after the pearl, the wind charge goes up the same line.
                // It flies straight at 1.5 b/t while the pearl slows under gravity, so it catches up.
                c.body.look(pearlYaw, pearlPitch);
                if (--pearlGap > 0) return true;
                if (!c.body.equip(Gear.WIND_CHARGE) || !c.body.use(InteractionHand.MAIN_HAND)) {
                    phase = Phase.NONE;
                    return false;
                }
                holdForSmash(c);
                phase = Phase.PEARL_WAIT;
                timer = 40;
                return true;
            }
            case PEARL_WAIT -> {
                // Waiting for the pearl to hit the charge; get the carrier/mace ready meanwhile.
                holdForSmash(c);
                c.body.stop();
                if (self.getY() > launchY + 4) {
                    phase = Phase.FALL;
                    timer = 80;
                    c.bot.stats.windPearls++;
                    c.brain.note("wind pearl +" + Math.round(self.getY() - launchY) + " blocks");
                    return true;
                }
                if (timer <= 0) {
                    phase = Phase.NONE;   // they missed each other: the pearl comes back down near us
                    return false;
                }
                c.aim.at(c.body, c.target, c.d);
                return true;
            }
            case LAUNCH -> {
                if (self.onGround()) {
                    if (timer <= 0) {
                        phase = Phase.NONE;
                        return false;
                    }
                    c.body.jump();
                    return true;
                }
                c.body.equip(Gear.WIND_CHARGE);
                c.body.look(c.body.yaw(), 90f);   // straight down: burst under our feet
                if (c.body.use(InteractionHand.MAIN_HAND)) {
                    phase = Phase.RISE;
                    timer = 60;
                    cooldown = c.ticksScaled(120);
                } else {
                    phase = Phase.NONE;
                }
                return true;
            }
            case RISE -> {
                holdForSmash(c);
                c.aim.at(c.body, c.target, c.d);
                drift(c);
                // Second launch at the apex: needs a charge, the item cooldown over and skill.
                if (!secondLaunchDone && self.getDeltaMovement().y < 0.15 && c.d.combo >= 0.85f
                        && c.body.count(Items.WIND_CHARGE) >= 1 && self.getY() - launchY < 9
                        && !self.getCooldowns().isOnCooldown(new ItemStack(Items.WIND_CHARGE)) && openAbove(c, 8)) {
                    secondLaunchDone = true;
                    if (c.body.equip(Gear.WIND_CHARGE)) {
                        c.body.look(c.body.yaw(), 90f);
                        c.body.use(InteractionHand.MAIN_HAND);
                    }
                    return true;
                }
                if (self.getDeltaMovement().y <= 0 && !self.onGround()) phase = Phase.FALL;
                if (timer <= 0 || self.onGround()) phase = Phase.NONE;
                return true;
            }
            case FALL, REBOUND -> {
                c.aim.at(c.body, c.target, c.d);
                drift(c);
                if (phase == Phase.REBOUND && self.getDeltaMovement().y > 0) return true;
                int maceSlot = holdForSmash(c);
                if (self.onGround() || timer <= 0) {
                    phase = Phase.NONE;
                    return false;
                }
                if (c.target.isBlocking() && c.inReach() && smashReady(c) && c.has(Style.MACE_STUN_SLAM)) {
                    int axe = c.body.hotbar(Gear.AXE);
                    if (axe >= 0 && maceSlot >= 0) {
                        // Stun slam: two clicks in one tick. The axe disables the shield (a fully
                        // blocked hit gives no invulnerability), then the mace lands the smash.
                        c.body.swapHit(c.target, axe);
                        smash(c, maceSlot);
                        c.brain.note("stun slam");
                        return true;
                    }
                }
                if (smashReady(c) && c.inReach() && c.body.charge() >= SLAM_MIN_CHARGE) {
                    smash(c, maceSlot);
                }
                return true;
            }
        }
        return false;
    }

    /**
     * What to hold on the way up and down. With Attribute Swap the bot holds the
     * hardest-hitting carrier (a netherite axe is 10 attack damage to the mace's 6,
     * and charges faster) and only flicks to the mace on the impact tick: the
     * smash keeps the carrier's damage attribute and charge plus the mace's fall bonus.
     * @return the hotbar slot of the mace to smash with, or -1
     */
    private int holdForSmash(Ctx c) {
        Predicate<ItemStack> want = pickMace(c);
        int maceSlot = c.body.hotbar(want);
        if (maceSlot < 0) {
            c.body.equip(want);
            return c.body.hotbar(want);
        }
        int carrier = -1;
        // Spear reach: coming down short of them, hold the spear so its longer reach decides
        // whether the swing connects, then flick to the mace for the smash.
        if (c.has(Style.SPEAR_REACH) && c.d.combo >= 0.55f && c.boxDistance() > 2.9) {
            for (int i = 0; i < 9; i++) {
                if (Gear.SPEAR.test(c.body.inv().getItem(i))) {
                    c.body.select(i);
                    return maceSlot;
                }
            }
        }
        if (c.has(Style.ATTRIBUTE_SWAP) && c.d.combo >= 0.55f) {
            double best = Gear.attackDamage(c.body.inv().getItem(maceSlot)) + 0.5;
            for (int i = 0; i < 9; i++) {
                ItemStack s = c.body.inv().getItem(i);
                if (!(Gear.AXE.test(s) || Gear.SWORD.test(s))) continue;
                double dmg = Gear.attackDamage(s);
                if (dmg > best) {
                    best = dmg;
                    carrier = i;
                }
            }
        }
        c.body.select(carrier >= 0 ? carrier : maceSlot);
        return maceSlot;
    }

    private void smash(Ctx c, int maceSlot) {
        float before = c.target.getHealth();
        double fall = c.self().fallDistance;
        if (maceSlot >= 0 && c.body.selected() != maceSlot) c.body.swapHit(c.target, maceSlot);
        else c.body.attack(c.target);
        c.bot.stats.smashes++;
        c.bot.stats.hits++;
        float dealt = before - c.target.getHealth();
        if (dealt > c.bot.stats.bestSmash) c.bot.stats.bestSmash = dealt;
        boolean burst = maceSlot >= 0 && Gear.windBurst(c.level(), c.body.inv().getItem(maceSlot)) > 0;
        if (c.has(Style.WIND_CHAIN) && (burst || c.self().getDeltaMovement().y > 0.3) && c.target.isAlive()) {
            // Wind Burst throws us back up: go again. Set even before the launch shows in our
            // velocity - REBOUND simply waits for the rise, and ends on landing if none comes.
            phase = Phase.REBOUND;
            timer = 50;
            chain++;
            if (chain >= 2) c.brain.note("wind chain x" + chain);
        } else {
            phase = Phase.NONE;
            chain = 0;
        }
        c.brain.note("smash fall=" + String.format("%.1f", fall) + " dmg=" + String.format("%.1f", dealt));
    }

    /** Air control toward the target while falling, so the smash lands on them. */
    private static void drift(Ctx c) {
        var t = c.target.position().add(c.target.getKnownMovement().scale(4));
        c.body.moveToward(t.x - c.self().getX(), t.z - c.self().getZ(), 1f);
        c.body.sprint(false);
    }

    private static boolean openAbove(Ctx c, int blocks) {
        var level = c.level();
        var pos = c.self().blockPosition();
        for (int i = 2; i <= blocks; i++) {
            if (!level.getBlockState(pos.above(i)).getCollisionShape(level, pos.above(i)).isEmpty()) return false;
        }
        return true;
    }
}
