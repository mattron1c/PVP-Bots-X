package org.altarsmp.pbx.ai.combat;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The elytra mace dive-bomb, ported from the plugin's MaceDiver with its timing
 * intact. Climb on rockets to ~22 blocks over the target and a little off to
 * the side, nose down, lead the target, and a few blocks out swap the elytra
 * back to the chestplate - ending the glide so the smash is allowed and the bot
 * lands armoured. Rockets live in the off hand so the mace's charge is never
 * wiped mid-flight. Also flies the low-health escape.
 */
public final class ElytraDive {

    private static final double DIVE_HEIGHT = 22.0;
    private static final double DIVE_OFFSET = 8.0;
    private static final double MIN_DIVE_HEIGHT = 9.0;
    private static final int DIVE_COOLDOWN = 70;
    private static final double MAX_ENGAGE = 64.0;
    private static final int TAKEOFF_SPACING = 22;
    private static final Map<UUID, Long> LAST_TAKEOFF = new HashMap<>();

    private enum Phase { GROUND, TAKEOFF, CLIMB, DIVE, STRIKE, REBOUND, REDEPLOY, ESCAPE, LANDING }

    private boolean windTakeoff;
    private boolean windUsed;

    private Phase phase = Phase.GROUND;
    private boolean escaping;
    private int timer;
    private int cooldown;
    private int boostTimer;
    private int boosts;
    private ItemStack stashedChest = ItemStack.EMPTY;
    private double closest;
    private int receding;
    private boolean stunFollowUp;
    private boolean escapeUsed;

    public boolean airborne() {
        return phase != Phase.GROUND;
    }

    public void newRetreat() {
        escapeUsed = false;
    }

    public boolean capable(Ctx c) {
        return c.has(Style.ELYTRA_DIVE) && c.body.has(Gear.MACE) && hasElytra(c) && c.body.has(Gear.ROCKET);
    }

