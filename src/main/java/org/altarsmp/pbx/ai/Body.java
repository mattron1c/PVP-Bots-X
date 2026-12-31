package org.altarsmp.pbx.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.PiercingWeapon;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.core.BotPlayer;

import java.util.function.Predicate;

/**
 * The bot's hands and feet. Turns intents into exactly the entity state a real
 * client would produce - movement input, rotation, swings, item use - and makes
 * no decisions of its own.
 */
public final class Body {

    private BotPlayer p;

    private float forward;
    private float strafe;
    private boolean sprint;
    private boolean sneak;
    private boolean jump;
    private boolean jumpHold;

    public void bind(BotPlayer player) {
        this.p = player;
        forward = strafe = 0;
        sprint = sneak = jump = jumpHold = false;
    }

    public BotPlayer p() {
        return p;
    }

    // --- movement -------------------------------------------------------------

    public void forward(float v) { forward = clamp(v); }
    public void strafe(float v) { strafe = clamp(v); }
    public void sprint(boolean v) { sprint = v; }
    /**
     * Crouch for this tick only. Every caller that wants to stay crouched asks
     * again each tick; apply() lets go otherwise - so a module that stops
     * running can never leave the bot stuck crouching.
     */
    public void sneak(boolean v) { sneak = v; }
    public void jump() { jump = true; }
    public void holdJump(boolean v) { jumpHold = v; }
    public boolean sneaking() { return sneak; }
    public float forwardInput() { return forward; }

    public void stop() {
        forward = 0;
        strafe = 0;
        sprint = false;
    }

