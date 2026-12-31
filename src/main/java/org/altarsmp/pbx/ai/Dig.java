package org.altarsmp.pbx.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Breaking through to a target the way a player would. When walking can't get
 * there (a wall, a sealed room, a detour round a whole hill) it plans a route
 * on the block grid where breakable blocks cost their real break time, then
 * walks it, mining each block in the way with the right tool - a pickaxe for
 * stone, an axe for wood, a shovel for dirt. Dirt-type blocks and leaves go
 * with whatever is in hand. Also breaks the block a target pillared up on.
 *
 * Never breaks: unbreakable blocks, containers and other block entities,
 * anything next to lava, protected spawn blocks, or blocks that would take
 * longer than a few seconds with the best tool carried.
 */
public final class Dig {

    private static final int MAX_NODES = 2400;
    private static final int MAX_BLOCK_TICKS = 70;
    private static final int MAX_DIG_BLOCKS = 14;

    private List<BlockPos> plan = Collections.emptyList();
    /** Most blocks one plan may mine: short in a fight, a real tunnel when travelling. */
    private int maxDig = MAX_DIG_BLOCKS;
    private int index;
    private BlockPos planGoal;
    private int checkTimer;
    private int replan;
    private int stall;
    private int lastIndex;
    private boolean noted;

    public void reset() {
        plan = Collections.emptyList();
        index = 0;
        planGoal = null;
        stall = 0;
    }

    /** Plan on the next call instead of waiting out the check timer. */
    public void prime() {
        checkTimer = 0;
    }

    public boolean active() {
        return index < plan.size();
    }

    public static boolean allowed(Ctx c) {
        return c.has(Style.MINE_THROUGH) && PbxMod.config().botsBreakBlocks && !c.self().isCreative()
                && c.self().mayBuild();
    }

    // --- block rules -------------------------------------------------------------------

    /** Dirt-type blocks and leaves: anything breaks these, a bare hand included. */
    public static boolean soft(BlockState s) {
        return s.is(BlockTags.LEAVES) || s.is(BlockTags.DIRT) || s.is(BlockTags.SAND) || s.is(Blocks.GRAVEL)
                || s.is(Blocks.CLAY) || s.is(BlockTags.SNOW) || s.is(Blocks.FARMLAND) || s.is(Blocks.DIRT_PATH)
                || s.is(Blocks.SOUL_SAND) || s.is(Blocks.SOUL_SOIL);
    }

    /**
     * The item to break a block with: the fastest proper tool carried, EMPTY
     * for "whatever is in hand" (soft blocks), or null when the bot has no
     * right tool for it.
     */
    public static ItemStack bestTool(Body body, BlockState s) {
        ItemStack best = null;
        float bestSpeed = 1f;
        for (int i = 0; i < 36; i++) {
            ItemStack st = body.inv().getItem(i);
            if (st.isEmpty()) continue;
            float sp = st.getDestroySpeed(s);
            if (sp <= 1f) continue;
            if (s.requiresCorrectToolForDrops() && !st.isCorrectToolForDrops(s)) continue;
            if (sp > bestSpeed) {
                bestSpeed = sp;
                best = st;
            }
        }
        if (best != null) return best;
        return soft(s) ? ItemStack.EMPTY : null;
    }

