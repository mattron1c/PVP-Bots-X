package org.altarsmp.pbx.ai;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/**
 * Getting around: direct steering when the way is clear, a bounded A* on the
 * block grid when it is not, plus jumping, swimming, edge and lava safety,
 * stuck recovery and pillaring.
 *
 * <p>The grid search knows the moves a player makes: walking and stepping up,
 * dropping up to three blocks, ladders and vines, wooden doors and fence gates
 * (opened on the way and closed again behind), sprint-jumping one- and two-block
 * gaps, and - when the bot carries blocks - bridging over a drop or pillaring up
 * a ledge. It also notices when the bot stops getting any closer to where it is
 * going, so the brain can switch to mining through instead.
 */
public final class Nav {

    private static final int MAX_NODES = 1800;

    /** How a path step is made. */
    public enum Move { WALK, CLIMB, DOOR, JUMP, BRIDGE, PILLAR }

    public record Step(Vec3 pos, Move move, BlockPos aux) {
    }

    private List<Step> path = Collections.emptyList();
    private int index;
    private Vec3 pathGoal;
    private int repath;
    private int stuckTicks;
    private Vec3 lastPos = Vec3.ZERO;
    private int unstickTimer;
    private int unstickDir = 1;
    private int pillarCooldown;
    // progress tracking (for "mine through instead")
    private Vec3 trackGoal;
    private double bestDist;
    private int noProgress;
    /** Where the goal was when we last got closer: a goal that walks away is not a wall. */
    private Vec3 trackFrom;
    /** Searches in a row that could not reach the goal - each one waits longer before the next. */
    private int failed;
    private Vec3 fleeDir;
    private int fleeFor;
    // doors we opened, to close behind us
    private BlockPos openedDoor;
    private int doorCooldown;
    // corner-cutting: the furthest node in a straight clear line, re-checked when the index moves
    private int smoothFor = -1;
    private int smoothTo = -1;
    private int bridgeCooldown;

    public void reset() {
        path = Collections.emptyList();
        pathGoal = null;
        repath = 0;
        stuckTicks = 0;
        unstickTimer = 0;
        smoothFor = -1;
        trackGoal = null;
        noProgress = 0;
        failed = 0;
        fleeDir = null;
        openedDoor = null;
        pillarBase = null;
    }

    public boolean hasPath() {
        return index < path.size();
    }

    /** Trying to move and not moving. */
    public boolean stuck() {
        return stuckTicks > 8;
    }

    /**
     * Walking has stopped getting us any closer: three seconds without gaining a block on the
     * goal while still a few blocks off. Time to mine through (the brain decides if it may).
     */
    public boolean needsDig() {
        return trackGoal != null && noProgress > 60;
    }

    /** Where moveTo was last asked to go (null before the first call or after reset). */
    public Vec3 travelGoal() {
        return trackGoal;
    }

    /** Called once mining took over, so the same wall doesn't re-trigger it straight away. */
    public void clearProgress() {
        noProgress = 0;
        bestDist = Double.MAX_VALUE;
    }

    /**
     * The last grid path gave up short of the goal (a wall, a sealed room) or
     * winds a long way round - digging straight through may be the better way.
     */
    public boolean cutOff(Vec3 goal, Vec3 from) {
        if (path.isEmpty() || pathGoal == null || pathGoal.distanceToSqr(goal) > 16) return false;
        Vec3 end = path.get(path.size() - 1).pos;
        if (horizontal(end, goal) > 2.5 || Math.abs(end.y - goal.y) > 2.5) return true;
        double len = 0;
        Vec3 prev = from;
        for (Step v : path) {
            len += prev.distanceTo(v.pos);
            prev = v.pos;
        }
        return len > from.distanceTo(goal) * 2.5 + 6;
    }