    /**
     * Moves in a world-space direction regardless of where the bot is looking,
     * which is how a player strafes around someone while keeping their crosshair
     * on them. Derived from {@code Entity.moveRelative}: facing is (-sin, cos),
     * and positive strafe input is to the LEFT, i.e. (cos, sin).
     */
    public void moveToward(double dx, double dz, float speed) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-4) {
            forward = strafe = 0;
            return;
        }
        dx /= len;
        dz /= len;
        double yaw = Math.toRadians(p.getYRot());
        double sin = Math.sin(yaw), cos = Math.cos(yaw);
        forward = clamp((float) ((-dx * sin + dz * cos) * speed));
        strafe = clamp((float) ((dx * cos + dz * sin) * speed));
    }

    private boolean keyboard;

    /**
     * Keyboard movement: a player only has W/A/S/D, so every input is -1, 0 or 1
     * (diagonals normalised, like the vanilla client does). Combat footwork turns
     * this on - analogue strafing at odd angles is a dead giveaway of a bot.
     */
    public void keyboard(boolean on) { keyboard = on; }

    private static float key(float v) {
        return v > 0.38f ? 1f : v < -0.38f ? -1f : 0f;
    }

    private boolean trusted;

    /** This tick's step was already checked (or is a planned drop or jump): skip the edge guard. */
    public void trustStep() { trusted = true; }

    /**
     * Last check before the feet move. Strafing, kiting and backing off are steered by the enemy's
     * position, not the ground - so if the step leads off a cliff or into lava, slide along the edge
     * instead, or stand still if there is nowhere to slide. Crouching already holds the edge.
     */
    private void guardEdge() {
        if (trusted || sneak || (forward == 0 && strafe == 0) || !p.onGround() || p.isOnFire() || p.isPassenger()) return;
        double yaw = Math.toRadians(p.getYRot()), sin = Math.sin(yaw), cos = Math.cos(yaw);
        double wx = -sin * forward + cos * strafe, wz = cos * forward + sin * strafe;
        var level = (net.minecraft.server.level.ServerLevel) p.level();
        Vec3 pos = p.position();
        if (!Nav.deadly(level, pos, wx, wz)) return;
        for (int s = -1; s <= 1; s += 2) {
            double c = 0.5, n = 0.8660254 * s;                  // 60 degrees either way
            double x = wx * c - wz * n, z = wx * n + wz * c;
            if (!Nav.deadly(level, pos, x, z)) {
                moveToward(x, z, 1f);
                sprint = false;
                return;
            }
        }
        forward = strafe = 0;
        sprint = false;
        jump = false;
    }

    /** Pushes the intent onto the entity. Runs every tick before physics. */
    public void apply() {
        guardEdge();
        trusted = false;
        if (keyboard) {
            float f = key(forward), s = key(strafe);
            if (f != 0 && s != 0) {
                f *= 0.70710677f;
                s *= 0.70710677f;
            }
            forward = f;
            strafe = s;
        }
        // Shift dismounts: never let a crouch-hit throw the bot out of its boat.
        if (p.isPassenger()) sneak = false;
        boolean canSprint = sprint && forward > 0.6f && !sneak && p.getFoodData().getFoodLevel() > 6 && !p.isUsingItem();
        if (p.isSprinting() != canSprint) p.setSprinting(canSprint);
        p.setShiftKeyDown(sneak);
        p.xxa = strafe;
        p.zza = forward;
        boolean jumping = jumpHold || (jump && (p.onGround() || p.isInWater() || p.onClimbable()));
        p.setJumping(jumping);
        jump = false;
        p.setLastClientInput(new Input(forward > 0.1f, forward < -0.1f, strafe > 0.1f, strafe < -0.1f,
                jumping, sneak, canSprint));
        sneak = false;
        if (offhandCooldown > 0) offhandCooldown--;
        lastMain = main();
    }

    // --- aim ------------------------------------------------------------------

    public void look(float yaw, float pitch) {
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setYBodyRot(yaw);
        p.setXRot(Math.max(-90f, Math.min(90f, pitch)));
    }

    public float yaw() { return p.getYRot(); }
    public float pitch() { return p.getXRot(); }

    public float[] rotationTo(Vec3 point) {
        double dx = point.x - p.getX();
        double dy = point.y - p.getEyeY();
        double dz = point.z - p.getZ();
        double h = Math.sqrt(dx * dx + dz * dz);
        return new float[]{(float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0), (float) -Math.toDegrees(Math.atan2(dy, h))};
    }

    // --- combat ---------------------------------------------------------------

    public float charge() {
        return p.getAttackStrengthScale(0.5f);
    }

    /**
     * A vanilla attack, then the swing - in that order. Swinging resets the
     * cooldown (ServerPlayer.swing), so swinging first meant every hit landed at
     * the 20% floor. That was the "bots do no damage" bug in the plugin's V1-V4.
     */
    public void attack(Entity target) {
        p.resetLastActionTime();
        p.attack(target);
        p.swing(InteractionHand.MAIN_HAND);
        p.resetAttackStrengthTicker();
    }

    public void swing() {
        p.swing(InteractionHand.MAIN_HAND);
    }

    /** Spear jab - the same path as the client's STAB action packet. */
    public boolean stab() {
        ItemStack stack = p.getMainHandItem();
        PiercingWeapon weapon = stack.get(DataComponents.PIERCING_WEAPON);
        if (weapon == null || p.cannotAttackWithItem(stack, 5)) return false;
        p.resetLastActionTime();
        weapon.attack(p, EquipmentSlot.MAINHAND);
        p.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    public boolean use(InteractionHand hand) {
        ItemStack held = p.getItemInHand(hand);
        if (held.isEmpty()) return false;
        try {
            p.resetLastActionTime();
            return p.gameMode.useItem(p, p.level(), held, hand).consumesAction();
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean useOn(BlockPos against, Direction face, InteractionHand hand) {
        Vec3 hit = Vec3.atCenterOf(against).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        try {
            p.resetLastActionTime();
            return p.gameMode.useItemOn(p, p.level(), p.getItemInHand(hand), hand,
                    new BlockHitResult(hit, face, against, false)).consumesAction();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Uses the held item on an exact block face point (what a client sends for a right-click on a block). */
    public boolean useOn(BlockHitResult hit, InteractionHand hand) {
        try {
            p.resetLastActionTime();
            return p.gameMode.useItemOn(p, p.level(), p.getItemInHand(hand), hand, hit).consumesAction();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Attribute swap: hit with the hotbar item in {@code slot} while the attack
     * damage and speed attributes still belong to the item held last tick.
     * Vanilla only refreshes equipment attributes during the entity tick, after
     * packets - exactly what a client's "swap + click in one tick" exploits.
     */
    public void swapHit(Entity target, int slot) {
        select(slot);
        attack(target);
    }

    /** True when the main-hand item was already held at the end of last tick (its attributes are live). */
    public boolean heldSinceLastTick() {
        return lastMain != null && main() == lastMain;
    }

    private ItemStack lastMain;

    public void interact(Entity entity, InteractionHand hand) {
        try {
            p.interactOn(entity, hand, entity.getBoundingBox().getCenter().subtract(entity.position()));
        } catch (Throwable ignored) {
        }
    }

    public void release() {
        if (p.isUsingItem()) p.releaseUsingItem();
    }

    public void stopUsing() {
        if (p.isUsingItem()) p.stopUsingItem();
    }

    public boolean using() {
        return p.isUsingItem();
    }

    // --- inventory ------------------------------------------------------------

    public Inventory inv() {
        return p.getInventory();
    }

    public ItemStack main() { return p.getMainHandItem(); }
    public ItemStack off() { return p.getOffhandItem(); }

    public boolean holding(Predicate<ItemStack> test) {
        return test.test(main());
    }

    public int hotbar(Predicate<ItemStack> test) {
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv().getItem(i);
            if (!s.isEmpty() && test.test(s)) return i;
        }
        return -1;
    }

    /** Any main-inventory slot (0-35), hotbar first. */
    public int anywhere(Predicate<ItemStack> test) {
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv().getItem(i);
            if (!s.isEmpty() && test.test(s)) return i;
        }
        return -1;
    }

    public boolean has(Predicate<ItemStack> test) {
        return anywhere(test) >= 0 || test.test(off());
    }

    public boolean has(Item item) {
        return has(s -> s.is(item));
    }

    public int count(Item item) {
        int n = 0;
        for (int i = 0; i < inv().getContainerSize(); i++) {
            ItemStack s = inv().getItem(i);
            if (s.is(item)) n += s.getCount();
        }
        return n;
    }

    public void select(int slot) {
        if (slot >= 0 && slot < 9 && inv().getSelectedSlot() != slot) inv().setSelectedSlot(slot);
    }

    public int selected() {
        return inv().getSelectedSlot();
    }

    /**
     * Gets a matching item into the main hand, pulling it from storage into the
     * least valuable hotbar slot when needed - the hotbar-swap a player does with
     * the number keys in their inventory.
     */
    public boolean equip(Predicate<ItemStack> test) {
        if (test.test(main())) return true;
        int slot = hotbar(test);
        if (slot < 0) {
            int from = anywhere(test);
            if (from < 0) return false;
            slot = spareHotbarSlot();
            ItemStack moving = inv().getItem(from);
            inv().setItem(from, inv().getItem(slot));
            inv().setItem(slot, moving);
        }
        select(slot);
        return true;
    }

    public boolean equip(Item item) {
        return equip(s -> s.is(item));
    }

    private int spareHotbarSlot() {
        for (int i = 8; i >= 0; i--) if (inv().getItem(i).isEmpty()) return i;
        return 8;
    }

    private int offhandCooldown;

    /** Moves a matching stack into the off hand (rate-limited; see {@link #offhand(Predicate, boolean)}). */
    public boolean offhand(Predicate<ItemStack> test) {
        return offhand(test, false);
    }

    /**
     * Moves a matching stack into the off hand. Shields are equippable in the off
     * hand, so every swap plays the armour-equip sound - two modules fighting
     * over the slot made a constant clatter. Swaps are limited to one per second
     * unless {@code urgent} (a totem at low health).
     */
    public boolean offhand(Predicate<ItemStack> test, boolean urgent) {
        if (test.test(off())) return true;
        if (offhandCooldown > 0 && !urgent) return false;
        int from = anywhere(test);
        if (from < 0) return false;
        ItemStack moving = inv().getItem(from);
        inv().setItem(from, off());
        p.setItemSlot(EquipmentSlot.OFFHAND, moving);
        offhandCooldown = 20;
        return true;
    }

    public ItemStack armor(EquipmentSlot slot) {
        return p.getItemBySlot(slot);
    }

    public void wear(EquipmentSlot slot, ItemStack stack) {
        p.setItemSlot(slot, stack);
    }

    /** Puts a stack into storage (not the hotbar), dropping it if full. */
    public void stash(ItemStack stack) {
        if (stack.isEmpty()) return;
        for (int i = 35; i >= 9; i--) {
            if (inv().getItem(i).isEmpty()) {
                inv().setItem(i, stack);
                return;
            }
        }
        if (!inv().add(stack)) p.drop(stack, false);
    }

    private static float clamp(float v) {
        return Math.max(-1f, Math.min(1f, v));
    }
}
