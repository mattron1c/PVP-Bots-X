package org.altarsmp.pbx.ai.combat;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.util.Mth;
import org.altarsmp.pbx.ai.Aim;
import org.altarsmp.pbx.ai.Build;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

import java.util.function.Predicate;

/**
 * Close-range fighting with whatever is in hand: sword, axe, mace on flat
 * ground, spear jabs, trident pokes. Owns weapon choice, crits, w-taps, crouch
 * tech, shield blocking and axe shield-breaks. The mace's aerial work lives in
 * {@link Mace}; this class only swings it.
 */
public final class Melee {

    private static final int WEAPON_COMMIT = 8;
    private static final float SWAP_CHARGE_LIMIT = 0.5f;
    private static final int AXE_WINDOW = 40;
    private static final int AXE_RETRIGGER = 100;

    private int weaponCommit;
    private int axeWindow;
    private int axeCooldown;
    private boolean pendingCrit;
    private int critWindow;
    private int whiffs;
    private int sprintRecovery;
    private int crouchHold;
    private boolean crouchCrit;
    private boolean knock;
    private boolean wasThreatened;
    private boolean shieldRoll;
    private int standUp;
    private boolean shieldUp;
    private int shieldHold;
    private int shieldCooldown;
    private int unarmedGap;
    private int comboHits;
    private int swapBack = -1;
    private int stapTicks;
    private int selectWait;

    public void reset(Ctx c) {
        if (shieldUp && c != null) c.body.stopUsing();
        shieldUp = false;
        pendingCrit = false;
        whiffs = 0;
        weaponCommit = axeWindow = axeCooldown = 0;
        sprintRecovery = 0;
        standUp = 0;
        crouchHold = 0;
        crouchCrit = false;
        comboHits = 0;
        lowHit = false;
    }

    private void timers() {
        if (stapTicks > 0) stapTicks--;
        if (weaponCommit > 0) weaponCommit--;
        if (axeWindow > 0) axeWindow--;
        if (axeCooldown > 0) axeCooldown--;
        if (critWindow > 0 && --critWindow == 0) pendingCrit = false;
        if (sprintRecovery > 0) sprintRecovery--;
        if (standUp > 0) standUp--;
        if (shieldHold > 0) shieldHold--;
        if (shieldCooldown > 0) shieldCooldown--;
        if (unarmedGap > 0) unarmedGap--;
        if (autoHit > 0) autoHit--;
        if (dragTicks > 0) dragTicks--;
        if (crouchHold > 0) crouchHold--;
    }

    /**
     * Wall-web knock: Brain has lined us up to drive them into a web hanging on
     * the wall behind them. Sprint hits only - a crit's knockback is too short.
     */
    public void knockMode(boolean on) {
        knock = on;
    }

    /** Vanilla refuses crits to a sprinting attacker; a committed jump-crit lets go of sprint. */
    public boolean maySprint() {
        return sprintRecovery <= 0 && !pendingCrit && !lowHit && crouchHold <= 0;
    }

    private boolean lowHit;

    /**
     * The target stands with a cobweb in their head block but not their feet
     * block - our head web, or one they walked into. The web's outline eats any
     * hit aimed high, so crouch and hit them in the feet, under the web.
     */
    public static boolean headWebbed(Ctx c) {
        if (c.target == null) return false;
        var b = c.target.getBoundingBox();
        BlockPos feet = BlockPos.containing(c.target.getX(), b.minY + 0.1, c.target.getZ());
        BlockPos head = BlockPos.containing(c.target.getX(), b.maxY - 0.25, c.target.getZ());
        if (head.equals(feet)) return false;
        var lvl = c.level();
        return lvl.getBlockState(head).is(Blocks.COBWEB) && !lvl.getBlockState(feet).is(Blocks.COBWEB);
    }

    /** Low point on the target's legs, just above any plate or button under them. */
    public static Vec3 feetPoint(Ctx c) {
        Vec3 eye = c.self().getEyePosition();
        var b = c.target.getBoundingBox();
        double x = net.minecraft.util.Mth.clamp(eye.x, b.minX + 0.05, b.maxX - 0.05);
        double z = net.minecraft.util.Mth.clamp(eye.z, b.minZ + 0.05, b.maxZ - 0.05);
        return new Vec3(x, b.minY + 0.4, z);
    }