    /**
     * Walks toward {@code goal}. The bot's facing is left alone: callers decide
     * where to look (at the enemy, usually) and this converts the travel
     * direction into forward/strafe input.
     *
     * @return horizontal distance still to go
     */
    public double moveTo(Body body, Vec3 goal, boolean sprint, boolean faceTravel) {
        var p = body.p();
        ServerLevel level = (ServerLevel) p.level();
        Vec3 pos = p.position();
        double dist = horizontal(pos, goal);
        if (pillarCooldown > 0) pillarCooldown--;
        if (doorCooldown > 0) doorCooldown--;
        if (bridgeCooldown > 0) bridgeCooldown--;
        closeDoorBehind(body, level, pos);

        // Stuck detection: wanted to move, did not.
        if (pos.distanceToSqr(lastPos) < 0.0025 && dist > 1.5) stuckTicks++;
        else stuckTicks = Math.max(0, stuckTicks - 2);
        lastPos = pos;
        trackProgress(goal, pos, dist);

        Vec3 steer = goal;
        Step step = null;
        boolean blocked = p.horizontalCollision || stuckTicks > 10;
        if (blocked || hasPath() || Math.abs(goal.y - pos.y) > 2.5) {
            boolean moved = pathGoal == null || pathGoal.distanceToSqr(goal) > 9;
            boolean drift = pathGoal != null && pathGoal.distanceToSqr(goal) > 2.25;
            // Re-plan when the goal jumps, when we're blocked, when the path ran out, or now and then if it drifted.
            boolean want = moved || (--repath <= 0 && (blocked || drift || !hasPath()));
            if (want && Budget.search()) {
                if (moved) failed = 0;
                pathGoal = goal;
                path = find(level, p.blockPosition(), BlockPos.containing(goal), canBuild(body));
                index = 0;
                smoothFor = -1;
                // No way there: searching again every half second finds the same nothing. Back off.
                boolean arrives = !path.isEmpty() && path.get(path.size() - 1).pos.distanceToSqr(goal) < 16;
                failed = arrives || dist > 48 ? 0 : Math.min(failed + 1, 5);
                repath = (blocked ? 12 : 40) + failed * 20;
            }
            while (index < path.size() && reached(pos, path.get(index))) index++;
            if (index < path.size()) {
                step = path.get(index);
                steer = step.pos;
                if (step.move == Move.WALK && p.onGround() && !p.isInWater()) {
                    int far = smoothed(level, pos);
                    if (far > index) steer = path.get(far).pos;
                }
            }
        }

        if (unstickTimer > 0) {
            unstickTimer--;
            double yaw = Math.toRadians(p.getYRot() + 90 * unstickDir);
            // Shuffle sideways to get free - but not off a ledge.
            if (!safeAhead(level, pos, -Math.sin(yaw), Math.cos(yaw), false)) {
                unstickDir = -unstickDir;
                body.stop();
                return dist;
            }
            body.moveToward(-Math.sin(yaw), Math.cos(yaw), 1f);
            body.jump();
            return dist;
        }
        if (stuckTicks > 40) {
            stuckTicks = 0;
            unstickTimer = 12;
            unstickDir = ThreadLocalRandom.current().nextBoolean() ? 1 : -1;
            repath = 0;
        }

        double dx = steer.x - pos.x, dz = steer.z - pos.z;
        if (faceTravel) {
            float[] r = body.rotationTo(new Vec3(steer.x, p.getEyeY(), steer.z));
            float yaw = body.yaw() + net.minecraft.util.Mth.wrapDegrees(r[0] - body.yaw()) * 0.5f;
            body.look(yaw, body.pitch() * 0.8f);
        }

        // Special steps.
        if (step != null) {
            switch (step.move) {
                case DOOR -> {
                    if (step.aux != null && openDoor(body, level, step.aux)) return dist;
                }
                case CLIMB -> {
                    // On a ladder or vine: push into it and hold jump to go up; let go to slide down.
                    if (p.onClimbable() || climbable(level, p.blockPosition())) {
                        body.moveToward(dx, dz, 0.6f);
                        body.sprint(false);
                        boolean up = step.pos.y > pos.y + 0.2;
                        body.holdJump(up);
                        if (!up) body.sneak(false);
                        return dist;
                    }
                }
                case BRIDGE -> {
                    if (step.aux != null && bridge(body, level, pos, step.aux)) return dist;
                }
                case PILLAR -> {
                    if (horizontal(pos, step.pos) < 0.6 && pillar(body, null)) return dist;
                }
                case JUMP -> {
                    // Sprint at the gap and jump off the last block.
                    body.trustStep();
                    body.moveToward(dx, dz, 1f);
                    body.sprint(true);
                    if (p.onGround() && !floorAhead(level, pos, dx, dz, 0.7)) body.jump();
                    return dist;
                }
                default -> {
                }
            }
        }

        boolean jumpStep = step != null && step.move == Move.JUMP;
        if (!jumpStep && !safeAhead(level, pos, dx, dz, goal.y < pos.y - 2)) {
            body.stop();
            return dist;
        }
        body.trustStep();
        body.moveToward(dx, dz, 1f);
        body.sprint(sprint && dist > 2.5);

        // Step up / hop obstacles; swim up in water.
        if (p.onGround() && (p.horizontalCollision || needsJump(level, pos, dx, dz) || steer.y > pos.y + 0.6)) body.jump();
        if (p.isInWater() || p.isInLava()) body.holdJump(steer.y >= pos.y - 0.5 || p.getAirSupply() < 120);
        else if (p.onClimbable() && steer.y > pos.y + 0.5) body.holdJump(true);
        else body.holdJump(false);
        return dist;
    }

