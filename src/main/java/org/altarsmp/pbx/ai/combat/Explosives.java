package org.altarsmp.pbx.ai.combat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

import java.util.List;

/**
 * Crystal and anchor PvP. Crystals: break any crystal near the target, else
 * place one on obsidian beside them (placing the obsidian first if needed),
 * then pop it next tick. Anchors (outside the Nether only - that is when they
 * explode): place beside the target, charge with glowstone, detonate.
 * Never blows itself up without a totem or the health to take it.
 */
public final class Explosives {

    private int cooldown;
    private int anchorStep;
    private BlockPos anchorPos;

    public void reset() {
        cooldown = 0;
        anchorStep = 0;
        anchorPos = null;
    }

    private boolean selfSafe(Ctx c, Vec3 blast) {
        double d = c.self().position().distanceTo(blast);
        boolean totem = Gear.TOTEM.test(c.body.off());
        return d > 4.5 || (d > 2.5 && c.hp() > 12) || (totem && c.hp() > 8);
    }

    public boolean tick(Ctx c) {
        if (cooldown > 0) {
            cooldown--;
            return false;
        }
        if (c.dist > 6.5) return false;
        if (c.has(Style.CRYSTAL) && crystal(c)) return true;
        if (c.has(Style.ANCHOR) && anchor(c)) return true;
        return false;
    }

    // --- crystals ----------------------------------------------------------------------

    private boolean crystal(Ctx c) {
        // Pop an existing crystal near the target first.
        List<EndCrystal> crystals = c.level().getEntitiesOfClass(EndCrystal.class,
                c.target.getBoundingBox().inflate(5));
        for (EndCrystal crystal : crystals) {
            if (c.self().getEyePosition().distanceTo(crystal.position()) > 4.6) continue;
            if (!selfSafe(c, crystal.position())) continue;
            c.aim.snap(c.body, crystal.position().add(0, 0.5, 0));
            c.body.attack(crystal);
            cooldown = Math.max(0, Math.round(2 * c.d.utilityCooldown) - 1);
            return true;
        }
        if (!c.body.has(Gear.CRYSTAL)) return false;
        BlockPos base = findBase(c);
        if (base == null) {
            // Put obsidian down beside the target.
            if (!c.body.has(Gear.OBSIDIAN)) return false;
            BlockPos spot = obsidianSpot(c);
            if (spot == null || !c.body.equip(Gear.OBSIDIAN)) return false;
            if (org.altarsmp.pbx.ai.Build.place(c.body, spot, Gear.OBSIDIAN)) {
                cooldown = Math.round(2 * c.d.utilityCooldown);
                return true;
            }
            return false;
        }
        if (!selfSafe(c, Vec3.atCenterOf(base.above()))) return false;
        if (!c.body.equip(Gear.CRYSTAL)) return false;
        if (org.altarsmp.pbx.ai.Build.click(c.body, base, Direction.UP)) {
            cooldown = Math.round(1 * c.d.utilityCooldown);
            return true;
        }
        return false;
    }

    private BlockPos findBase(Ctx c) {
        Level level = c.level();
        BlockPos feet = c.target.blockPosition();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -1; dy <= 0; dy++) {
            BlockPos pos = feet.offset(dx, dy, dz);
            BlockState s = level.getBlockState(pos);
            if (!s.is(Blocks.OBSIDIAN) && !s.is(Blocks.BEDROCK)) continue;
            BlockPos up = pos.above();
            if (!level.getBlockState(up).isAir() || !level.getBlockState(up.above()).isAir()) continue;
            if (!level.getEntities(null, new AABB(up).expandTowards(0, 1, 0)).isEmpty()) continue;
            if (c.self().getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > 4.5) continue;
            double score = Vec3.atCenterOf(up).distanceTo(c.target.position())
                    - Vec3.atCenterOf(up).distanceTo(c.self().position()) * 0.5;
            if (score < bestScore) {
                bestScore = score;
                best = pos;
            }
        }
        return best;
    }

    private BlockPos obsidianSpot(Ctx c) {
        Level level = c.level();
        BlockPos feet = c.target.blockPosition();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            for (int ring = 1; ring <= 2; ring++) {
                BlockPos pos = feet.relative(d, ring);
                if (!level.getBlockState(pos).canBeReplaced() || !Nav.solid((net.minecraft.server.level.ServerLevel) level, pos.below())) continue;
                if (!level.getBlockState(pos.above()).isAir() || !level.getBlockState(pos.above(2)).isAir()) continue;
                if (!level.getEntities(null, new AABB(pos)).isEmpty()) continue;
                if (c.self().getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > 4.5) continue;
                double score = Vec3.atCenterOf(pos).distanceTo(c.target.position()) - Vec3.atCenterOf(pos).distanceTo(c.self().position()) * 0.4;
                if (score < bestScore) {
                    bestScore = score;
                    best = pos;
                }
            }
        }
        return best;
    }

    // --- anchors -------------------------------------------------------------------------

    private boolean anchor(Ctx c) {
        Level level = c.level();
        if (RespawnAnchorBlock.canSetSpawn((net.minecraft.server.level.ServerLevel) level, c.self().blockPosition())) return false;
        if (anchorPos != null) {
            BlockState s = level.getBlockState(anchorPos);
            if (!s.is(Blocks.RESPAWN_ANCHOR) || c.self().getEyePosition().distanceTo(Vec3.atCenterOf(anchorPos)) > 4.6) {
                anchorPos = null;
                anchorStep = 0;
                return false;
            }
            int charges = s.getValue(RespawnAnchorBlock.CHARGE);
            c.aim.snap(c.body, Vec3.atCenterOf(anchorPos));
            if (charges == 0) {
                if (!c.body.equip(Gear.GLOWSTONE)) return false;
                org.altarsmp.pbx.ai.Build.click(c.body, anchorPos, Direction.UP);
                cooldown = Math.round(2 * c.d.utilityCooldown);
                return true;
            }
            if (!selfSafe(c, Vec3.atCenterOf(anchorPos))) return false;
            // Detonate with anything that is not glowstone.
            if (Gear.GLOWSTONE.test(c.body.main())) c.body.equip(Gear.MELEE.or(Gear.TOTEM).or(s2 -> s2.isEmpty()));
            if (Gear.GLOWSTONE.test(c.body.main())) c.body.select((c.body.selected() + 1) % 9);
            org.altarsmp.pbx.ai.Build.click(c.body, anchorPos, Direction.UP);
            anchorPos = null;
            cooldown = Math.round(6 * c.d.utilityCooldown);
            return true;
        }
        if (!c.body.has(Gear.ANCHOR) || !c.body.has(Gear.GLOWSTONE)) return false;
        BlockPos spot = obsidianSpot(c);
        if (spot == null || !selfSafe(c, Vec3.atCenterOf(spot)) && c.hp() < 14) return false;
        if (!c.body.equip(Gear.ANCHOR)) return false;
        if (org.altarsmp.pbx.ai.Build.place(c.body, spot, Gear.ANCHOR)) {
            anchorPos = spot;
            cooldown = Math.round(2 * c.d.utilityCooldown);
            return true;
        }
        return false;
    }
}