    /** Where Brain should aim this tick when it is not the default body shot, else null. */
    public Vec3 aimOverride(Ctx c) {
        return lowHit ? feetPoint(c) : null;
    }

    public boolean shieldUp() {
        return shieldUp;
    }

    /** @return true if a hit was made this tick */
    public boolean tick(Ctx c, Mace mace) {
        timers();
        // Pearl drag: we just teleported in on our pearl - hit them on the landing tick, before
        // they have even seen us arrive.
        Vec3 pos = c.self().position();
        if (lastPos != null && pos.distanceToSqr(lastPos) > 36) dragTicks = 4;
        lastPos = pos;
        predictShield(c);
        if (swapBack >= 0) {
            // Straight back to the weapon we swapped from, as a player's next scroll would.
            c.body.select(swapBack);
            swapBack = -1;
            weaponCommit = WEAPON_COMMIT;
        }
        chooseWeapon(c, mace);
        handleShield(c);
        boolean wasLow = lowHit;
        lowHit = headWebbed(c) && c.boxDistance() < c.reach() + 1.5;
        if (lowHit) {
            // Crouch under the web: lower eyes, a steeper line to their feet, no sprint knockback
            // to knock them out of the trap, and no jump-crits (jumping lifts us into the web line).
            pendingCrit = false;
            if (!wasLow) c.brain.note("crouching to hit under the head web");
        }
        posture(c);
        if (spearTricks(c)) return true;
        if (!c.inReach()) {
            if (pendingCrit && c.boxDistance() > c.reach() + 0.6) whiffs = Math.min(whiffs + 1, 3);
            pendingCrit = false;
            crouchCrit = false;
            // Less practised players click a touch early and swing at air just out of reach -
            // which costs them their charge, exactly as it would a person.
            if (!shieldUp && c.d.combo < 0.85f && c.boxDistance() < c.reach() + 0.7 && c.body.charge() > 0.9f
                    && c.chance((1f - c.d.combo) * 0.12f)) {
                c.body.swing();
            }
            return false;
        }
        if (shieldUp) return false;
        // A player's crosshair stops on block outlines - cobwebs included - so no hitting through them.
        if (!lineOfFire(c)) return false;
        if (!c.aim.onTarget(c.body, c.target, 30)) return false;
        // A raised shield facing us with no axe to hand: a swing would only be blocked. Brain walks
        // us round to their back instead (backstab).
        if (shieldInTheWay(c) && !c.body.has(Gear.AXE)) return false;

        ItemStack held = c.body.main();
        boolean armed = Gear.MELEE.test(held);
        if (!armed && c.body.has(Gear.MELEE)) return false;      // the swap back is coming
        if (!armed && unarmedGap > 0) return false;
        float need = Gear.MACE.test(held) ? 0.85f : c.d.chargeThreshold;
        if (autoHit > 0 || dragTicks > 0) need = Math.min(need, 0.6f);
        if (c.body.charge() < need) return false;
        // Still in hurt frames from the last hit: a swing now only thuds and wastes the charge.
        // Players wait the half-second; so do we (a falling mace still hits for the difference).
        if (c.target.invulnerableTime > 10 && !(Gear.MACE.test(held) && c.self().fallDistance > 1.5)) return false;
        if (!hitSelect(c)) return false;

        // Spears jab rather than swing.
        if (Gear.SPEAR.test(held)) {
            if (c.body.stab()) {
                afterHit(c);
                return true;
            }
            return false;
        }

        boolean wantCrit = !lowHit && !knock && c.has(Style.CRITS) && whiffs < 2 && c.chance(Mth.clamp(c.d.combo * (1f + 0.3f * c.brain.aggression()) * critMood(c, held), 0f, 1f))
                && !c.self().isInWater() && !c.self().onClimbable() && c.self().getDeltaMovement().y > -1.0;
        if (wantCrit || pendingCrit) {
            if (c.self().onGround() && !pendingCrit) {
                c.body.jump();
                pendingCrit = true;
                critWindow = 16;
                // Crouch-crit: duck on the way down - a smaller box while their reply comes in.
                crouchCrit = c.has(Style.CROUCH_HITS) && c.chance(c.d.combo * 0.35f);
                return false;
            }
            if (pendingCrit && c.self().onGround()) pendingCrit = false;
            if (pendingCrit && (c.self().getDeltaMovement().y >= 0 || c.self().fallDistance <= 0)) {
                return false;   // still rising; canCriticalAttack wants real descent
            }
        }
        boolean crit = !c.self().onGround() && c.self().fallDistance > 0 && !c.self().isSprinting();
        boolean sprintHit = c.self().isSprinting();
        int swap = attributeSwapSlot(c, held);
        if (swap >= 0) {
            swapBack = c.body.selected();
            c.body.swapHit(c.target, swap);
            c.brain.note(Gear.AXE.test(c.body.main()) ? "axe-swap shield break" : "breach swap");
        } else {
            c.body.attack(c.target);
        }
        if (crit) c.bot.stats.crits++;
        afterHit(c);
        crouchCrit = false;
        // Crouch hit: on some non-sprint hits, duck for the moment their counter-swing comes.
        if (!sprintHit && !lowHit && c.has(Style.CROUCH_HITS) && c.chance(0.12f + c.d.combo * 0.25f)) {
            crouchHold = 3 + c.self().getRandom().nextInt(4);
        }
        // People shield right after taking a sprint hit: have the axe ready for it.
        if (sprintHit && hasShield(c.target) && axeCooldown == 0 && c.has(Style.AXE_SHIELD_BREAK) && c.body.has(Gear.AXE)
                && c.chance(c.d.combo * 0.4f)) axeWindow = 15;
        return true;
    }

