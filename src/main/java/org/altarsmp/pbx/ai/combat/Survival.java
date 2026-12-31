package org.altarsmp.pbx.ai.combat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

import java.util.function.Predicate;

/**
 * Staying alive: auto-totem, golden apples, healing and buff potions, food,
 * water-bucket clutches and putting out fire. Runs before every other module;
 * while it is consuming something it owns the hands.
 */
public final class Survival {

    private int totemTimer = -1;
    private boolean consuming;
    private int consumeTimeout;
    private int potCooldown;
    private int gappleCooldown;
    private int buffCooldown;
    private int clutchStep;
    private BlockPos waterPlaced;
    private int pickupTimer;

    public void reset(Ctx c) {
        if (consuming && c != null) c.body.stopUsing();
        consuming = false;
        totemTimer = -1;
        clutchStep = 0;
        waterPlaced = null;
    }

    public boolean consuming() {
        return consuming;
    }

    /**
     * @param fighting true while there is an enemy
     * @return true if survival owns the hands this tick
     */
    public boolean tick(Ctx c, boolean fighting) {
        if (potCooldown > 0) potCooldown--;
        if (gappleCooldown > 0) gappleCooldown--;
        if (buffCooldown > 0) buffCooldown--;
        totem(c);
        if (clutch(c)) return true;
        if (consuming) {
            if (!c.body.using() || --consumeTimeout <= 0) {
                consuming = false;
                c.body.stopUsing();
                return false;
            }
            c.body.sprint(false);
            return true;
        }
        float hp = c.hp();
        float max = c.self().getMaxHealth();
        // Emergency heal.
        if (c.has(Style.HEAL_POTS) && potCooldown == 0 && hp <= Math.max(6f, c.d.gappleBelow - 2)) {
            if (splash(c, Gear.SPLASH_HEAL)) {
                potCooldown = c.ticksScaled(8);
                return true;
            }
            if (drink(c, Gear.DRINK_HEAL)) return true;
        }
        // Gap timing: eat when there is space (they are webbed or far off), even a bit early;
        // never stand in their face eating unless it is an emergency.
        boolean space = fighting && c.target != null && (c.dist > 7 || Tactics.webbed(c.target) || c.brain.webbedIn());
        boolean inFace = fighting && c.target != null && c.dist < 3.2 && !space && hp > 6;
        if (c.has(Style.GAPPLE) && gappleCooldown == 0 && !inFace && hp <= c.d.gappleBelow + (space ? 4 : 0)
                && c.self().getAbsorptionAmount() < 2f && eat(c, Gear.GAPPLE)) {
            gappleCooldown = c.ticksScaled(40);
            return true;
        }
        if (fighting && c.has(Style.BUFF_POTS) && buffCooldown == 0) {
            if (buff(c, MobEffects.STRENGTH) || buff(c, MobEffects.SPEED)
                    || (c.self().isOnFire() && buff(c, MobEffects.FIRE_RESISTANCE))) {
                buffCooldown = c.ticksScaled(30);
                return true;
            }
        }
        if (c.has(Style.FOOD) && c.self().getFoodData().getFoodLevel() <= (fighting ? 6 : 16)
                && (!fighting || c.dist > 7 || hp > max * 0.6f) && eat(c, Gear.FOOD)) {
            return true;
        }
        // Out of fire with water when standing in it and no fire resistance.
        if (c.self().isOnFire() && !c.self().hasEffect(MobEffects.FIRE_RESISTANCE) && c.self().onGround()
                && c.body.has(Gear.WATER_BUCKET) && c.has(Style.WATER_CLUTCH)) {
            if (placeWater(c, c.self().blockPosition())) return true;
        }
        if (waterPlaced != null && --pickupTimer <= 0) pickUpWater(c);
        return false;
    }

    private int totemHold;
    private int lastEta = -1;
    private boolean smashSeen;
    private boolean smashNoticed;

    /** A totem is being held on purpose (a smash or dive is coming): the shield must not take the off hand. */
    public boolean holdingTotem() {
        return totemHold > 0;
    }

    /**
     * Auto-totem the way players do it. A shield player keeps the shield up and
     * only goes totem when health is genuinely low - or for the last moment
     * before a big hit lands: a mace smash from above or an elytra dive. Better
     * players swap later (they keep the shield longer) and more reliably; weak
     * ones react late or not at all.
     */
    private void totem(Ctx c) {
        if (totemHold > 0) totemHold--;
        if (!c.has(Style.TOTEM)) return;
        boolean held = Gear.TOTEM.test(c.body.off());
        if (c.has(Style.SMASH_TOTEM) && (c.target != null || c.brain.inDanger())) {
            if ((c.tick & 1) == 0) lastEta = bigHitEta(c);
            else if (lastEta > 0) lastEta--;
        } else {
            lastEta = -1;
        }
        int eta = lastEta;
        if (eta >= 0) {
            if (!smashSeen) {
                // One read per threat, like a person noticing it or not.
                smashSeen = true;
                smashNoticed = c.chance(0.35f + c.d.shieldSkill * 0.65f);
            }
            // Swap with just enough lead for our own hands: reaction time plus a tick.
            int lead = c.d.reactionTicks + 2;
            if (smashNoticed && eta <= lead) {
                totemHold = 30;
                if (!held && c.body.has(Gear.TOTEM) && c.body.offhand(Gear.TOTEM, true)) {
                    c.brain.note("totem up for the incoming smash");
                    totemTimer = -1;
                }
                return;
            }
        } else {
            smashSeen = false;
        }
        if (held) {
            totemTimer = -1;
            return;
        }
        if (!c.body.has(Gear.TOTEM)) return;
        float hp = c.hp();
        boolean shieldOff = Gear.SHIELD.test(c.body.off());
        // A shield stays until health is low; anything else (or nothing) gives way whenever a fight is on.
        boolean want = c.body.off().isEmpty() || (shieldOff ? hp < 10 : hp < 12 || c.brain.inDanger());
        if (!want) {
            totemTimer = -1;
            return;
        }
        if (totemTimer < 0) totemTimer = c.d.totemDelay;
        if (totemTimer-- <= 0 && c.body.offhand(Gear.TOTEM, hp < 8)) totemTimer = -1;
    }

