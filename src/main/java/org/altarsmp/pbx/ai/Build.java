package org.altarsmp.pbx.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.altarsmp.pbx.core.BotPlayer;
import org.altarsmp.pbx.util.Gear;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Placing and breaking blocks the way a player has to: within reach, against a
 * face the bot can actually see, looking at the spot it clicks. Also answers
 * "is a block in the way of this hit?" - a player's crosshair stops on a
 * cobweb, so neither may a bot's sword.
 */
public final class Build {

    public static final double REACH = 4.5;

    private BlockPos mining;
    private ItemStack tool;
    private float progress;
    private int lastStage = -1;
    /** Webs this bot placed around itself on purpose (bubble web) - never mine these. */
    public final Set<BlockPos> ownWebs = new HashSet<>();

    public void reset(BotPlayer p) {
        stopMining(p);
        ownWebs.clear();
    }

    // --- line of sight -------------------------------------------------------------------

    /** The first block outline between the eye and a point, or null if the way is clear. */
    public static BlockHitResult blocker(BotPlayer p, Vec3 to) {
        Vec3 eye = p.getEyePosition();
        BlockHitResult hit = p.level().clip(new ClipContext(eye, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        if (hit.getType() == HitResult.Type.MISS) return null;
        if (hit.getLocation().distanceToSqr(eye) >= to.distanceToSqr(eye) - 1.0E-4) return null;
        return hit;
    }

    /**
     * A point on the target's hitbox the bot can hit without a block outline in
     * the way, or null. Tries the nearest point first, then the chest, legs and head.
     */
    public static Vec3 clearShot(BotPlayer p, Entity target, double reach) {
        Vec3 eye = p.getEyePosition();
        AABB box = target.getBoundingBox();
        double h = box.maxY - box.minY;
        Vec3[] candidates = {
                new Vec3(Mth.clamp(eye.x, box.minX, box.maxX), Mth.clamp(eye.y, box.minY + 0.2, box.maxY - 0.15), Mth.clamp(eye.z, box.minZ, box.maxZ)),
                new Vec3(box.getCenter().x, box.minY + h * 0.7, box.getCenter().z),
                new Vec3(box.getCenter().x, box.minY + h * 0.25, box.getCenter().z),
                new Vec3(box.getCenter().x, box.maxY - 0.1, box.getCenter().z),
                new Vec3(Mth.clamp(eye.x, box.minX, box.maxX), box.minY + 0.1, Mth.clamp(eye.z, box.minZ, box.maxZ)),
        };
        for (Vec3 v : candidates) {
            if (v.distanceTo(eye) > reach + 0.3) continue;
            if (blocker(p, v) == null) return v;
        }
        return null;
    }

    // --- placing --------------------------------------------------------------------------

    /**
     * Finds the face to click to put a block into {@code at}: a neighbour with a
     * real outline (full blocks, slabs, pressure plates, other webs...), within
     * reach and visible from the eye. Floor first, then sides, then ceiling.
     */
    public static BlockHitResult placement(BotPlayer p, BlockPos at) {
        ServerLevel level = (ServerLevel) p.level();
        Vec3 eye = p.getEyePosition();
        BlockHitResult best = null;
        double bestD = Double.MAX_VALUE;
        Direction[] order = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};
        for (int k = 0; k < order.length; k++) {
            Direction d = order[k];
            BlockPos against = at.relative(d);
            BlockState s = level.getBlockState(against);
            if (s.isAir() || s.canBeReplaced()) continue;
            VoxelShape shape = s.getShape(level, against);
            if (shape.isEmpty()) continue;
            AABB b = shape.bounds().move(against);
            Direction face = d.getOpposite();
            Vec3 c = Vec3.atCenterOf(at);
            // Point on the neighbour's surface that faces the target cell.
            double x = Mth.clamp(c.x, b.minX + 0.05, b.maxX - 0.05);
            double y = Mth.clamp(c.y, b.minY + 0.05, b.maxY - 0.05);
            double z = Mth.clamp(c.z, b.minZ + 0.05, b.maxZ - 0.05);
            switch (face) {
                case UP -> y = b.maxY;
                case DOWN -> y = b.minY;
                case EAST -> x = b.maxX;
                case WEST -> x = b.minX;
                case SOUTH -> z = b.maxZ;
                case NORTH -> z = b.minZ;
            }
            Vec3 point = new Vec3(x, y, z);
            double dist = point.distanceTo(eye);
            if (dist > REACH) continue;
            // The face must point at us (you can't click the back of a block) and be unobstructed.
            Vec3 normal = new Vec3(face.getStepX(), face.getStepY(), face.getStepZ());
            if (eye.subtract(point).dot(normal) <= 0) continue;
            BlockHitResult hit = p.level().clip(new ClipContext(eye, point.subtract(normal.scale(0.01)),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            if (hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(against)) continue;
            double score = dist + k * 0.15;
            if (score < bestD) {
                bestD = score;
                best = new BlockHitResult(point, face, against, false);
            }
        }
        return best;
    }

    /**
     * Places an item into {@code at}. Equips it, looks at the clicked face and
     * uses it exactly as a client would. True only if the block actually changed.
     */
    public static boolean place(Body body, BlockPos at, Predicate<ItemStack> item) {
        BotPlayer p = body.p();
        ServerLevel level = (ServerLevel) p.level();
        BlockState before = level.getBlockState(at);
        if (!before.canBeReplaced()) return false;
        BlockHitResult hit = placement(p, at);
        if (hit == null || !body.has(item)) return false;
        if (!body.equip(item)) return false;
        float[] rot = body.rotationTo(hit.getLocation());
        body.look(rot[0], rot[1]);
        body.useOn(hit, InteractionHand.MAIN_HAND);
        body.swing();
        return !level.getBlockState(at).equals(before);
    }

    /** Uses the held item on a block face (crystals on obsidian, glowstone into anchors...) within reach. */
    public static boolean click(Body body, BlockPos pos, Direction face) {
        BotPlayer p = body.p();
        Vec3 point = Vec3.atCenterOf(pos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        if (point.distanceTo(p.getEyePosition()) > REACH) return false;
        float[] rot = body.rotationTo(point);
        body.look(rot[0], rot[1]);
        boolean ok = body.useOn(new BlockHitResult(point, face, pos, false), InteractionHand.MAIN_HAND);
        body.swing();
        return ok;
    }

    // --- breaking ---------------------------------------------------------------------------

    public boolean mining() {
        return mining != null;
    }

    /** Mining a cobweb right now (as opposed to digging through a wall). */
    public boolean miningWeb(net.minecraft.world.level.Level level) {
        return mining != null && level.getBlockState(mining).is(Blocks.COBWEB);
    }

    /**
     * One tick of mining a block, with the real per-tick break speed for the held
     * tool. Cobwebs are cut with a sword or shears when the bot has one.
     * @return true when the block broke this tick
     */
    public boolean mine(Body body, BlockPos pos) {
        BotPlayer p = body.p();
        ServerLevel level = (ServerLevel) p.level();
        BlockState s = level.getBlockState(pos);
        if (s.isAir() || s.getDestroySpeed(level, pos) < 0) {
            stopMining(p);
            return s.isAir();
        }
        if (Vec3.atCenterOf(pos).distanceTo(p.getEyePosition()) > REACH + 0.5) {
            stopMining(p);
            return false;
        }
        if (!pos.equals(mining)) {
            stopMining(p);
            mining = pos;
            progress = 0;
            tool = null;
            if (s.is(Blocks.COBWEB)) {
                if (!body.equip(Gear.SHEARS)) body.equip(Gear.SWORD);
            } else {
                // The right tool for the block, as a player scrolls to their pickaxe or shovel.
                ItemStack t = Dig.bestTool(body, s);
                if (t != null && !t.isEmpty()) tool = t;
            }
        }
        // Keep it in hand: nothing else may scroll away mid-break.
        if (tool != null && !tool.isEmpty() && body.main() != tool) {
            final ItemStack want = tool;
            body.equip(st -> st == want);
        }
        float[] rot = body.rotationTo(Vec3.atCenterOf(pos));
        body.look(rot[0], rot[1]);
        body.swing();
        progress += s.getDestroyProgress(p, level, pos);
        int stage = Math.min(9, (int) (progress * 10));
        if (stage != lastStage) {
            level.destroyBlockProgress(p.getId(), pos, stage);
            lastStage = stage;
        }
        if (progress >= 1f) {
            p.gameMode.destroyBlock(pos);
            stopMining(p);
            return true;
        }
        return false;
    }

    public void stopMining(BotPlayer p) {
        if (mining != null && p != null) ((ServerLevel) p.level()).destroyBlockProgress(p.getId(), mining, -1);
        mining = null;
        tool = null;
        progress = 0;
        lastStage = -1;
    }

    /** A cobweb in the bot's own feet or head block that it didn't put there. */
    public BlockPos webOnSelf(BotPlayer p) {
        BlockPos feet = p.blockPosition();
        for (BlockPos pos : new BlockPos[]{feet.above(), feet}) {
            if (p.level().getBlockState(pos).is(Blocks.COBWEB) && !ownWebs.contains(pos)) return pos;
        }
        // Webs we are touching but not centred in (hitbox overlap with a neighbour).
        AABB box = p.getBoundingBox().deflate(0.05);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ),
                BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
            if (p.level().getBlockState(pos).is(Blocks.COBWEB) && !ownWebs.contains(pos)) return pos.immutable();
        }
        return null;
    }
}