    /**
     * When to crit and when to stay on the ground. The first exchange and a fight we are losing want
     * sprint hits: they push the other one off us. Mid-combo a jump would let them out, unless the
     * crit finishes them.
     */
    private static float critMood(Ctx c, ItemStack held) {
        if (!c.has(Style.DUEL_SENSE) || c.d.combo < 0.8f) return 1f;
        float hp = c.target.getHealth() + c.target.getAbsorptionAmount();
        if (hp < Gear.attackDamage(held) * 1.2) return 1.3f;
        return switch (c.brain.duel().phase()) {
            case OPENING -> 0.35f;
            case PRESSURED -> 0.4f;
            case COMBO -> 0.7f;
            case PUNISH -> 1.3f;
            default -> 1f;
        };
    }

    private void afterHit(Ctx c) {
        c.bot.stats.hits++;
        c.brain.duel().landed(c.tick);
        c.bot.stats.bestCombo = Math.max(c.bot.stats.bestCombo, c.brain.duel().chain());
        pendingCrit = false;
        whiffs = 0;
        standUp = 6;
        unarmedGap = 10;
        comboHits++;
        // Vanilla clears sprint after a sprint-hit; a w-tap gets it back next tick.
        boolean wtap = c.has(Style.WTAP) && c.chance(c.d.wtapChance);
        sprintRecovery = wtap ? 1 : Math.round((1f - c.d.combo) * 8f) + 1;
        if (wtap) c.body.forward(0f);
        else if (!knock && c.has(Style.S_TAP) && c.chance(c.d.combo * 0.45f * (1f - 0.5f * c.brain.aggression()))) stapTicks = 2 + (c.chance(0.5f) ? 1 : 0);
    }

    /** S-tap: step back for a couple of ticks after a hit (Brain reads this for footwork). */
    public boolean stapping() {
        return stapTicks > 0;
    }

    /**
     * Re-aims at a part of the target no block outline covers. If a cobweb is in
     * the way, cut it instead (what a player's left click would do anyway).
     */
    private boolean lineOfFire(Ctx c) {
        var self = c.self();
        Vec3 normal = lowHit ? feetPoint(c) : Aim.aimPoint(c.body, c.target, false, 0);
        BlockHitResult wall = Build.blocker(self, normal);
        if (wall == null) {
            if (c.build.miningWeb(c.level()) && !c.brain.webbedIn()) c.build.stopMining(self);
            return true;
        }
        Vec3 shot = Build.clearShot(self, c.target, c.reach());
        if (shot != null) {
            c.aim.at(c.body, shot, c.d);
            return true;
        }
        BlockPos pos = wall.getBlockPos();
        // Never cut the web that holds a head-webbed target - that is the whole trap.
        if (lowHit && pos.equals(BlockPos.containing(c.target.getX(), c.target.getBoundingBox().maxY - 0.25, c.target.getZ()))) {
            return false;
        }
        if (c.has(Style.BREAK_WEBS) && c.level().getBlockState(pos).is(Blocks.COBWEB) && !c.build.ownWebs.contains(pos)) {
            c.build.mine(c.body, pos);
            c.brain.note("cutting through a web");
            return false;
        }
        // A block they hide behind (or put up between us): break it if it is quick with what we carry.
        int t = org.altarsmp.pbx.ai.Dig.breakTicks(c, pos);
        if (t > 0 && t <= 30 && org.altarsmp.pbx.ai.Dig.allowed(c)) {
            if (!c.build.mining()) c.brain.note("breaking the block in the way");
            c.build.mine(c.body, pos);
        }
        return false;
    }