    /**
     * Ticks to break the block at {@code pos} with the best tool carried:
     * 0 when it is already passable, -1 when it may not or cannot be broken.
     */
    public static int breakTicks(Ctx c, BlockPos pos) {
        ServerLevel lvl = c.level();
        if (Nav.passable(lvl, pos)) return 0;
        BlockState s = lvl.getBlockState(pos);
        if (!s.getFluidState().isEmpty() || s.hasBlockEntity() || s.is(Blocks.COBWEB)) return -1;
        float hard = s.getDestroySpeed(lvl, pos);
        if (hard < 0) return -1;
        if (!lvl.mayInteract(c.self(), pos) || !lvl.getWorldBorder().isWithinBounds(pos)) return -1;
        for (Direction d : Direction.values()) {
            if (lvl.getFluidState(pos.relative(d)).is(FluidTags.LAVA)) return -1;
        }
        if (hard == 0) return 1;
        ItemStack tool = bestTool(c.body, s);
        if (tool == null) return -1;
        float speed = tool.isEmpty() ? 1f : tool.getDestroySpeed(s);
        if (speed > 1f) {
            int eff = Gear.level(lvl, tool, Enchantments.EFFICIENCY);
            if (eff > 0) speed += eff * eff + 1;
        }
        boolean correct = !s.requiresCorrectToolForDrops() || (!tool.isEmpty() && tool.isCorrectToolForDrops(s));
        float perTick = speed / hard / (correct ? 30f : 100f);
        int ticks = (int) Math.ceil(1f / perTick);
        return ticks > MAX_BLOCK_TICKS ? -1 : ticks;
    }

    // --- pillar breaking ------------------------------------------------------------------

    /**
     * They towered up out of reach: break the block they stand on so they drop
     * (and take the fall). @return true if it mined this tick
     */
    public boolean breakPillar(Ctx c) {
        if (!allowed(c) || c.target == null || !c.target.onGround() || c.dy < 2 || c.dy > 7 || c.flat > 2.6) return false;
        BlockPos under = c.target.blockPosition().below();
        Vec3 centre = Vec3.atCenterOf(under);
        Vec3 eye = c.self().getEyePosition();
        if (eye.distanceTo(centre) > Build.REACH) return false;
        int t = breakTicks(c, under);
        if (t <= 0 || t > 45) return false;
        BlockHitResult hit = c.level().clip(new ClipContext(eye, centre, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, c.self()));
        if (hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(under)) return false;
        if (!c.build.mining()) c.brain.note("breaking " + c.target.getName().getString() + "'s pillar");
        c.body.stop();
        c.build.mine(c.body, under);
        return true;
    }

    // --- tunnelling --------------------------------------------------------------------

    /**
     * Approach through blocks when walking can't reach the target.
     * @return true if digging owned movement this tick (Brain skips melee then)
     */
    public boolean tick(Ctx c) {
        if (!allowed(c) || c.target == null || c.flat > 28 || Math.abs(c.dy) > 12) {
            if (active()) reset();
            return false;
        }
        var p = c.self();
        BlockPos goal = c.target.blockPosition();
        maxDig = MAX_DIG_BLOCKS;
        if (!active()) {
            if (--checkTimer > 0) return false;
            checkTimer = 10;
            if (!blocked(c)) return false;
            if (!Budget.search()) {
                checkTimer = 2;
                return false;
            }
            search(c, groundAt(c.level(), p.blockPosition()), goal);
            if (!active()) {
                checkTimer = 40;
                return false;
            }
            noted = false;
        } else if (planGoal.distSqr(goal) > 16 && --replan <= 0 && Budget.search()) {
            replan = 20;
            search(c, groundAt(c.level(), p.blockPosition()), goal);
            if (!active()) return false;
        }
        return follow(c);
    }

    /**
     * Digs toward a point instead of a target (mission breaching): plans to a
     * spot at most 24 blocks ahead, so a far-off objective stays a local search.
     * @return true while digging owns movement
     */
    public boolean toward(Ctx c, BlockPos goal) {
        if (!allowed(c)) {
            if (active()) reset();
            return false;
        }
        var p = c.self();
        BlockPos at = p.blockPosition();
        maxDig = 48;
        double dx = goal.getX() - at.getX(), dz = goal.getZ() - at.getZ();
        double len = Math.hypot(dx, dz);
        BlockPos local = len <= 24 ? goal : at.offset((int) Math.round(dx / len * 24), Math.max(-8, Math.min(8, goal.getY() - at.getY())),
                (int) Math.round(dz / len * 24));
        if (!active() || planGoal == null || planGoal.distSqr(local) > 100) {
            if (!active() && --checkTimer > 0) return false;
            checkTimer = 10;
            if (!Budget.search()) return active() && follow(c);
            search(c, groundAt(c.level(), at), local);
            if (!active()) {
                checkTimer = 40;
                return false;
            }
            noted = false;
        }
        return follow(c);
    }