    private void trackProgress(Vec3 goal, Vec3 pos, double dist) {
        if (trackGoal == null || trackGoal.distanceToSqr(goal) > 16) {
            trackGoal = trackFrom = goal;
            bestDist = dist + Math.abs(goal.y - pos.y);
            noProgress = 0;
            return;
        }
        trackGoal = goal;
        double d = dist + Math.abs(goal.y - pos.y);
        // Keeping pace behind somebody who is walking is progress too.
        if (trackFrom == null || trackFrom.distanceToSqr(goal) > 9) {
            trackFrom = goal;
            bestDist = d;
            noProgress = 0;
        } else if (d < bestDist - 1) {
            bestDist = d;
            noProgress = 0;
        } else if (d > 3) {
            noProgress++;
        } else {
            noProgress = 0;
        }
    }

    private static boolean reached(Vec3 pos, Step s) {
        // A tower step counts once we stand on the new block, not while we are still under it.
        if (s.move == Move.PILLAR) return horizontal(pos, s.pos) < 0.6 && pos.y >= s.pos.y - 0.1;
        double tol = s.move == Move.CLIMB ? 0.45 : 0.65;
        return horizontal(pos, s.pos) < tol && Math.abs(s.pos.y - pos.y) < (s.move == Move.CLIMB ? 0.6 : 1.2);
    }

    /**
     * Runs from a point. Straight away from it when that way is open; otherwise the
     * direction with the longest clear run, so a bot backed against a wall or a cliff
     * slips out along it instead of pressing into the corner.
     */
    public void flee(Body body, Vec3 from, boolean sprint) {
        var p = body.p();
        Vec3 pos = p.position();
        fleeFor--;
        if (fleeDir == null || fleeFor <= 0 || (p.horizontalCollision && fleeFor < 5)) {
            fleeFor = 8;
            fleeDir = fleeDirection((ServerLevel) p.level(), pos, from);
        }
        moveTo(body, pos.add(fleeDir.scale(8)), sprint, true);
    }

    private static Vec3 fleeDirection(ServerLevel level, Vec3 pos, Vec3 from) {
        double ax = pos.x - from.x, az = pos.z - from.z, len = Math.sqrt(ax * ax + az * az);
        double base = len < 1.0E-3 ? ThreadLocalRandom.current().nextDouble(Math.PI * 2) : Math.atan2(az, ax);
        Vec3 best = new Vec3(Math.cos(base), 0, Math.sin(base));
        double bestScore = -1;
        for (int i = 0; i < 9; i++) {
            // 0, +25, -25, +50, -50 ... up to 100 degrees off straight away.
            double off = Math.toRadians(((i + 1) / 2) * 25 * (i % 2 == 0 ? -1 : 1));
            double x = Math.cos(base + off), z = Math.sin(base + off);
            double run = clearRun(level, pos, x, z);
            double score = run * (0.45 + 0.55 * Math.cos(off));
            if (score > bestScore + 0.01) {
                bestScore = score;
                best = new Vec3(x, 0, z);
            }
            if (i == 0 && run >= 7) break;     // the obvious way is open
        }
        return best;
    }

    /** Blocks we could run in a direction (stepping up or down) before a wall or a drop. */
    private static double clearRun(ServerLevel level, Vec3 pos, double dx, double dz) {
        int y = (int) Math.floor(pos.y + 0.1);
        for (int i = 1; i <= 7; i++) {
            BlockPos c = BlockPos.containing(pos.x + dx * i, y, pos.z + dz * i);
            if (standable(level, c)) continue;
            if (standable(level, c.above())) y++;
            else if (standable(level, c.below())) y--;
            else if (passable(level, c) && standable(level, c.below(2))) y -= 2;
            else return i - 1;
        }
        return 7;
    }

