package org.altarsmp.pbx.ai.combat;

import net.minecraft.world.InteractionHand;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

/**
 * 1.21.11 spears. Close in, jabs come from {@link Melee} (the STAB action path).
 * From mid range the bot charges: hold "use" with the spear, sprint straight at
 * the target and let vanilla's kinetic weapon logic apply damage from our real
 * speed - {@code BotPlayer.getKnownMovement} reports the true step for exactly
 * this reason. Releases on contact, on timeout, or if the target sidesteps.
 */
public final class Spear {

    private boolean charging;
    private int timer;
    private int cooldown;
    private int lungeCooldown;

    public void reset(Ctx c) {
        if (charging && c != null) c.body.stopUsing();
        charging = false;
        timer = 0;
    }

    public boolean charging() {
        return charging;
    }

    public boolean tick(Ctx c) {
        if (cooldown > 0) cooldown--;
        if (lungeCooldown > 0) lungeCooldown--;
        if (!charging && lunge(c)) return true;
        if (!c.has(Style.SPEAR_CHARGE)) return false;
        if (!charging) {
            boolean start = cooldown == 0 && c.dist >= 4.5 && c.dist <= 14 && Math.abs(c.dy) < 2.5
                    && c.self().onGround() && c.body.has(Gear.SPEAR) && c.self().hasLineOfSight(c.target)
                    && (c.has(Style.FAVOR_SPEAR) || !c.body.has(Gear.SWORD) || c.chance(0.02f));
            if (!start || !c.body.equip(Gear.SPEAR)) return false;
            c.body.use(InteractionHand.MAIN_HAND);
            charging = c.body.using();
            timer = 50;
            return charging;
        }
        c.aim.at(c.body, c.target, c.d);
        var to = c.target.position().add(c.target.getKnownMovement().scale(3)).subtract(c.self().position());
        c.body.moveToward(to.x, to.z, 1f);
        c.body.sprint(true);
        boolean contact = c.dist < 1.6;
        boolean lost = c.dist > 18 || !Gear.SPEAR.test(c.body.main());
        if (--timer <= 0 || contact || lost || !c.body.using()) {
            c.body.release();
            charging = false;
            cooldown = c.ticksScaled(50);
            c.bot.stats.hits += contact ? 1 : 0;
            return false;
        }
        return true;
    }

    /**
     * Lunge: a jab with a Lunge spear throws us forward along our look, so from
     * range the bot aims flat at the target and jabs at the air to dash in. With
     * a charged item held since last tick the jab works the same tick we flick
     * to the spear (the jab reads last tick's cooldown), so no waiting on the
     * spear's own cooldown either. The lunge costs hunger, so not when starving.
     */
    private boolean lunge(Ctx c) {
        if (!c.has(Style.SPEAR_LUNGE) || lungeCooldown > 0 || c.target == null) return false;
        var self = c.self();
        if (c.dist < 4.8 || c.dist > 11 || Math.abs(c.dy) > 1.5 || !self.onGround() || self.isInWater()
                || self.getFoodData().getFoodLevel() <= 6 || !self.hasLineOfSight(c.target)) return false;
        int slot = -1;
        int best = 0;
        for (int i = 0; i < 9; i++) {
            var s = c.body.inv().getItem(i);
            int lvl = Gear.SPEAR.test(s) ? Gear.lunge(c.level(), s) : 0;
            if (lvl > best) {
                best = lvl;
                slot = i;
            }
        }
        if (slot < 0 || !c.body.heldSinceLastTick() || c.body.charge() < 0.9f || !c.chance(0.3f + c.d.combo * 0.5f)) return false;
        float[] want = c.body.rotationTo(c.target.getEyePosition().add(c.target.getKnownMovement().scale(4)));
        c.body.look(want[0], net.minecraft.util.Mth.clamp(want[1], -12f, 4f));
        int back = c.body.selected();
        c.body.select(slot);
        if (!c.body.stab()) {
            c.body.select(back);
            lungeCooldown = 10;
            return false;
        }
        c.body.moveToward(c.target.getX() - self.getX(), c.target.getZ() - self.getZ(), 1f);
        c.body.sprint(true);
        lungeCooldown = c.ticksScaled(35);
        c.brain.note("spear lunge (" + String.format("%.1f", c.dist) + " blocks)");
        return true;
    }
}