    public boolean tick(Ctx c, Mace mace, boolean escape, boolean busy) {
        if (cooldown > 0) cooldown--;
        if (boostTimer > 0) boostTimer--;
        var self = c.self();
        switch (phase) {
            case GROUND -> {
                if (busy || !self.onGround() || !capable(c)) return false;
                if (escape) {
                    if (escapeUsed || !openSky(c, self)) return false;
                    escapeUsed = true;
                    startTakeoff(c, true);
                    return true;
                }
                Long last = LAST_TAKEOFF.get(c.target.getUUID());
                if (last != null && c.tick - last < TAKEOFF_SPACING && c.tick >= last) return false;
                boolean worth = cooldown == 0 && c.dist <= MAX_ENGAGE && c.dist >= 5
                        && openSky(c, self) && openSky(c, c.target);
                if (!worth) return false;
                startTakeoff(c, false);
                LAST_TAKEOFF.put(c.target.getUUID(), c.tick);
                if (LAST_TAKEOFF.size() > 256) LAST_TAKEOFF.values().removeIf(t -> c.tick - t > 200);
                return true;
            }
            case TAKEOFF -> {
                if (--timer <= 0) {
                    land(c, DIVE_COOLDOWN / 2);
                    return false;
                }
                Vec3 from = self.position();
                Vec3 heading = flat(escaping ? from.subtract(c.target.position()) : c.target.position().subtract(from));
                c.aim.at(c.body, from.add(heading.scale(4)).add(0, 7, 0), c.d);
                if (self.onGround()) {
                    c.body.jump();
                    return true;
                }
                if (windTakeoff && !windUsed) {
                    // Wind charge under our feet first: the burst throws us 6-8 blocks up for free,
                    // and the elytra opens on the way - one rocket saved, and a much faster takeoff.
                    windUsed = true;
                    if (c.body.equip(Gear.WIND_CHARGE)) {
                        c.body.look(c.body.yaw(), 90f);
                        c.body.use(InteractionHand.MAIN_HAND);
                        timer = 18;
                        return true;
                    }
                }
                if (windUsed && self.getDeltaMovement().y > 0.55 && timer > 4) return true;   // still being thrown up
                c.body.equip(Gear.MACE);
                if (!self.isFallFlying()) self.tryToStartFallFlying();
                if (self.isFallFlying()) {
                    boost(c);
                    phase = escaping ? Phase.ESCAPE : Phase.CLIMB;
                    timer = escaping ? 20 : 110;
                }
                return true;
            }
            case CLIMB -> {
                if (!self.isFallFlying()) {
                    land(c, DIVE_COOLDOWN / 2);
                    return false;
                }
                timer--;
                Vec3 goal = waypoint(c);
                double height = self.getY() - c.target.getY();
                double flatTo = flatDist(self.position(), c.target.position());
                double aimY = self.getY() < goal.y - 2 ? Math.max(goal.y, self.getY() + 6) : goal.y;
                c.aim.at(c.body, new Vec3(goal.x, aimY, goal.z), c.d);
                if (boostTimer == 0 && (self.getY() < goal.y - 3 || flatDist(self.position(), goal) > 24)) boost(c);
                boolean high = height >= DIVE_HEIGHT - 4 && flatTo <= DIVE_OFFSET + 10;
                if (high || (timer <= 0 && height >= MIN_DIVE_HEIGHT)) {
                    phase = Phase.DIVE;
                    timer = 90;
                    closest = Double.MAX_VALUE;
                    receding = 0;
                } else if (timer <= 0) {
                    land(c, DIVE_COOLDOWN / 2);
                }
                return true;
            }
            case DIVE -> {
                if (--timer <= 0) {
                    land(c, DIVE_COOLDOWN / 2);
                    return false;
                }
                c.body.equip(mace.pickMace(c));
                double speed = self.getDeltaMovement().length();
                double lead = Math.min(12.0, c.dist / Math.max(speed, 0.6));
                Vec3 aimPoint = c.target.position().add(c.target.getKnownMovement().scale(lead))
                        .add(0, c.target.getBbHeight() * 0.5, 0);
                c.aim.at(c.body, aimPoint, c.d);
                if (boostTimer == 0 && flatDist(self.position(), c.target.position()) > 26) boost(c);
                if (c.dist < closest - 0.05) {
                    closest = c.dist;
                    receding = 0;
                } else if (closest < 12 && ++receding >= 4 && c.dist > closest + 5) {
                    if (self.getY() - c.target.getY() > MIN_DIVE_HEIGHT) {
                        phase = Phase.CLIMB;
                        timer = 55;
                    } else {
                        land(c, DIVE_COOLDOWN / 2);
                        return false;
                    }
                }
                double swapAt = 3.5 + speed * 3.0;
                boolean below = self.getY() < c.target.getY() + 1.5;
                if (c.dist <= swapAt || below || !self.isFallFlying()) {
                    unequipElytra(c);
                    phase = Phase.STRIKE;
                    timer = 30;
                }
                return true;
            }
            case STRIKE, REBOUND -> {
                if (--timer <= 0) {
                    land(c, DIVE_COOLDOWN);
                    return false;
                }
                c.aim.at(c.body, c.target, c.d);
                c.body.forward(1f);
                c.body.sprint(false);
                double speed = self.getDeltaMovement().length();
                double reach = c.reach() + Math.min(1.2, speed * 0.4);
                if (stunFollowUp) {
                    stunFollowUp = false;
                    c.body.equip(mace.pickMace(c));
                    if (c.boxDistance() <= reach + 0.8) hit(c);
                    afterHit(c);
                    return true;
                }
                boolean falling = self.getDeltaMovement().y < 0;
                if (phase == Phase.REBOUND && !falling) return true;
                if (c.boxDistance() <= reach && falling) {
                    if (c.target.isBlocking() && c.body.has(Gear.AXE) && c.has(Style.MACE_STUN_SLAM)) {
                        c.body.equip(Gear.AXE);
                        hit(c);
                        stunFollowUp = true;
                        return true;
                    }
                    c.body.equip(mace.pickMace(c));
                    hit(c);
                    afterHit(c);
                    return true;
                }
                if (self.onGround()) {
                    land(c, phase == Phase.STRIKE ? DIVE_COOLDOWN / 2 : DIVE_COOLDOWN);
                    return false;
                }
                return true;
            }
            case REDEPLOY -> {
                if (--timer <= 0 || !wearElytra(c)) {
                    land(c, DIVE_COOLDOWN);
                    return false;
                }
                c.body.equip(mace.pickMace(c));
                Vec3 from = self.position();
                c.aim.at(c.body, from.add(flat(from.subtract(c.target.position())).scale(4)).add(0, 8, 0), c.d);
                if (self.onGround()) {
                    c.body.jump();
                    return true;
                }
                if (!self.isFallFlying()) self.tryToStartFallFlying();
                if (self.isFallFlying()) {
                    boost(c);
                    phase = Phase.CLIMB;
                    timer = 90;
                    c.brain.note("re-dive");
                }
                return true;
            }
            case ESCAPE -> {
                if (!self.isFallFlying()) {
                    land(c, DIVE_COOLDOWN);
                    return false;
                }
                Vec3 from = self.position();
                Vec3 away = flat(from.subtract(c.target.position()));
                double climb = --timer > 10 ? 5 : -4;
                c.aim.at(c.body, from.add(away.scale(12)).add(0, climb, 0), c.d);
                if (boostTimer == 0 && boosts < 1) boost(c);
                if (timer <= 0) {
                    phase = Phase.LANDING;
                    timer = 80;
                }
                return true;
            }
            case LANDING -> {
                Vec3 from = self.position();
                Vec3 away = flat(from.subtract(c.target.position()));
                c.aim.at(c.body, from.add(away.scale(10)).add(0, -6, 0), c.d);
                if (--timer <= 0 || !self.isFallFlying() || self.onGround() || nearGround(c)) {
                    land(c, DIVE_COOLDOWN);
                    return false;
                }
                return true;
            }
        }
        return false;
    }

