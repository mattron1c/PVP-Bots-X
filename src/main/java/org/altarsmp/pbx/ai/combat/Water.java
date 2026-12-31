package org.altarsmp.pbx.ai.combat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Build;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

/**
 * Water-bucket web play from Diamond SMP. Flowing water breaks cobwebs (a web
 * has no collision, so fluid spreads into it and destroys it).
 * <ul>
 *   <li><b>Bubble break</b>: the enemy is sitting in a web bubble - pour water
 *       on the floor beside their feet web, the flow washes it out, and their
 *       feet are open to hits under the head web.</li>
 *   <li><b>Self wash</b>: our feet are webbed - pour straight down; the water
 *       lands above the web and flows down through it.</li>
 *   <li><b>Bucket drain</b>: they put water down to clear a web - take it with
 *       our empty bucket before it does its job (and they lose the bucket).</li>
 *   <li>Our own water always comes back up once it has done its work.</li>
 * </ul>
 */
public final class Water {

    private BlockPos placed;
    private int scoopTimer;
    private int cooldown;
    private int drainScan;
    private int drainCooldown;

    public void timers() {
        if (cooldown > 0) cooldown--;
        if (drainScan > 0) drainScan--;
        if (drainCooldown > 0) drainCooldown--;
    }

    public void reset() {
        placed = null;
    }

    private static boolean usable(Ctx c) {
        return c.has(Style.COBWEB) && c.level().dimension() != Level.NETHER;
    }

    private static boolean source(Ctx c, BlockPos pos) {
        return c.level().getBlockState(pos).is(Blocks.WATER) && c.level().getFluidState(pos).isSource();
    }

    /** Scoops our own water back up when it has done its job. @return true if it used the hands */
    public boolean tick(Ctx c) {
        if (placed == null || --scoopTimer > 0) return false;
        BlockPos at = placed;
        if (!source(c, at)) {
            placed = null;
            return false;
        }
        // Still standing in it (self wash): wait until we have stepped out, for a while.
        if (c.self().blockPosition().equals(at) || c.self().blockPosition().above().equals(at)) {
            if (scoopTimer > -60) return false;
        }
        placed = null;
        Vec3 centre = Vec3.atCenterOf(at);
        if (c.self().getEyePosition().distanceTo(centre) > Build.REACH || !c.body.equip(Gear.EMPTY_BUCKET)) return false;
        c.aim.snap(c.body, centre);
        c.body.use(InteractionHand.MAIN_HAND);
        return true;
    }

    /**
     * Our feet are in a web (head clear): pour straight down. The bucket's ray
     * stops on the top of the web, so the water goes in the block above it and
     * flows down through the web, breaking it.
     */
    public boolean washSelf(Ctx c, BlockPos web) {
        if (!usable(c) || cooldown > 0 || placed != null || !c.body.has(Gear.WATER_BUCKET)) return false;
        var self = c.self();
        BlockPos feet = self.blockPosition();
        if (!web.equals(feet) || !c.level().getBlockState(feet.above()).isAir()) return false;
        if (!c.body.equip(Gear.WATER_BUCKET)) return false;
        c.body.look(c.body.yaw(), 90f);
        if (!c.body.use(InteractionHand.MAIN_HAND)) return false;
        placed = feet.above();
        scoopTimer = 12;
        cooldown = c.ticksScaled(60);
        c.brain.note("washed out a web with water");
        return true;
    }

    /**
     * Bubble break: both of the target's blocks are webbed. Water on the floor
     * beside their feet web washes it away; Melee then crouches and hits their
     * feet under the head web that is left.
     */
    public boolean breakBubble(Ctx c) {
        if (!usable(c) || cooldown > 0 || placed != null || c.target == null || c.dist > 4.8) return false;
        if (!c.body.has(Gear.WATER_BUCKET) || !c.chance(0.25f + c.d.combo * 0.5f)) return false;
        var lvl = c.level();
        BlockPos feet = c.target.blockPosition();
        if (!lvl.getBlockState(feet).is(Blocks.COBWEB) || !lvl.getBlockState(feet.above()).is(Blocks.COBWEB)) return false;
        if (c.build.ownWebs.contains(feet)) return false;
        Vec3 eye = c.self().getEyePosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos side = feet.relative(d);
            if (!lvl.getBlockState(side).isAir() || !Nav.solid(lvl, side.below())) continue;
            Vec3 floor = Vec3.atBottomCenterOf(side);
            double dist = eye.distanceTo(floor);
            if (dist > Build.REACH - 0.2 || dist >= bestD || !clearTo(c, floor, side.below())) continue;
            best = side;
            bestD = dist;
        }
        if (best == null || !c.body.equip(Gear.WATER_BUCKET)) return false;
        c.aim.snap(c.body, Vec3.atBottomCenterOf(best));
        if (!c.body.use(InteractionHand.MAIN_HAND)) return false;
        placed = best;
        scoopTimer = 30;
        cooldown = c.ticksScaled(80);
        c.brain.note("watered out " + c.target.getName().getString() + "'s web bubble");
        return true;
    }

    /**
     * Bucket drain: a water source right by them or by a web, that isn't ours -
     * steal it with an empty bucket.
     */
    public boolean drain(Ctx c) {
        if (!usable(c) || drainCooldown > 0 || drainScan > 0 || c.target == null || c.dist > 6) return false;
        if (!c.body.has(Gear.EMPTY_BUCKET)) return false;
        drainScan = 4;
        var lvl = c.level();
        BlockPos tp = c.target.blockPosition();
        Vec3 eye = c.self().getEyePosition();
        for (BlockPos pos : BlockPos.betweenClosed(tp.offset(-2, -1, -2), tp.offset(2, 1, 2))) {
            if (pos.equals(placed) || !source(c, pos)) continue;
            BlockPos at = pos.immutable();
            boolean matters = at.closerThan(tp, 1.5) || nearWeb(c, at);
            if (!matters) continue;
            Vec3 centre = Vec3.atCenterOf(at);
            if (eye.distanceTo(centre) > Build.REACH || !c.body.equip(Gear.EMPTY_BUCKET)) continue;
            c.aim.snap(c.body, centre);
            if (c.body.use(InteractionHand.MAIN_HAND)) {
                drainCooldown = c.ticksScaled(30);
                c.brain.note("bucket-drained their water");
                return true;
            }
            return false;
        }
        return false;
    }

    private static boolean nearWeb(Ctx c, BlockPos at) {
        for (Direction d : Direction.values()) {
            if (c.level().getBlockState(at.relative(d)).is(Blocks.COBWEB)) return true;
        }
        return false;
    }

    /** Nothing but the floor block between our eyes and a point on its top face. */
    private static boolean clearTo(Ctx c, Vec3 point, BlockPos floor) {
        Vec3 eye = c.self().getEyePosition();
        BlockHitResult hit = c.level().clip(new ClipContext(eye, point.add(0, 0.02, 0).add(point.subtract(eye).normalize().scale(0.05)),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, c.self()));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(floor);
    }
}