    /**
     * Hit selection. Never waste a hit into invulnerability frames (it only deals
     * the difference over the last hit), and against a charged player standing
     * at the edge of reach, let them swing first and punish - their swing resets
     * their cooldown, ours lands on a defenceless window.
     */
    private boolean hitSelect(Ctx c) {
        // Free windows never wait: a shield still rising (blocking starts 0.25 s after it goes up),
        // a shield just disabled, our pearl landing, or our own shield just broken (autohit).
        // ...and a target eating or drinking: their hands are busy, nothing comes back.
        boolean busy = c.target.isUsingItem() && !Gear.SHIELD.test(c.target.getUseItem());
        if (shieldRaising(c) || shieldDisabled(c.target) || dragTicks > 0 || autoHit > 0 || busy) {
            selectWait = 0;
            return true;
        }
        if (!c.has(Style.HIT_SELECT) || !c.chance(0.4f + c.d.combo * 0.6f - c.brain.aggression() * 0.3f)) {
            selectWait = 0;
            return true;
        }
        if (c.target.invulnerableTime > 10) return false;
        if (c.target instanceof net.minecraft.world.entity.player.Player pl && c.d.combo >= 0.85f && selectWait < 5
                && pl.getAttackStrengthScale(0f) > 0.95f && !pl.swinging && c.boxDistance() > c.reach() - 0.45) {
            selectWait++;
            return false;
        }
        selectWait = 0;
        return true;
    }

    /**
     * Attribute swap targets, from the weapon held since last tick:
     * axe for a blocking target (shield disabled with the carrier's damage), or a
     * Breach mace against heavy armour (sword damage plus armour piercing).
     */
    private int attributeSwapSlot(Ctx c, ItemStack held) {
        if (!c.has(Style.ATTRIBUTE_SWAP) || c.d.combo < 0.55f || !c.body.heldSinceLastTick() || !c.chance(c.d.combo)) return -1;
        if (c.target.isBlocking() && c.has(Style.AXE_SHIELD_BREAK) && !Gear.AXE.test(held)) {
            int axe = c.body.hotbar(Gear.AXE);
            if (axe >= 0) return axe;
        }
        if (c.has(Style.BREACH_SWAP) && c.target.getArmorValue() >= 12 && !Gear.MACE.test(held)) {
            for (int i = 0; i < 9; i++) {
                ItemStack s = c.body.inv().getItem(i);
                if (Gear.MACE.test(s) && Gear.breach(c.level(), s) > 0 && Gear.attackDamage(held) >= Gear.attackDamage(s)) return i;
            }
        }
        return -1;
    }

    // --- spear tricks ---------------------------------------------------------------

    /** True while the bot holds a carrier between spear swap-jabs (Brain spaces by the spear's reach). */
    private boolean spamming;

    /** Reach Brain should space the fight by: the spear's when we are swap-jabbing with it. */
    public double fightReach(Ctx c) {
        if (spamming) {
            int s = spearSlot(c);
            if (s >= 0) return c.reachWith(c.body.inv().getItem(s));
        }
        return c.reach();
    }