    private void startTakeoff(Ctx c, boolean escape) {
        if (!wearElytra(c)) return;
        // A totem stays in the off hand (rockets go from the hotbar); no totem, rockets live there.
        if (!Gear.TOTEM.test(c.body.off())) c.body.offhand(Gear.ROCKET, true);
        c.body.equip(Gear.MACE);
        c.body.stopUsing();
        c.body.jump();
        escaping = escape;
        boosts = 0;
        windUsed = false;
        windTakeoff = c.body.has(Gear.WIND_CHARGE) && c.d.combo >= 0.55f && Gear.launchesWell(c.self())
                && !c.self().getCooldowns().isOnCooldown(new ItemStack(Items.WIND_CHARGE));
        stunFollowUp = false;
        phase = Phase.TAKEOFF;
        timer = 14;
    }

    private void afterHit(Ctx c) {
        if (c.self().getDeltaMovement().y > 0.3) {
            phase = Phase.REBOUND;
            timer = 50;
        } else if (c.has(Style.REDIVE) && c.target.isAlive() && c.body.count(Items.FIREWORK_ROCKET) >= 2
                && hasElytra(c) && openSky(c, c.self()) && c.chance(0.35f + c.d.combo * 0.55f)) {
            // Straight back up: elytra on before we touch the ground, rocket, climb, dive again.
            phase = Phase.REDEPLOY;
            timer = 12;
        } else {
            land(c, DIVE_COOLDOWN);
        }
    }

    private void hit(Ctx c) {
        float before = c.target.getHealth();
        c.body.attack(c.target);
        c.bot.stats.hits++;
        if (Gear.MACE.test(c.body.main())) {
            c.bot.stats.smashes++;
            float dealt = before - c.target.getHealth();
            if (dealt > c.bot.stats.bestSmash) c.bot.stats.bestSmash = dealt;
            c.bot.stats.dives++;
            c.brain.note("dive smash dmg=" + String.format("%.1f", dealt));
        }
    }

    private void boost(Ctx c) {
        if (!c.self().isFallFlying()) return;
        if (Gear.TOTEM.test(c.body.off())) {
            // Hotbar rocket: flick to it, fire, straight back to the mace - the totem never leaves.
            int back = c.body.selected();
            if (c.body.equip(Gear.ROCKET) && c.body.use(InteractionHand.MAIN_HAND)) {
                boostTimer = 16;
                boosts++;
            }
            if (back >= 0 && back < 9 && Gear.MACE.test(c.body.inv().getItem(back))) c.body.select(back);
            else c.body.equip(Gear.MACE);
            return;
        }
        if (!Gear.ROCKET.test(c.body.off())) c.body.offhand(Gear.ROCKET, true);
        if (Gear.ROCKET.test(c.body.off()) && c.body.use(InteractionHand.OFF_HAND)) {
            boostTimer = 16;
            boosts++;
        }
    }