    /** Is the next step in this direction over a long drop, lava or fire? */
    public static boolean deadly(ServerLevel level, Vec3 pos, double dx, double dz) {
        return !safeAhead(level, pos, dx, dz, false);
    }

    /**
     * A direction (unit vector) in which being knocked back would carry somebody at {@code pos}
     * off a ledge, into the void or into lava - or null if they stand on safe ground.
     */
    public static Vec3 ledgeNear(ServerLevel level, Vec3 pos) {
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4, x = Math.cos(a), z = Math.sin(a);
            for (double d = 0.3; d <= 1.9; d += 0.8) {
                Vec3 at = new Vec3(pos.x + x * d, pos.y + 0.1, pos.z + z * d);
                if (!passable(level, BlockPos.containing(at))) break;     // a wall stops them
                if (deadly(level, at, x, z)) return new Vec3(x, 0, z);
            }
        }
        return null;
    }

    public boolean onlyDropAhead(ServerLevel level, Vec3 pos, double dx, double dz) {
        return !safeAhead(level, pos, dx, dz, false);
    }

    // --- corner cutting ---------------------------------------------------------------

    /** The furthest of the next few WALK nodes on our level that a straight line reaches safely. */
    private int smoothed(ServerLevel level, Vec3 pos) {
        if (smoothFor == index) return smoothTo;
        smoothFor = index;
        smoothTo = index;
        int y = (int) Math.floor(pos.y + 0.01);
        for (int k = index + 1; k < Math.min(path.size(), index + 6); k++) {
            Step s = path.get(k);
            if (s.move != Move.WALK || (int) Math.floor(s.pos.y + 0.01) != y) break;
            if (!straight(level, pos, s.pos, y)) break;
            smoothTo = k;
        }
        return smoothTo;
    }

    private static boolean straight(ServerLevel level, Vec3 a, Vec3 b, int y) {
        double dx = b.x - a.x, dz = b.z - a.z, len = Math.sqrt(dx * dx + dz * dz);
        int n = (int) Math.ceil(len / 0.45);
        BlockPos last = null;
        for (int i = 1; i <= n; i++) {
            double t = i / (double) n;
            // Check both shoulders of the player's 0.6-wide box, not just the centre line.
            for (double side = -0.3; side <= 0.3; side += 0.6) {
                double ox = len < 1e-3 ? 0 : -dz / len * side, oz = len < 1e-3 ? 0 : dx / len * side;
                BlockPos c = BlockPos.containing(a.x + dx * t + ox, y, a.z + dz * t + oz);
                if (c.equals(last)) continue;
                if (!standable(level, c)) return false;
                last = c;
            }
        }
        return true;
    }

    // --- doors ------------------------------------------------------------------------

    private static boolean openable(BlockState s) {
        if (s.getBlock() instanceof DoorBlock door) return door.type().canOpenByHand();
        return s.getBlock() instanceof FenceGateBlock;
    }

    private static boolean isOpen(BlockState s) {
        return s.hasProperty(BlockStateProperties.OPEN) && s.getValue(BlockStateProperties.OPEN);
    }

    /** Right-clicks a closed door or gate in reach. @return true while it is still shut (wait for it) */
    private boolean openDoor(Body body, ServerLevel level, BlockPos door) {
        BlockState s = level.getBlockState(door);
        if (!openable(s) || isOpen(s)) return false;
        if (Vec3.atCenterOf(door).distanceTo(body.p().getEyePosition()) > Build.REACH) return false;
        body.stop();
        if (doorCooldown > 0) return true;
        doorCooldown = 8;
        body.sneak(false);
        body.p().setShiftKeyDown(false);       // a crouching right-click uses the held item, not the door
        float[] r = body.rotationTo(Vec3.atCenterOf(door));
        body.look(r[0], r[1]);
        Direction face = Direction.getApproximateNearest(body.p().getEyePosition().subtract(Vec3.atCenterOf(door)));
        body.useOn(door, face, InteractionHand.MAIN_HAND);
        body.swing();
        openedDoor = door.immutable();
        return true;
    }

    /** Close a door we opened once we're through it, like a person would. */
    private void closeDoorBehind(Body body, ServerLevel level, Vec3 pos) {
        if (openedDoor == null) return;
        double d = Vec3.atCenterOf(openedDoor).distanceTo(pos.add(0, 1, 0));
        if (d > 6) {
            openedDoor = null;
            return;
        }
        if (d < 1.8 || doorCooldown > 0) return;
        BlockState s = level.getBlockState(openedDoor);
        if (openable(s) && isOpen(s) && d <= Build.REACH) {
            Direction face = Direction.getApproximateNearest(body.p().getEyePosition().subtract(Vec3.atCenterOf(openedDoor)));
            body.p().setShiftKeyDown(false);
            body.useOn(openedDoor, face, InteractionHand.MAIN_HAND);
            body.swing();
        }
        openedDoor = null;
    }

    // --- bridging ---------------------------------------------------------------------

    private static boolean canBuild(Body body) {
        var p = body.p();
        if (!p.mayBuild() || p.isCreative()) return false;
        int n = 0;
        for (int i = 0; i < 36 && n < 4; i++) {
            ItemStack s = body.inv().getItem(i);
            if (BUILDING_BLOCK.test(s)) n += s.getCount();
        }
        return n >= 4;
    }

    /** Sneak to the edge and place the missing floor block. @return true while it owns movement */
    private boolean bridge(Body body, ServerLevel level, Vec3 pos, BlockPos floor) {
        if (!level.getBlockState(floor).canBeReplaced()) return false;   // already there
        var p = body.p();
        double gap = horizontal(pos, Vec3.atBottomCenterOf(floor));
        if (gap > 2.2) return false;                                    // walk closer first
        body.sneak(true);
        body.sprint(false);
        Vec3 c = Vec3.atBottomCenterOf(floor);
        // Ease out to the edge while sneaking (sneak keeps us from falling off).
        body.moveToward(c.x - pos.x, c.z - pos.z, gap > 1.1 ? 0.5f : 0.15f);
        if (bridgeCooldown == 0 && Build.place(body, floor, BUILDING_BLOCK)) bridgeCooldown = 3;
        return true;
    }

    // --- movement checks ----------------------------------------------------------------

    private static boolean needsJump(ServerLevel level, Vec3 pos, double dx, double dz) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-3) return false;
        BlockPos ahead = BlockPos.containing(pos.x + dx / len * 0.8, pos.y + 0.5, pos.z + dz / len * 0.8);
        return solid(level, ahead) && passable(level, ahead.above()) && passable(level, ahead.above(2));
    }

    private static boolean floorAhead(ServerLevel level, Vec3 pos, double dx, double dz, double reach) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-3) return true;
        BlockPos ahead = BlockPos.containing(pos.x + dx / len * reach, pos.y - 0.5, pos.z + dz / len * reach);
        return solid(level, ahead);
    }

    /** False if the next step would drop more than 4 blocks or into lava/fire. */
    private static boolean safeAhead(ServerLevel level, Vec3 pos, double dx, double dz, boolean allowDrop) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-3) return true;
        BlockPos ahead = BlockPos.containing(pos.x + dx / len * 0.9, pos.y, pos.z + dz / len * 0.9);
        for (int d = 0; d <= (allowDrop ? 12 : 4); d++) {
            BlockPos at = ahead.below(d);
            BlockState s = level.getBlockState(at);
            if (s.getFluidState().is(FluidTags.LAVA) || s.is(BlockTags.FIRE) || s.is(Blocks.MAGMA_BLOCK)) return false;
            if (s.getFluidState().is(FluidTags.WATER)) return true;
            if (!s.getCollisionShape(level, at).isEmpty()) return true;
            if (climbable(level, at)) return true;
            if (at.getY() <= level.getMinY()) return false;
        }
        return allowDrop;
    }

    // --- A* ------------------------------------------------------------------------

    private record Node(BlockPos pos, Node parent, double g, double f, Move move, BlockPos aux) {
    }

    /** Per-search memo of "can stand here", keyed by packed block position. */
    private static final class Grid {
        final ServerLevel level;
        final Long2ByteOpenHashMap stand = new Long2ByteOpenHashMap(512);

        Grid(ServerLevel level) {
            this.level = level;
        }

        boolean standable(BlockPos p) {
            long k = p.asLong();
            byte v = stand.get(k);
            if (v == 0) {
                v = Nav.standable(level, p) ? (byte) 2 : (byte) 1;
                stand.put(k, v);
            }
            return v == 2;
        }
    }

    public static List<Step> find(ServerLevel level, BlockPos start, BlockPos goal, boolean build) {
        if (start.distSqr(goal) > 64 * 64) {
            // Too far for a grid search: aim at an intermediate point.
            Vec3 dir = Vec3.atCenterOf(goal).subtract(Vec3.atCenterOf(start)).normalize().scale(40);
            BlockPos mid = BlockPos.containing(Vec3.atCenterOf(start).add(dir));
            goal = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, mid);
        }
        Grid grid = new Grid(level);
        start = groundAt(level, start);
        goal = landing(level, goal);
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.f, b.f));
        Long2DoubleOpenHashMap best = new Long2DoubleOpenHashMap(1024);
        best.defaultReturnValue(Double.MAX_VALUE);
        open.add(new Node(start, null, 0, h(start, goal), Move.WALK, null));
        best.put(start.asLong(), 0.0);
        Node closest = null;
        double closestH = Double.MAX_VALUE;
        int expanded = 0;
        int budget = Budget.load() >= 1 ? MAX_NODES * 2 / 3 : MAX_NODES;
        while (!open.isEmpty() && expanded++ < budget) {
            Node n = open.poll();
            if (n.g > best.get(n.pos.asLong())) continue;   // stale entry
            double hn = h(n.pos, goal);
            if (hn < closestH) {
                closestH = hn;
                closest = n;
            }
            if (hn < 1.5) {
                closest = n;
                break;
            }
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos to = n.pos.relative(dir);
                if (!expand(grid, n, to, 1.0, goal, open, best)) {
                    door(grid, n, to, goal, open, best);
                    gap(grid, n, dir, goal, open, best);
                    if (build) bridgeStep(grid, n, to, goal, open, best);
                }
            }
            for (int[] d : DIAGONALS) {
                BlockPos side1 = n.pos.offset(d[0], 0, 0), side2 = n.pos.offset(0, 0, d[1]);
                // Both shoulders clear - cutting a corner past one block snags the hitbox.
                if (grid.standable(side1) && grid.standable(side2)) {
                    expand(grid, n, n.pos.offset(d[0], 0, d[1]), 1.414, goal, open, best);
                }
            }
            climb(grid, n, goal, open, best);
            if (build) pillarStep(grid, n, goal, open, best);
        }
        List<Step> out = new ArrayList<>();
        for (Node n = closest; n != null && n.parent != null; n = n.parent) {
            out.add(new Step(new Vec3(n.pos.getX() + 0.5, n.pos.getY(), n.pos.getZ() + 0.5), n.move, n.aux));
        }
        Collections.reverse(out);
        return out;
    }

    private static final int[][] DIAGONALS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private static void push(Node from, BlockPos target, double g, BlockPos goal, Move move, BlockPos aux,
                             PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
        long k = target.asLong();
        if (best.get(k) <= g) return;
        best.put(k, g);
        // Leaning on the heuristic a little finds near-shortest routes with a fraction of the nodes.
        open.add(new Node(target, from, g, g + h(target, goal) * 1.25, move, aux));
    }

    /** Plain walking: level, a step up, or a drop of up to three. @return true if a move was added */
    private static boolean expand(Grid grid, Node from, BlockPos to, double cost, BlockPos goal,
                                  PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
        ServerLevel level = grid.level;
        BlockPos target = null;
        double extra = 0;
        if (grid.standable(to)) {
            target = to;
        } else if (grid.standable(to.above()) && passable(level, from.pos.above(2))) {
            target = to.above();
            extra = 0.6;
        } else if (passable(level, to) && passable(level, to.above())) {
            for (int drop = 1; drop <= 3; drop++) {
                if (grid.standable(to.below(drop))) {
                    target = to.below(drop);
                    extra = 0.3 * drop;
                    break;
                }
            }
        }
        if (target == null) return false;
        // Players walk round cobwebs, soul sand and berry bushes rather than through them.
        BlockState feet = level.getBlockState(target), below = level.getBlockState(target.below());
        boolean web = feet.is(Blocks.COBWEB) || level.getBlockState(target.above()).is(Blocks.COBWEB);
        double g = from.g + cost + extra + (level.getFluidState(target).isEmpty() ? 0 : 1.5) + (web ? 6 : 0)
                + (below.is(Blocks.SOUL_SAND) || below.is(Blocks.HONEY_BLOCK) ? 1.0 : 0);
        push(from, target, g, goal, Move.WALK, null, open, best);
        return true;
    }

    /** A wooden door or fence gate in the way: open it and walk through. */
    private static void door(Grid grid, Node from, BlockPos to, BlockPos goal, PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
        ServerLevel level = grid.level;
        BlockState s = level.getBlockState(to);
        if (!openable(s)) return;
        BlockPos head = to.above();
        BlockState hs = level.getBlockState(head);
        if (!passable(level, head) && !(hs.getBlock() instanceof DoorBlock)) return;
        if (!solid(level, to.below())) return;
        // An open door's panel still has a thin collision box, but you walk through the gap beside it.
        if (isOpen(s)) push(from, to, from.g + 1.2, goal, Move.WALK, null, open, best);
        else push(from, to, from.g + 2.0, goal, Move.DOOR, to.immutable(), open, best);
    }

    /** Sprint-jump across a one- or two-block gap to a landing at the same height or one lower. */
    private static void gap(Grid grid, Node from, Direction dir, BlockPos goal, PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
        ServerLevel level = grid.level;
        if (!passable(level, from.pos.above(2))) return;   // headroom for the jump
        for (int len = 2; len <= 3; len++) {
            // Every cell we fly over must be open (feet, head, and the jump's arc above), with no floor to walk on.
            boolean clear = true;
            for (int i = 1; i < len; i++) {
                BlockPos m = from.pos.relative(dir, i);
                if (!passable(level, m) || !passable(level, m.above()) || !passable(level, m.above(2)) || solid(level, m.below())) {
                    clear = false;
                    break;
                }
            }
            if (!clear) return;
            BlockPos land = from.pos.relative(dir, len);
            for (int dy = 0; dy >= -1; dy--) {
                BlockPos l = land.above(dy);
                if (grid.standable(l) && passable(level, l.above(2))) {
                    push(from, l, from.g + len * 1.6 + 1.5, goal, Move.JUMP, null, open, best);
                    return;
                }
            }
        }
    }

    /** No floor next to us but we carry blocks: place one and walk on (bridging). */
    private static void bridgeStep(Grid grid, Node from, BlockPos to, BlockPos goal, PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
        ServerLevel level = grid.level;
        if (!passable(level, to) || !passable(level, to.above())) return;
        BlockPos floor = to.below();
        BlockState fs = level.getBlockState(floor);
        if (!fs.canBeReplaced() || !fs.getFluidState().isEmpty()) return;
        // Only over a real drop (otherwise plain walking down would do), and never over lava.
        if (grid.standable(to.below(2)) || grid.standable(to.below(3))) return;
        for (int d = 2; d <= 6; d++) if (level.getFluidState(to.below(d)).is(FluidTags.LAVA)) return;
        int chain = 0;
        for (Node n = from; n != null && n.move == Move.BRIDGE; n = n.parent) chain++;
        if (chain >= 12) return;
        push(from, to, from.g + 4.0, goal, Move.BRIDGE, floor.immutable(), open, best);
    }

    /** Stuck under a ledge we can't step onto: tower up one block on the spot. */
    private static void pillarStep(Grid grid, Node from, BlockPos goal, PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
        if (goal.getY() <= from.pos.getY() + 1) return;
        ServerLevel level = grid.level;
        BlockPos up = from.pos.above();
        if (!passable(level, up.above()) || !passable(level, up.above(2))) return;
        int chain = 0;
        for (Node n = from; n != null && n.move == Move.PILLAR; n = n.parent) chain++;
        if (chain >= 8) return;
        push(from, up, from.g + 5.0, goal, Move.PILLAR, null, open, best);
    }

    /** Up and down ladders and vines. */
    private static void climb(Grid grid, Node from, BlockPos goal, PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
        ServerLevel level = grid.level;
        BlockPos at = from.pos;
        // Up: the ladder is in our feet block (or right in front of us at feet level when we start).
        if (climbable(level, at) && (climbable(level, at.above()) || passable(level, at.above())) && passable(level, at.above(2))) {
            push(from, at.above(), from.g + 1.2, goal, Move.CLIMB, null, open, best);
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos side = at.relative(d);
            if (climbable(level, side) && passable(level, side.above()) && !grid.standable(side)) {
                push(from, side, from.g + 1.2, goal, Move.CLIMB, null, open, best);
            }
        }
        // Down.
        BlockPos below = at.below();
        if (climbable(level, below)) push(from, below, from.g + 1.0, goal, Move.CLIMB, null, open, best);
    }

    private static BlockPos groundAt(ServerLevel level, BlockPos pos) {
        if (climbable(level, pos)) return pos;
        for (int i = 0; i < 4; i++) {
            if (standable(level, pos.below(i))) return pos.below(i);
        }
        return pos;
    }

    /**
     * The floor under a goal in mid-air (someone jumping, flying or knocked up). Without this the
     * search can never arrive and burns its whole budget on every hop the target makes.
     */
    private static BlockPos landing(ServerLevel level, BlockPos goal) {
        if (standable(level, goal) || !passable(level, goal)) return goal;
        BlockPos.MutableBlockPos m = goal.mutable();
        for (int i = 0; i < 24 && m.getY() > level.getMinY(); i++) {
            m.move(Direction.DOWN);
            if (!passable(level, m)) return goal;
            if (standable(level, m)) return m.immutable();
        }
        return goal;
    }

    private static double h(BlockPos a, BlockPos b) {
        return Math.sqrt(a.distSqr(b));
    }

    public static boolean climbable(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).is(BlockTags.CLIMBABLE);
    }

    public static boolean standable(ServerLevel level, BlockPos feet) {
        if (climbable(level, feet)) return passable(level, feet.above()) || climbable(level, feet.above());
        if (!passable(level, feet) || !passable(level, feet.above())) return false;
        BlockPos below = feet.below();
        BlockState s = level.getBlockState(below);
        if (s.getFluidState().is(FluidTags.LAVA) || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.CACTUS)) return false;
        return !s.getCollisionShape(level, below).isEmpty() || level.getFluidState(feet).is(FluidTags.WATER) || s.is(BlockTags.CLIMBABLE);
    }

    public static boolean passable(ServerLevel level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        if (s.getFluidState().is(FluidTags.LAVA) || s.is(BlockTags.FIRE) || s.is(Blocks.SWEET_BERRY_BUSH)
                || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.CACTUS)) return false;
        return s.getCollisionShape(level, pos).isEmpty();
    }

    public static boolean solid(ServerLevel level, BlockPos pos) {
        return !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        double dx = a.x - b.x, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    // --- building -------------------------------------------------------------------

    public static final Predicate<ItemStack> BUILDING_BLOCK = s -> s.getItem() instanceof BlockItem bi
            && bi.getBlock().defaultBlockState().isSolid()
            && !s.is(net.minecraft.world.item.Items.OBSIDIAN) && !s.is(net.minecraft.world.item.Items.RESPAWN_ANCHOR)
            && !s.is(net.minecraft.world.item.Items.TNT) && !s.is(net.minecraft.world.item.Items.COBWEB)
            && !bi.getBlock().defaultBlockState().hasBlockEntity()
            && !(bi.getBlock() instanceof net.minecraft.world.level.block.FallingBlock);

    private BlockPos pillarBase;

    /**
     * One tick of pillaring: look down, jump, and once our feet have cleared the
     * block we jumped from, place a block into it. Returns false when the bot has
     * nothing to build with or no headroom.
     */
    public boolean pillar(Body body, Aim aim) {
        var p = body.p();
        if (pillarCooldown > 0) return true;
        if (!body.has(BUILDING_BLOCK)) return false;
        ServerLevel level = (ServerLevel) p.level();
        BlockPos feet = p.blockPosition();
        body.stop();
        if (p.onGround()) {
            if (!passable(level, feet.above(2))) return false;       // ceiling - jumping would just bonk
            pillarBase = feet;
            body.equip(BUILDING_BLOCK);
            body.look(body.yaw(), 90f);
            body.jump();
            return true;
        }
        body.look(body.yaw(), 90f);
        if (pillarBase != null && p.getY() >= pillarBase.getY() + 1.0 && level.getBlockState(pillarBase).canBeReplaced()) {
            if (Build.place(body, pillarBase, BUILDING_BLOCK)) {
                pillarCooldown = 2;
                pillarBase = null;
            }
        }
        return true;
    }

    /** Places a block under the bot's feet if it is standing over a gap (bridging / clutching). */
    public boolean placeUnder(Body body) {
        var p = body.p();
        ServerLevel level = (ServerLevel) p.level();
        BlockPos below = p.blockPosition().below();
        if (!passable(level, below)) return false;
        return Build.place(body, below, BUILDING_BLOCK);
    }
}
