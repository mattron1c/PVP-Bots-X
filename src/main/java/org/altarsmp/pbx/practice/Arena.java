package org.altarsmp.pbx.practice;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * A temporary platform high above the player with invisible walls. It is only ever built where
 * there is nothing but air, and taking it down turns exactly that box back into air.
 */
public record Arena(ServerLevel level, BlockPos min, BlockPos max) {

    static final int HALF = 16, HEIGHT = 26;
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    /** @return the arena, or null when there is no empty box of sky above the player */
    static Arena build(ServerLevel level, BlockPos under, boolean blastProof) {
        int top = level.getMaxY() - HEIGHT - 2;
        for (int y = Math.max(under.getY() + 40, 160); y <= top; y += 12) {
            BlockPos min = new BlockPos(under.getX() - HALF, y, under.getZ() - HALF);
            BlockPos max = min.offset(HALF * 2, HEIGHT, HALF * 2);
            if (!empty(level, min, max)) continue;
            BlockState barrier = Blocks.BARRIER.defaultBlockState();
            BlockState a = (blastProof ? Blocks.OBSIDIAN : Blocks.DEEPSLATE_TILES).defaultBlockState();
            BlockState b = (blastProof ? Blocks.CRYING_OBSIDIAN : Blocks.POLISHED_BLACKSTONE).defaultBlockState();
            BlockState line = Blocks.SMOOTH_QUARTZ.defaultBlockState(), light = Blocks.SEA_LANTERN.defaultBlockState();
            for (BlockPos p : BlockPos.betweenClosed(min, max)) {
                int x = p.getX() - min.getX(), h = p.getY() - y, z = p.getZ() - min.getZ();
                boolean edge = x == 0 || z == 0 || x == HALF * 2 || z == HALF * 2;
                if (h == 0) level.setBlock(p, barrier, QUIET);
                else if (h == 1) {
                    double r = Math.hypot(x - HALF, z - HALF);
                    boolean corner = (x == 4 || x == HALF * 2 - 4) && (z == 4 || z == HALF * 2 - 4);
                    BlockState s = corner && !blastProof ? light : edge || (r > 5.5 && r < 6.5 && !blastProof) ? line
                            : ((x >> 1) + (z >> 1)) % 2 == 0 ? a : b;
                    level.setBlock(p, blastProof && s == line ? a : s, QUIET);
                } else if (edge) level.setBlock(p, barrier, QUIET);
            }
            return new Arena(level, min, max);
        }
        return null;
    }

    private static boolean empty(ServerLevel level, BlockPos min, BlockPos max) {
        for (BlockPos p : BlockPos.betweenClosed(min, max)) if (!level.getBlockState(p).isAir()) return false;
        return true;
    }

    /** Where fighters start: opposite sides, facing each other. */
    Vec3 corner(double angle, double distance) {
        return new Vec3(min.getX() + HALF + 0.5 + Math.cos(angle) * distance, min.getY() + 2, min.getZ() + HALF + 0.5 + Math.sin(angle) * distance);
    }

    boolean inside(Vec3 p) {
        return p.x > min.getX() && p.z > min.getZ() && p.x < max.getX() + 1 && p.z < max.getZ() + 1 && p.y > min.getY() && p.y < max.getY() + 40;
    }

    /** Between rounds: webs, water, obsidian, lost items and arrows go; the floor is made whole. */
    void sweep() {
        BlockState air = Blocks.AIR.defaultBlockState();
        for (BlockPos p : BlockPos.betweenClosed(min.offset(1, 2, 1), max.offset(-1, 0, -1))) {
            if (!level.getBlockState(p).isAir()) level.setBlock(p, air, QUIET);
        }
        for (Entity e : level.getEntities((Entity) null, box(), e -> !(e instanceof Player))) e.discard();
    }

    void remove() {
        sweep();
        remove(level, min, max);
    }

    static void remove(ServerLevel level, BlockPos min, BlockPos max) {
        BlockState air = Blocks.AIR.defaultBlockState();
        for (BlockPos p : BlockPos.betweenClosed(min, max)) {
            if (!level.getBlockState(p).isAir()) level.setBlock(p, air, QUIET);
        }
    }

    private AABB box() {
        return new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
    }
}