    private static int spearSlot(Ctx c) {
        int best = -1;
        double dmg = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack s = c.body.inv().getItem(i);
            if (Gear.SPEAR.test(s) && Gear.attackDamage(s) > dmg) {
                dmg = Gear.attackDamage(s);
                best = i;
            }
        }
        return best;
    }

    /**
     * Damage per tick of jabbing off an item's cooldown. Swapping costs a tick
     * (the slot change resets the charge), and the target's invulnerability
     * caps everything at one full hit per 10 ticks.
     */
    private static double jabRate(ItemStack attrs, boolean swapped) {
        double delay = 20.0 / Math.max(0.05, Gear.attackSpeed(attrs)) + (swapped ? 1 : 0);
        return Gear.attackDamage(attrs) / Math.max(10.0, delay);
    }

    /**
     * Spear swap-spam carrier: the hotbar item whose attack speed and damage give
     * the best jab rate. A jab reads the attack damage and cooldown attributes
     * still applied from the item held last tick, so a fast item (a sword, or a
     * custom zero-cooldown item) lets the spear jab on that item's cooldown
     * instead of its own slow one.
     * @return hotbar slot, or -1 when plain spear jabs are already best
     */
    private static int spamCarrier(Ctx c, ItemStack spear) {
        double best = jabRate(spear, false) * 1.1;
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack s = c.body.inv().getItem(i);
            if (s.isEmpty() || Gear.SPEAR.test(s) || Gear.MACE.test(s) || Gear.SHIELD.test(s) || s.has(net.minecraft.core.component.DataComponents.FOOD)) continue;
            double rate = jabRate(s, true);
            if (rate > best) {
                best = rate;
                slot = i;
            }
        }
        return slot;
    }

    /**
     * <ul>
     *   <li><b>Spear reach swap</b>: holding the spear, the target is past normal
     *       reach but inside the spear's. Flick to the mace (falling: a smash) or
     *       the axe (they are blocking) and hit at spear range.</li>
     *   <li><b>Swap-jab</b>: holding a carrier, flick to the spear and jab in the same
     *       tick - the jab uses the carrier's cooldown and damage, so the spear
     *       never sits through its own long cooldown. Back to the carrier next tick.</li>
     * </ul>
     * @return true if it hit this tick
     */
    private boolean spearTricks(Ctx c) {
        if (shieldUp || c.d.combo < 0.55f || !c.body.heldSinceLastTick()) return false;
        ItemStack held = c.body.main();
        double box = c.boxDistance();
        if (Gear.SPEAR.test(held)) {
            if (!c.has(Style.SPEAR_REACH) || box <= 3.0 || box > c.reach() || c.body.charge() < 0.9f) return false;
            int slot = -1;
            String what = null;
            if (c.body.has(Gear.MACE) && c.self().fallDistance > 1.5 && !c.self().onGround() && c.self().getDeltaMovement().y < 0) {
                slot = c.body.hotbar(Gear.MACE);
                what = "spear-reach mace smash";
            } else if (c.target.isBlocking() && c.has(Style.AXE_SHIELD_BREAK)) {
                slot = c.body.hotbar(Gear.AXE);
                what = "spear-reach shield break";
            }
            if (slot < 0 || !lineOfFire(c) || !c.aim.onTarget(c.body, c.target, 30)) return false;
            swapBack = c.body.selected();
            c.body.swapHit(c.target, slot);
            if (what.contains("smash")) c.bot.stats.smashes++;
            c.brain.note(what);
            afterHit(c);
            return true;
        }
        if (!c.has(Style.SPEAR_SPAM)) return false;
        int spear = spearSlot(c);
        if (spear < 0) return false;
        ItemStack sp = c.body.inv().getItem(spear);
        if (box > c.reachWith(sp) || box < c.minReachWith(sp)) return false;
        // Only worth it when we are deliberately spamming, or the spear reaches where our hand can't.
        if (!spamming && box <= c.reach()) return false;
        if (c.body.charge() < c.d.chargeThreshold) return false;
        if (!lineOfFire(c) || !c.aim.onTarget(c.body, c.target, 30)) return false;
        if (!hitSelect(c)) return false;
        int back = c.body.selected();
        c.body.select(spear);
        if (c.body.stab()) {
            swapBack = back;
            c.brain.note("spear swap-jab");
            afterHit(c);
            return true;
        }
        c.body.select(back);
        return false;
    }

    // --- shield reading (Diamond SMP) ----------------------------------------------------

    private int autoHit;
    private int dragTicks;
    private Vec3 lastPos;
    private boolean targetWasEating;

    static boolean hasShield(net.minecraft.world.entity.LivingEntity e) {
        return Gear.SHIELD.test(e.getOffhandItem()) || Gear.SHIELD.test(e.getMainHandItem());
    }

    /** The shield is up but not blocking yet: vanilla shields block only 0.25 s after raising. */
    static boolean shieldRaising(Ctx c) {
        return c.target.isUsingItem() && Gear.SHIELD.test(c.target.getUseItem()) && !c.target.isBlocking();
    }

    static boolean shieldDisabled(net.minecraft.world.entity.LivingEntity e) {
        return e instanceof net.minecraft.world.entity.player.Player pl
                && pl.getCooldowns().isOnCooldown(new ItemStack(net.minecraft.world.item.Items.SHIELD));
    }

    /** Their blocking shield faces us: a hit from here is blocked. */
    public static boolean shieldInTheWay(Ctx c) {
        if (c.target == null || !c.target.isBlocking()) return false;
        Vec3 look = c.target.getLookAngle();
        Vec3 toUs = c.self().position().subtract(c.target.position());
        return look.x * toUs.x + look.z * toUs.z > 0;
    }

    /**
     * Shield patterns: almost everyone raises their shield right after a golden
     * apple. Have the axe out for the moment they finish eating.
     */
    private void predictShield(Ctx c) {
        if (!(c.target instanceof net.minecraft.world.entity.player.Player pl)) return;
        boolean eating = pl.isUsingItem() && pl.getUseItem().has(net.minecraft.core.component.DataComponents.FOOD);
        if (targetWasEating && !eating && hasShield(pl) && axeCooldown == 0 && c.has(Style.AXE_SHIELD_BREAK)
                && c.body.has(Gear.AXE) && c.chance(c.d.shieldSkill)) {
            axeWindow = 25;
            c.brain.note("axe ready for their post-gap shield");
        }
        targetWasEating = eating;
    }

    /**
     * Crouching, asked for afresh every tick (Body lets go otherwise, so a
     * crouch can never get stuck): under a head web, a short duck after some
     * hits, the way down of a crouch-crit, and crouch tech between swings.
     */
    private void posture(Ctx c) {
        boolean tech = c.has(Style.CROUCH_TECH) && c.d.combo >= 0.85f && standUp <= 0 && !shieldUp
                && c.body.charge() < c.d.chargeThreshold - 0.3f && c.inReach();
        boolean critDuck = crouchCrit && pendingCrit && !c.self().onGround() && c.self().getDeltaMovement().y < 0;
        if (lowHit || crouchHold > 0 || critDuck || tech) c.body.sneak(true);
    }

    // --- weapon choice ------------------------------------------------------------

    private void chooseWeapon(Ctx c, Mace mace) {
        if (c.build.mining()) return;           // the pickaxe or shears are out for a reason
        Predicate<ItemStack> want = desired(c, mace);
        if (want == null || want.test(c.body.main())) return;
        boolean armed = Gear.MELEE.test(c.body.main());
        boolean urgent = mace.smashReady(c) && want == Gear.MACE;
        if (!urgent && armed && weaponCommit > 0) return;
        if (!urgent && armed && c.body.charge() >= SWAP_CHARGE_LIMIT && !Gear.AXE.test(c.body.main())) return;
        int slot = Gear.best(c.body, want);
        if (slot < 0) return;
        if (slot >= 9) {
            c.body.equip(s -> s == c.body.inv().getItem(slot));
        } else {
            c.body.select(slot);
        }
        weaponCommit = WEAPON_COMMIT;
    }

    private Predicate<ItemStack> desired(Ctx c, Mace mace) {
        spamming = false;
        Predicate<ItemStack> want = desiredWeapon(c, mace);
        // A spear fight with Swap Spam holds the carrier and flicks to the spear per jab.
        if (want == Gear.SPEAR && c.has(Style.SPEAR_SPAM) && c.d.combo >= 0.55f) {
            int spear = spearSlot(c);
            if (spear >= 0) {
                int carrier = spamCarrier(c, c.body.inv().getItem(spear));
                if (carrier >= 0) {
                    spamming = true;
                    final ItemStack chosen = c.body.inv().getItem(carrier);
                    return s -> s == chosen;
                }
            }
        }
        return want;
    }

    private Predicate<ItemStack> desiredWeapon(Ctx c, Mace mace) {
        if (axeWindow > 0 && c.body.has(Gear.AXE)) return Gear.AXE;
        // Someone who lives behind their shield: walk in with the axe already out.
        if (c.has(Style.DUEL_SENSE) && c.brain.duel().habits().shields > 0.6f && hasShield(c.target) && !shieldDisabled(c.target)
                && axeCooldown == 0 && c.has(Style.AXE_SHIELD_BREAK) && c.body.has(Gear.AXE) && c.dist < 5) {
            axeWindow = 20;
            axeCooldown = AXE_RETRIGGER;
            return Gear.AXE;
        }
        if (c.target.isBlocking() && axeCooldown == 0 && c.has(Style.AXE_SHIELD_BREAK) && c.body.has(Gear.AXE)) {
            axeWindow = AXE_WINDOW;
            axeCooldown = AXE_RETRIGGER;
            return Gear.AXE;
        }
        if (c.body.has(Gear.MACE) && (mace.smashReady(c) || (c.has(Style.FAVOR_MACE) && !c.body.has(Gear.SWORD)))) {
            return mace.pickMace(c);
        }
        if (c.has(Style.FAVOR_SPEAR) && c.body.has(Gear.SPEAR)) return Gear.SPEAR;
        if (c.has(Style.FAVOR_AXE) && c.body.has(Gear.AXE)) return Gear.AXE;
        if (c.body.has(Gear.SWORD)) return Gear.SWORD;
        if (c.body.has(Gear.AXE)) return Gear.AXE;
        if (c.body.has(Gear.SPEAR)) return Gear.SPEAR;
        if (c.body.has(Gear.MACE)) return mace.pickMace(c);
        if (c.body.has(Gear.TRIDENT)) return Gear.TRIDENT;
        return null;
    }

    // --- shield -------------------------------------------------------------------

    private void handleShield(Ctx c) {
        // Autohit: the moment our shield gets disabled, the swing is already coming.
        if (shieldUp && c.self().getCooldowns().isOnCooldown(new ItemStack(net.minecraft.world.item.Items.SHIELD))) {
            autoHit = 4;
            c.brain.note("shield disabled - autohit");
        }
        if (!c.has(Style.USE_SHIELD) || c.self().getCooldowns().isOnCooldown(new ItemStack(net.minecraft.world.item.Items.SHIELD))) {
            lower(c);
            return;
        }
        if (!Gear.SHIELD.test(c.body.off())) {
            // The totem keeps the off hand while health is low or a smash is coming; the shield only
            // comes back with a margin (14 hp), so the two never trade places every second.
            if (c.has(Style.TOTEM) && Gear.TOTEM.test(c.body.off()) && (c.hp() < 14 || c.brain.holdingTotem())) {
                lower(c);
                return;
            }
            if (!c.body.offhand(Gear.SHIELD)) lower(c);
            return;
        }
        boolean enemySwinging = c.target.swinging || (c.target instanceof net.minecraft.world.entity.player.Player pl
                && pl.getAttackStrengthScale(0f) > 0.85f);
        boolean threatened = c.dist <= 4.2 && !c.target.isBlocking() && enemySwinging;
        // One decision per threat - a dice roll every tick ends up always raising it.
        // Someone who always swings the moment they can gets blocked more; losing a combo, more still.
        if (threatened && !wasThreatened) {
            float mood = 1f - 0.35f * c.brain.aggression();
            if (c.has(Style.DUEL_SENSE)) {
                var duel = c.brain.duel();
                if (duel.phase() == Duel.Phase.PRESSURED) mood += 0.35f;
                if (duel.phase() == Duel.Phase.COMBO || duel.phase() == Duel.Phase.PUNISH) mood -= 0.6f;
                mood += (duel.habits().swingsEarly - 0.3f) * 0.6f;
            }
            shieldRoll = c.chance(c.d.shieldSkill * mood);
        }
        wasThreatened = threatened;
        if (!shieldUp && threatened && shieldRoll && shieldCooldown == 0 && c.body.charge() < 0.7f) {
            c.body.use(InteractionHand.OFF_HAND);
            shieldUp = c.body.using();
            // A shield only blocks after 5 ticks up: hold it long enough to matter.
            shieldHold = 7 + (int) ((1f - c.d.shieldSkill) * 8);
            return;
        }
        if (shieldUp && !c.body.using()) shieldUp = false;
        if (shieldUp && shieldHold == 0 && (!threatened || c.body.charge() >= c.d.chargeThreshold)) {
            lower(c);
            shieldCooldown = 8 + c.self().getRandom().nextInt(6);
        }
    }

    private void lower(Ctx c) {
        if (shieldUp) {
            c.body.stopUsing();
            shieldUp = false;
        }
    }

    /** Raises the shield right now (e.g. against an incoming mace smash). */
    public boolean raiseShield(Ctx c) {
        if (!c.body.offhand(Gear.SHIELD)) return false;
        if (!shieldUp) {
            c.body.use(InteractionHand.OFF_HAND);
            shieldUp = c.body.using();
        }
        shieldHold = 10;
        return shieldUp;
    }
}
