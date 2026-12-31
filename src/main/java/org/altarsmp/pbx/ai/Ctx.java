package org.altarsmp.pbx.ai;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Difficulty;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.core.BotPlayer;

import java.util.concurrent.ThreadLocalRandom;

/** Per-tick view of the fight, handed to every combat module. */
public final class Ctx {
    public final Bot bot;
    public final Body body;
    public final Aim aim;
    public final Nav nav;
    public final Brain brain;
    public final Build build;

    public LivingEntity target;
    public double dist;
    public double flat;
    public double dy;
    public Difficulty d;
    public long tick;

    Ctx(Bot bot, Body body, Aim aim, Nav nav, Brain brain, Build build) {
        this.build = build;
        this.bot = bot;
        this.body = body;
        this.aim = aim;
        this.nav = nav;
        this.brain = brain;
    }

    void update(LivingEntity target, long tick) {
        this.target = target;
        this.d = bot.difficulty;
        this.tick = tick;
        if (target != null) {
            Vec3 a = self().position(), b = target.position();
            dist = a.distanceTo(b);
            flat = Math.hypot(a.x - b.x, a.z - b.z);
            dy = b.y - a.y;
        }
    }

    public BotPlayer self() {
        return body.p();
    }

    public ServerLevel level() {
        return (ServerLevel) self().level();
    }

    public boolean has(Style s) {
        return bot.has(s);
    }

    public boolean chance(float p) {
        return ThreadLocalRandom.current().nextFloat() < p;
    }

    public float hp() {
        return self().getHealth() + self().getAbsorptionAmount();
    }

    public boolean targetIsPlayer() {
        return target instanceof Player;
    }

    /**
     * Melee reach measured eye-to-hitbox (how vanilla measures it), honouring the
     * held weapon's attack_range component - spears reach further.
     */
    public double reach() {
        return reachWith(self().getMainHandItem());
    }

    /** Reach this bot would have with the given item in hand (spears reach further). */
    public double reachWith(net.minecraft.world.item.ItemStack stack) {
        var range = stack.get(net.minecraft.core.component.DataComponents.ATTACK_RANGE);
        double vanilla = range != null ? range.maxRange() : 3.0;
        double configured = bot.attackRange + (range != null ? Math.max(0, range.maxRange() - 3.0) : 0);
        return Math.min(vanilla, configured) - 0.05;
    }

    /** Closest distance an item still hits at (spear jabs whiff on point-blank targets). */
    public double minReachWith(net.minecraft.world.item.ItemStack stack) {
        var range = stack.get(net.minecraft.core.component.DataComponents.ATTACK_RANGE);
        return range == null ? 0 : range.minRange() + 0.05;
    }

    public boolean inReach() {
        return boxDistance() <= reach();
    }

    /** Distance from our eyes to the closest point of the target's box. */
    public double boxDistance() {
        Vec3 eye = self().getEyePosition();
        var box = target.getBoundingBox();
        double x = Math.max(box.minX - eye.x, Math.max(0, eye.x - box.maxX));
        double y = Math.max(box.minY - eye.y, Math.max(0, eye.y - box.maxY));
        double z = Math.max(box.minZ - eye.z, Math.max(0, eye.z - box.maxZ));
        return Math.sqrt(x * x + y * y + z * z);
    }

    public int ticksScaled(int base) {
        return Math.max(1, Math.round(base * d.utilityCooldown));
    }
}
