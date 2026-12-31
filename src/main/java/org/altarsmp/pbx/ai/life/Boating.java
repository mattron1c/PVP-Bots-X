package org.altarsmp.pbx.ai.life;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Build;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.bot.Style;

import java.util.function.Predicate;

/**
 * The ocean chase. A target who swims or boats away gets away from anyone on
 * foot - so the bot does what a player does: if it has no boat it goes and
 * chops the nearest tree, puts down a crafting table and makes one; then it
 * drops the boat on the water, gets in, paddles after them and fights from
 * the boat. Back on land it hops out and breaks the boat to take it along.
 *
 * Steering: a boat with a player in it is normally moved by that player's
 * client. Our bot has no client, so the server simulates the boat and the bot
 * paddles it the way the client's controls do - turn, and push forward.
 */
public final class Boating {

    private static final Predicate<net.minecraft.world.item.ItemStack> BOAT = s -> s.is(ItemTags.BOATS);

    private enum Phase { NONE, GET, LAUNCH, RIDE, LEAVE }

    private Phase phase = Phase.NONE;
    private int waterTicks;
    private double lastFlat = -1;
    private int stuckGain;
    private int timer;
    private int offWater;
    private AbstractBoat boat;

    public void reset() {
        phase = Phase.NONE;
        waterTicks = 0;
        lastFlat = -1;
        boat = null;
    }

    public boolean riding(Ctx c) {
        return c.self().getVehicle() instanceof AbstractBoat;
    }

    private static boolean onWater(net.minecraft.world.entity.LivingEntity e) {
        return e.isInWater() || e.getVehicle() instanceof AbstractBoat
                || e.level().getFluidState(e.blockPosition().below()).is(FluidTags.WATER) && !e.onGround();
    }

    /**
     * @return true if the boat chase owns this tick. While riding, Brain still
     *         aims and swings (fighting from the boat).
     */
    public boolean tick(Ctx c, Life life) {
        if (!c.has(Style.BOAT_CHASE) || c.target == null) {
            if (riding(c)) return leave(c);
            phase = Phase.NONE;
            return false;
        }
        boolean theyAreOut = onWater(c.target);
        if (phase == Phase.NONE) {
            if (!theyAreOut || c.flat < 6) {
                waterTicks = 0;
                lastFlat = c.flat;
                return false;
            }
            // Can't catch up: they're in a boat, or swimming away while we don't gain on them.
            boolean gaining = lastFlat >= 0 && c.flat < lastFlat - 0.05;
            lastFlat = c.flat;
            boolean boating = c.target.getVehicle() instanceof AbstractBoat;
            waterTicks += boating ? 3 : gaining ? 0 : 1;
            if (waterTicks < 40) return false;
            waterTicks = 0;
            phase = c.body.has(BOAT) ? Phase.LAUNCH : Phase.GET;
            timer = 20 * 60;
            c.brain.note(phase == Phase.GET ? "they took to the water - getting a boat" : "boat out");
        }
        if (--timer <= 0 && phase != Phase.RIDE) {
            life.drop("boat");
            phase = Phase.NONE;
            return false;
        }
        switch (phase) {
            case GET -> {
                if (c.body.has(BOAT)) {
                    life.drop("boat");
                    phase = Phase.LAUNCH;
                    return true;
                }
                if (!theyAreOut && ++offWater > 60) {
                    life.drop("boat");
                    phase = Phase.NONE;
                    return false;
                }
                life.want("boat", "to chase them on the water");
                if (!life.wants("boat") && !c.body.has(BOAT)) {
                    phase = Phase.NONE;      // couldn't make one
                    return false;
                }
                return life.work(c);
            }
            case LAUNCH -> {
                return launch(c);
            }
            case RIDE -> {
                return ride(c);
            }
            case LEAVE -> {
                return leave(c);
            }
            default -> {
                return false;
            }
        }
    }