    private void land(Ctx c, int cd) {
        unequipElytra(c);
        phase = Phase.GROUND;
        escaping = false;
        stunFollowUp = false;
        cooldown = Math.max(cooldown, cd);
    }

    public void abort(Ctx c) {
        if (phase != Phase.GROUND) land(c, DIVE_COOLDOWN / 2);
    }

    public void reset() {
        phase = Phase.GROUND;
        escaping = false;
        stunFollowUp = false;
        stashedChest = ItemStack.EMPTY;
    }

    private Vec3 waypoint(Ctx c) {
        Vec3 base = c.target.position();
        Vec3 out = flat(c.self().position().subtract(base));
        if (c.has(Style.BACKSTAB)) {
            // Come down from behind them - out of their view, so the dive lands before they can
            // turn, shield or pearl. Blend toward our own side so the climb stays short.
            Vec3 behind = flat(c.target.getLookAngle().scale(-1));
            out = flat(behind.scale(0.75).add(out.scale(0.25)));
        }
        double ceiling = c.level().getMaxY() - 6;
        double y = Math.min(base.y + DIVE_HEIGHT, ceiling);
        return new Vec3(base.x + out.x * DIVE_OFFSET, y, base.z + out.z * DIVE_OFFSET);
    }

    // --- inventory -----------------------------------------------------------------

    private static boolean hasElytra(Ctx c) {
        return Gear.ELYTRA.test(c.body.armor(EquipmentSlot.CHEST)) || c.body.anywhere(Gear.ELYTRA) >= 0;
    }

    private boolean wearElytra(Ctx c) {
        ItemStack chest = c.body.armor(EquipmentSlot.CHEST);
        if (Gear.ELYTRA.test(chest)) return true;
        int slot = c.body.anywhere(Gear.ELYTRA);
        if (slot < 0) return false;
        ItemStack elytra = c.body.inv().getItem(slot);
        c.body.inv().setItem(slot, ItemStack.EMPTY);
        stashedChest = chest.copy();
        c.body.wear(EquipmentSlot.CHEST, elytra);
        return true;
    }

    /** Chestplate back on, elytra back into storage (never the hotbar). */
    private void unequipElytra(Ctx c) {
        ItemStack worn = c.body.armor(EquipmentSlot.CHEST);
        if (!Gear.ELYTRA.test(worn)) return;
        ItemStack chest = stashedChest;
        if (chest.isEmpty()) {
            int slot = c.body.anywhere(Gear.CHESTPLATE);
            if (slot < 0) return;
            chest = c.body.inv().getItem(slot);
            c.body.inv().setItem(slot, ItemStack.EMPTY);
        }
        c.body.wear(EquipmentSlot.CHEST, chest);
        stashedChest = ItemStack.EMPTY;
        c.body.stash(worn);
    }

    // --- geometry ----------------------------------------------------------------------

    static boolean openSky(Ctx c, net.minecraft.world.entity.Entity e) {
        int top = c.level().getHeight(Heightmap.Types.MOTION_BLOCKING, e.getBlockX(), e.getBlockZ());
        return top <= e.getBlockY() + (e.onGround() ? 0 : 1) || top < e.getY() - 0.5;
    }

    private static boolean nearGround(Ctx c) {
        var pos = c.self().blockPosition();
        for (int d = 1; d <= 3; d++) {
            var at = pos.below(d);
            if (!c.level().getBlockState(at).getCollisionShape(c.level(), at).isEmpty()) return true;
        }
        return false;
    }

    private static Vec3 flat(Vec3 v) {
        Vec3 f = new Vec3(v.x, 0, v.z);
        return f.lengthSqr() < 1.0E-4 ? new Vec3(1, 0, 0) : f.normalize();
    }

    private static double flatDist(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }
}