    /**
     * Ticks until a big hit lands on us - an enemy falling onto us with a mace,
     * or diving at us on an elytra with one - or -1 if nothing is coming.
     */
    private static int bigHitEta(Ctx c) {
        var self = c.self();
        for (var e : c.level().getEntitiesOfClass(net.minecraft.world.entity.player.Player.class, self.getBoundingBox().inflate(24),
                pl -> pl != self && pl.isAlive() && Gear.MACE.test(pl.getMainHandItem()))) {
            if (e instanceof org.altarsmp.pbx.core.BotPlayer bp && bp.bot() != null && !c.brain.isEnemy(self, e)) continue;
            Vec3 v = e.getKnownMovement();
            Vec3 rel = self.position().subtract(e.position());
            if (e.isFallFlying()) {
                double speed = v.length();
                double closing = speed < 0.3 ? 0 : v.dot(rel) / (speed * rel.length());
                if (closing > 0.85 && rel.length() < 22) return (int) (rel.length() / speed);
                continue;
            }
            double dy = e.getY() - self.getY();
            double flat = Math.hypot(rel.x, rel.z);
            if (dy > 1.5 && flat < 4.5 && v.y < -0.2 && e.fallDistance > 1.5) {
                // Falling: roughly dy / speed, with gravity speeding it up.
                return (int) Math.max(0, dy / Math.max(0.3, -v.y + 0.04 * 3));
            }
        }
        return -1;
    }

    private boolean eat(Ctx c, Predicate<ItemStack> food) {
        if (!c.body.equip(food)) return false;
        c.body.use(InteractionHand.MAIN_HAND);
        if (c.body.using()) {
            consuming = true;
            consumeTimeout = 50;
            return true;
        }
        return false;
    }

    private boolean drink(Ctx c, Predicate<ItemStack> pot) {
        return eat(c, pot);
    }

    private boolean splash(Ctx c, Predicate<ItemStack> pot) {
        if (!c.body.equip(pot)) return false;
        c.body.look(c.body.yaw(), 88f);
        return c.body.use(InteractionHand.MAIN_HAND);
    }

    private boolean buff(Ctx c, Holder<MobEffect> effect) {
        if (c.self().hasEffect(effect)) return false;
        if (splash(c, Gear.splash(effect))) return true;
        return drink(c, Gear.drink(effect));
    }

    // --- water clutch --------------------------------------------------------------

    private boolean clutch(Ctx c) {
        var self = c.self();
        if (!c.has(Style.WATER_CLUTCH) || self.isFallFlying() || c.level().dimension() == net.minecraft.world.level.Level.NETHER) return false;
        if (self.onGround() || self.isInWater() || self.getDeltaMovement().y > -0.5) {
            clutchStep = 0;
            return false;
        }
        if (self.fallDistance < 4 || !c.body.has(Gear.WATER_BUCKET)) return false;
        if (c.brain.maceFalling()) return false;     // a deliberate smash fall
        // Find the ground below.
        BlockPos pos = self.blockPosition();
        for (int d = 1; d <= 5; d++) {
            BlockPos below = pos.below(d);
            if (Nav.solid(c.level(), below)) {
                if (d <= 3) {
                    c.body.equip(Gear.WATER_BUCKET);
                    c.body.look(c.body.yaw(), 90f);
                    if (placeWater(c, below.above())) {
                        clutchStep = 1;
                    }
                }
                return true;
            }
        }
        return false;
    }

    private boolean placeWater(Ctx c, BlockPos at) {
        if (!c.body.equip(Gear.WATER_BUCKET)) return false;
        c.aim.snap(c.body, Vec3.atBottomCenterOf(at));
        if (c.body.useOn(at.below(), Direction.UP, InteractionHand.MAIN_HAND) || c.body.use(InteractionHand.MAIN_HAND)) {
            waterPlaced = at;
            pickupTimer = 6;
            return true;
        }
        return false;
    }

    private void pickUpWater(Ctx c) {
        BlockPos at = waterPlaced;
        waterPlaced = null;
        if (at == null || !c.level().getBlockState(at).is(Blocks.WATER)) return;
        if (c.self().getEyePosition().distanceTo(Vec3.atCenterOf(at)) > 4.5) return;
        if (!c.body.equip(Gear.EMPTY_BUCKET)) return;
        c.aim.snap(c.body, Vec3.atCenterOf(at));
        c.body.use(InteractionHand.MAIN_HAND);
    }
}