    private boolean blocked(Ctx c) {
        var p = c.self();
        if (c.nav.stuck()) return true;
        if (c.nav.cutOff(c.target.position(), p.position())) return true;
        // Right behind a wall: no path needed to see it is in the way.
        return c.dist < 5 && !p.hasLineOfSight(c.target);
    }

    private boolean follow(Ctx c) {
        var p = c.self();
        ServerLevel lvl = c.level();
        while (index < plan.size() && reached(p.position(), plan.get(index))) index++;
        if (!active()) {
            reset();
            return false;
        }
        if (index != lastIndex) {
            lastIndex = index;
            stall = 0;
        } else if (++stall > 80) {
            // Not getting anywhere (knocked off the route, something changed): give up for a bit.
            reset();
            checkTimer = 60;
            return false;
        }
        BlockPos next = plan.get(index);
        BlockPos from = index > 0 ? plan.get(index - 1) : groundAt(lvl, p.blockPosition());
        for (BlockPos cell : cells(from, next)) {
            if (Nav.passable(lvl, cell)) continue;
            int t = breakTicks(c, cell);
            if (t < 0) {
                reset();
                checkTimer = 40;
                return false;
            }
            if (!noted) {
                noted = true;
                c.brain.note("digging through to " + (c.target != null ? c.target.getName().getString() : "the objective"));
            }
            c.body.stop();
            if (c.build.mine(c.body, cell)) stall = 0;
            else stall = Math.max(0, stall - 1);
            return true;
        }
        if (c.build.mining() && !c.build.miningWeb(lvl)) c.build.stopMining(p);
        Vec3 goal = Vec3.atBottomCenterOf(next);
        double dx = goal.x - p.getX(), dz = goal.z - p.getZ();
        if (c.target == null || !p.hasLineOfSight(c.target)) {
            float[] r = c.body.rotationTo(new Vec3(goal.x, p.getEyeY(), goal.z));
            c.body.look(c.body.yaw() + net.minecraft.util.Mth.wrapDegrees(r[0] - c.body.yaw()) * 0.4f, c.body.pitch() * 0.8f);
        }
        c.body.moveToward(dx, dz, 1f);
        c.body.sprint(false);
        if (p.onGround() && (next.getY() > p.getY() + 0.5 || p.horizontalCollision)) c.body.jump();
        return true;
    }

    private static boolean reached(Vec3 pos, BlockPos node) {
        double dx = pos.x - (node.getX() + 0.5), dz = pos.z - (node.getZ() + 0.5);
        return dx * dx + dz * dz < 0.16 && Math.abs(pos.y - node.getY()) < 0.75;
    }

    /** Cells a step from one standing spot to the next has to pass through, top first (how a player mines). */
    private static BlockPos[] cells(BlockPos from, BlockPos to) {
        if (to.getY() > from.getY()) return new BlockPos[]{from.above(2), to.above(), to};
        if (to.getY() < from.getY()) {
            BlockPos col = to.above();
            return new BlockPos[]{col.above(), col, to};
        }
        return new BlockPos[]{to.above(), to};
    }

    // --- planner ------------------------------------------------------------------------

    private record Node(BlockPos pos, Node parent, double g, double f) {
    }

    /**
     * Heuristic weight. Mined steps cost 3-4 "blocks" each, so a plain distance heuristic makes a
     * long tunnel explore a huge bubble; travel digs lean on the heuristic (a slightly longer tunnel
     * is fine), fight digs stay exact.
     */
    private static double hWeight = 1.0;