    /** Find water within reach (towards them if we can), drop the boat on it and get in. */
    private boolean launch(Ctx c) {
        if (riding(c)) {
            phase = Phase.RIDE;
            return true;
        }
        var lvl = c.level();
        // Get in a boat already floating next to us (the one we just placed).
        for (AbstractBoat b : lvl.getEntitiesOfClass(AbstractBoat.class, c.self().getBoundingBox().inflate(3.5))) {
            if (b.getPassengers().isEmpty() && b.isAlive()) {
                c.aim.snap(c.body, b.position());
                c.body.interact(b, InteractionHand.MAIN_HAND);
                if (riding(c)) {
                    boat = b;
                    phase = Phase.RIDE;
                    offWater = 0;
                    c.brain.note("in the boat");
                }
                return true;
            }
        }
        if (!c.body.has(BOAT)) {
            phase = Phase.GET;
            return true;
        }
        BlockPos water = waterSpot(c);
        if (water == null) {
            // Walk to the water's edge on their side.
            c.nav.moveTo(c.body, c.target.position(), true, true);
            return true;
        }
        c.body.stop();
        c.body.equip(BOAT);
        c.aim.snap(c.body, new Vec3(water.getX() + 0.5, water.getY() + 0.9, water.getZ() + 0.5));
        c.body.use(InteractionHand.MAIN_HAND);
        return true;
    }

    /** A water surface block within reach, preferring the side the target is on. */
    private static BlockPos waterSpot(Ctx c) {
        var lvl = c.level();
        BlockPos at = c.self().blockPosition();
        Vec3 eye = c.self().getEyePosition();
        Vec3 toThem = c.target.position().subtract(c.self().position()).normalize();
        BlockPos best = null;
        double bestScore = -Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(at.offset(-4, -2, -4), at.offset(4, 1, 4))) {
            if (!lvl.getFluidState(pos).is(FluidTags.WATER) || !lvl.getBlockState(pos.above()).isAir()) continue;
            Vec3 top = new Vec3(pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5);
            double d = eye.distanceTo(top);
            if (d > Build.REACH - 0.3 || d < 1.2) continue;
            double score = top.subtract(c.self().position()).normalize().dot(toThem) * 2 - d * 0.3;
            if (score > bestScore) {
                bestScore = score;
                best = pos.immutable();
            }
        }
        return best;
    }

    /**
     * Paddle after them. Turn the boat toward them (or where they are heading)
     * and push forward, as holding W and A/D does. @return true (owns movement)
     */
    private boolean ride(Ctx c) {
        if (!(c.self().getVehicle() instanceof AbstractBoat b)) {
            phase = Phase.NONE;
            return false;
        }
        boat = b;
        if (!onWater(c.target)) {
            if (++offWater > 30 || c.flat < 2.5) return leave(c);
        } else {
            offWater = 0;
        }
        Vec3 goal = c.target.position().add(c.target.getKnownMovement().scale(Math.min(10, c.flat / 2)));
        double dx = goal.x - b.getX(), dz = goal.z - b.getZ();
        float want = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f;
        float diff = Mth.wrapDegrees(want - b.getYRot());
        float turn = Mth.clamp(diff, -6f, 6f);
        b.setYRot(b.getYRot() + turn);
        b.yRotO = b.getYRot();
        boolean push = Math.abs(diff) < 70 && c.flat > 1.6;
        if (push) {
            float yaw = b.getYRot() * Mth.DEG_TO_RAD;
            b.setDeltaMovement(b.getDeltaMovement().add(Mth.sin(-yaw) * 0.04, 0, Mth.cos(yaw) * 0.04));
        }
        b.setPaddleState(push || turn < -1, push || turn > 1);
        c.body.stop();
        return true;
    }

    /** Back on land: hop out and break the boat to take it with us. */
    private boolean leave(Ctx c) {
        if (riding(c)) {
            AbstractBoat b = (AbstractBoat) c.self().getVehicle();
            c.self().stopRiding();
            boat = b;
            phase = Phase.LEAVE;
            timer = 40;
            return true;
        }
        if (phase != Phase.LEAVE) return false;
        if (boat != null && boat.isAlive() && boat.getPassengers().isEmpty()
                && c.self().distanceTo(boat) < 4 && --timer > 0) {
            c.aim.snap(c.body, boat.position().add(0, 0.3, 0));
            if (c.body.charge() > 0.9f) c.body.attack(boat);
            return true;
        }
        boat = null;
        phase = Phase.NONE;
        return false;
    }
}