    private void search(Ctx c, BlockPos start, BlockPos goal) {
        hWeight = maxDig > MAX_DIG_BLOCKS ? 2.5 : 1.0;
        ServerLevel lvl = c.level();
        it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap cost = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap(1024);
        cost.defaultReturnValue(Integer.MIN_VALUE);
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.f, b.f));
        it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap best = new it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap(1024);
        best.defaultReturnValue(Double.MAX_VALUE);
        open.add(new Node(start, null, 0, h(start, goal)));
        best.put(start.asLong(), 0.0);
        Node closest = null;
        double closestH = Double.MAX_VALUE;
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < MAX_NODES) {
            Node n = open.poll();
            if (n.g > best.get(n.pos.asLong())) continue;   // stale entry
            double hn = h(n.pos, goal);
            if (hn < closestH) {
                closestH = hn;
                closest = n;
            }
            if (hn < 1.5) break;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos side = n.pos.relative(d);
                if (Math.abs(side.getX() - start.getX()) > 32 || Math.abs(side.getZ() - start.getZ()) > 32) continue;
                // Level: walk (or dig) straight across.
                if (floor(lvl, side.below())) step(c, cost, n, side, 1.0, goal, open, best);
                // Up a block: climb onto it, digging headroom if needed.
                if (floor(lvl, side) && Math.abs(side.getY() + 1 - start.getY()) <= 12) step(c, cost, n, side.above(), 1.6, goal, open, best);
                // Down a block.
                if (floor(lvl, side.below(2)) && Math.abs(side.getY() - 1 - start.getY()) <= 12) step(c, cost, n, side.below(), 1.4, goal, open, best);
            }
        }
        List<BlockPos> out = new ArrayList<>();
        if (closest != null && closestH < 2.5) {
            for (Node n = closest; n != null && n.parent != null; n = n.parent) out.add(n.pos);
            Collections.reverse(out);
        }
        int digs = 0;
        BlockPos prev = start;
        for (BlockPos node : out) {
            for (BlockPos cell : cells(prev, node)) if (!Nav.passable(lvl, cell)) digs++;
            prev = node;
        }
        plan = digs > maxDig ? Collections.emptyList() : out;
        index = 0;
        lastIndex = -1;
        stall = 0;
        planGoal = goal;
        replan = 20;
    }

    private static void step(Ctx c, it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap cost, Node from, BlockPos to, double base, BlockPos goal,
                             PriorityQueue<Node> open, it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap best) {
        int ticks = 0;
        int dug = 0;
        for (BlockPos cell : cells(from.pos, to)) {
            long key = cell.asLong();
            int t = cost.get(key);
            if (t == Integer.MIN_VALUE) {
                t = breakTicks(c, cell);
                cost.put(key, t);
            }
            if (t < 0) return;
            if (t > 0) dug++;
            ticks += t;
        }
        // Break time in "blocks walked" (8 ticks ~ a block), plus a little for the effort of digging at all.
        double g = from.g + base + ticks / 8.0 + dug * 0.6;
        if (best.get(to.asLong()) <= g) return;
        best.put(to.asLong(), g);
        open.add(new Node(to, from, g, g + h(to, goal) * hWeight));
    }

    private static boolean floor(ServerLevel lvl, BlockPos pos) {
        BlockState s = lvl.getBlockState(pos);
        if (s.getFluidState().is(FluidTags.LAVA) || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.CACTUS)) return false;
        return Nav.solid(lvl, pos);
    }

    private static BlockPos groundAt(ServerLevel level, BlockPos pos) {
        for (int i = 0; i < 3; i++) if (Nav.standable(level, pos.below(i))) return pos.below(i);
        return pos;
    }

    private static double h(BlockPos a, BlockPos b) {
        return Math.sqrt(a.distSqr(b));
    }
}
