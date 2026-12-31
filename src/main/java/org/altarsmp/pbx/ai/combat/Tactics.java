package org.altarsmp.pbx.ai.combat;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Aim;
import org.altarsmp.pbx.ai.Build;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

/**
 * Plays rather than reflexes: pearls, every cobweb trick, lava, wind-charge
 * escapes and the mace counter.
 *
 * <ul>
 *   <li><b>Mace counter</b>: web over our head, shield, or sidestep a falling mace user.</li>
 *   <li><b>Foot web</b>: web the target's feet so they can't move or jump-crit.</li>
 *   <li><b>Head web</b>: a pressure plate or button in their feet block, then a
 *       web on their head. The plate fills the space they would water or web
 *       themselves out of, and the web holds them while we hit their legs.</li>
 *   <li><b>Bubble web</b>: when nearly dead, centre in a block, web our own feet
 *       and head and heal inside. Melee crosshairs stop on the web outline, so
 *       nobody can hit us until they cut through.</li>
 *   <li><b>Web cutting</b>: stuck in someone else's web - cut it with a sword or
 *       shears (or pearl out if they are on top of us).</li>
 * </ul>
 */
public final class Tactics {

    private int pearlCooldown;
    private int webCooldown;
    private int headWebCooldown;
    private int lavaCooldown;
    private int windEscapeCooldown;
    private int dodgeTicks;
    private int dodgeDir = 1;

    // head web state
    private int headWebStep;
    private BlockPos headWebFeet;
    private int headWebTimeout;

    // bubble web state
    private int bubbleStep;
    private int bubbleTicks;
    private BlockPos bubbleFeet;

    // lava state
    private BlockPos lavaAt;
    private int lavaTimer;

    // web decisions: about once a second, not a dice roll every tick
    private int webThink;
    private int headThink;
    private int wallThink;
    private int wallWebCooldown;
    private BlockPos wallWeb;
    private int wallWebTicks;

    public void timers() {
        if (pearlCooldown > 0) pearlCooldown--;
        if (webCooldown > 0) webCooldown--;
        if (headWebCooldown > 0) headWebCooldown--;
        if (lavaCooldown > 0) lavaCooldown--;
        if (windEscapeCooldown > 0) windEscapeCooldown--;
        if (dodgeTicks > 0) dodgeTicks--;
        if (headWebTimeout > 0 && --headWebTimeout == 0) headWebStep = 0;
        if (webThink > 0) webThink--;
        if (headThink > 0) headThink--;
        if (wallThink > 0) wallThink--;
        if (wallWebCooldown > 0) wallWebCooldown--;
        if (wallWebTicks > 0 && --wallWebTicks == 0) wallWeb = null;
    }

    public void reset() {
        dodgeTicks = 0;
        headWebStep = 0;
        bubbleStep = 0;
        bubbleFeet = null;
        lavaAt = null;
        wallWeb = null;
        wallWebTicks = 0;
        pearlLanding = null;
        pearlLandingTicks = 0;
    }

    /** Someone stood in a web (feet or head) - slowed, can't crit: a free moment to heal or hit. */
    public static boolean webbed(LivingEntity e) {
        var lvl = e.level();
        BlockPos feet = e.blockPosition();
        return lvl.getBlockState(feet).is(Blocks.COBWEB) || lvl.getBlockState(feet.above()).is(Blocks.COBWEB);
    }

    public boolean bubbled() {
        return bubbleStep >= 3;
    }

    /** An enemy is coming down on us with a mace. */
    public static boolean incomingSmash(Ctx c, LivingEntity enemy) {
        if (enemy == null) return false;
        double dy = enemy.getY() - c.self().getY();
        double flat = Math.hypot(enemy.getX() - c.self().getX(), enemy.getZ() - c.self().getZ());
        Vec3 v = enemy.getKnownMovement();
        return dy > 2.5 && flat < 4.5 && v.y < -0.25 && enemy.fallDistance > 1.5
                && Gear.MACE.test(enemy.getMainHandItem()) && !enemy.isFallFlying();
    }

    // --- mace counter ------------------------------------------------------------------------

    /** @return true if the counter owns movement this tick */
    public boolean maceCounter(Ctx c, Melee melee) {
        if (!c.has(Style.MACE_COUNTER)) return false;
        if (dodgeTicks > 0) {
            dodge(c);
            return true;
        }
        if (!incomingSmash(c, c.target) || !c.chance(c.d.shieldSkill)) return false;
        double dy = c.target.getY() - c.self().getY();
        // 1. Web the space they fall through while there is still time for it to matter.
        if (c.has(Style.COBWEB) && webCooldown == 0 && dy > 3 && c.body.has(Gear.COBWEB)) {
            BlockPos head = c.self().blockPosition().above(2);
            if (c.level().getBlockState(head).isAir() && Build.place(c.body, head, Gear.COBWEB)) {
                webCooldown = c.ticksScaled(20);
                c.brain.note("webbed a mace diver");
                return true;
            }
        }
        // 2. Shield up.
        if (c.has(Style.USE_SHIELD) && melee.raiseShield(c)) {
            c.aim.at(c.body, c.target, c.d);
            return true;
        }
        // 3. Get out from under them.
        dodgeTicks = 8;
        dodgeDir = c.chance(0.5f) ? 1 : -1;
        dodge(c);
        return true;
    }

    private void dodge(Ctx c) {
        Vec3 to = c.target.position().subtract(c.self().position());
        double px = -to.z * dodgeDir, pz = to.x * dodgeDir;
        if (Math.abs(px) + Math.abs(pz) < 0.1) {
            px = dodgeDir;
            pz = 0;
        }
        c.body.moveToward(px, pz, 1f);
        c.body.sprint(true);
        c.aim.at(c.body, c.target, c.d);
    }

    // --- pearls ---------------------------------------------------------------------------------

    /** Pearl in from far away, or out when retreating. @return true if thrown */
    public boolean pearl(Ctx c, boolean escape) {
        if (!c.has(Style.PEARL) || pearlCooldown > 0 || !c.body.has(Gear.PEARL)) return false;
        if (c.self().getCooldowns().isOnCooldown(new ItemStack(Items.ENDER_PEARL))) return false;
        Vec3 eye = c.self().getEyePosition();
        Vec3 goal;
        if (escape) {
            Vec3 away = c.self().position().subtract(c.target.position());
            away = new Vec3(away.x, 0, away.z);
            if (away.lengthSqr() < 0.01) away = new Vec3(1, 0, 0);
            goal = c.self().position().add(away.normalize().scale(22));
        } else {
            if (c.dist < 16 || c.dist > 45) return false;
            // Aggro pearl only when it pays: a pop or kill is on, we hold a big health lead (or are
            // playing aggressive), or walking over would take far too long.
            float them = c.target.getHealth() + c.target.getAbsorptionAmount();
            float us = c.hp() + c.self().getAbsorptionAmount();
            if (!(them <= 8 || us - them >= 8 || c.dist > 26 || c.brain.aggression() > 0.35f)) return false;
            goal = c.target.position().add(c.target.getKnownMovement().scale(c.dist / 1.5));
        }
        double dx = goal.x - eye.x, dz = goal.z - eye.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float pitch = Aim.ballisticPitch(h, goal.y - eye.y, 1.5, 0.03);
        if (Float.isNaN(pitch)) pitch = -35f;
        // A pearl thrown from inside a web still flies; make sure the first block isn't a wall.
        if (!c.body.equip(Gear.PEARL)) return false;
        c.body.look((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0), pitch);
        c.body.use(InteractionHand.MAIN_HAND);
        pearlCooldown = c.ticksScaled(escape ? 60 : 100);
        c.brain.note(escape ? "pearled out" : "pearled in");
        return true;
    }

    private Vec3 pearlLanding;
    private int pearlLandingTicks;
    private int pearlScan;

    /**
     * They threw a pearl: work out where it comes down and be there when they do - running if it is
     * close, on our own pearl if it is far. Good players punish the landing before the other has turned round.
     * @return true while it owns the feet
     */
    public boolean pearlCatch(Ctx c) {
        if (!c.has(Style.PEARL_CATCH) || c.d.combo < 0.55f) return false;
        if (pearlLandingTicks > 0 && --pearlLandingTicks == 0) pearlLanding = null;
        if (pearlLanding == null && --pearlScan <= 0) {
            pearlScan = 4;
            for (var pearl : org.altarsmp.pbx.ai.Crowd.of(c.level()).pearls()) {
                if (pearl.getOwner() != c.target) continue;
                Vec3 at = landingOf(c, pearl);
                if (at == null || at.distanceTo(c.target.position()) < 5) continue;
                pearlLanding = at;
                pearlLandingTicks = 50;
                if (c.has(Style.PEARL) && at.distanceTo(c.self().position()) > 13 && pearlTo(c, at)) {
                    c.brain.note("pearled after " + c.target.getName().getString());
                    return true;
                }
                c.brain.note("running to their pearl");
                break;
            }
        }
        if (pearlLanding == null) return false;
        // They are there (or close enough to just fight).
        if (c.dist < 4.5 || c.self().position().distanceTo(pearlLanding) < 2.5) {
            pearlLanding = null;
            pearlLandingTicks = 0;
            return false;
        }
        c.nav.moveTo(c.body, pearlLanding, true, false);
        c.aim.at(c.body, pearlLanding.add(0, 1, 0), c.d);
        c.body.sprint(true);
        if (c.self().onGround() && c.self().isSprinting() && c.has(Style.SPRINT_JUMP)) c.body.jump();
        return true;
    }

    /** Plays a pearl's flight forward until it hits something. */
    private static Vec3 landingOf(Ctx c, net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl pearl) {
        Vec3 at = pearl.position(), v = pearl.getDeltaMovement();
        for (int i = 0; i < 90; i++) {
            Vec3 next = at.add(v);
            if (next.y < c.level().getMinY()) return null;
            if (Nav.solid(c.level(), BlockPos.containing(next))) return at;
            at = next;
            v = v.scale(0.99).add(0, -0.03, 0);
        }
        return at;
    }

    /** Throws our pearl at a spot. */
    private boolean pearlTo(Ctx c, Vec3 goal) {
        if (pearlCooldown > 0 || !c.body.has(Gear.PEARL)
                || c.self().getCooldowns().isOnCooldown(new ItemStack(Items.ENDER_PEARL))) return false;
        Vec3 eye = c.self().getEyePosition();
        double dx = goal.x - eye.x, dz = goal.z - eye.z;
        float pitch = Aim.ballisticPitch(Math.hypot(dx, dz), goal.y - eye.y, 1.5, 0.03);
        if (Float.isNaN(pitch) || !c.body.equip(Gear.PEARL)) return false;
        c.body.look((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0), pitch);
        c.body.use(InteractionHand.MAIN_HAND);
        pearlCooldown = c.ticksScaled(60);
        return true;
    }

    /** Nothing else gets us to them: throw one whatever the situation. */
    public boolean desperatePearl(Ctx c) {
        if (!c.has(Style.PEARL) || c.dist < 7 || c.dist > 50) return false;
        if (!pearlTo(c, c.target.position())) return false;
        c.brain.note("no way through - pearling over");
        return true;
    }

    // --- webs -----------------------------------------------------------------------------------

    /**
     * Stuck in a web we didn't place: pearl out if the enemy is right on us and
     * we are hurt, otherwise cut it. @return true if this owns the tick
     */
    public boolean escapeWeb(Ctx c) {
        BlockPos web = c.build.webOnSelf(c.self());
        if (web == null) {
            if (c.build.miningWeb(c.level()) && !bubbled()) c.build.stopMining(c.self());
            return false;
        }
        if (bubbled() || (bubbleStep > 0 && web.equals(bubbleFeet))) return false;
        if (c.target != null && c.dist < 3.5 && c.hp() < 10 && pearl(c, true)) return true;
        c.body.stop();
        c.build.mine(c.body, web);
        c.brain.note("cutting a web");
        return true;
    }

    /**
     * Web the target's feet - with a reason, like a player does it: their
     * shield just broke (stun web), they are rushing us, or we want room to
     * heal. Decided about once a second, and two webs are kept back for a
     * bubble.
     */
    public boolean webTarget(Ctx c) {
        if (!c.has(Style.COBWEB) || c.dist > 4.2 || c.dist < 1.2 || !c.body.has(Gear.COBWEB)) return false;
        if (webbed(c.target) || Melee.headWebbed(c)) return false;
        // Stun web: their shield was just disabled - no momentum, no block. Web them now.
        boolean stun = Melee.shieldDisabled(c.target) && c.target instanceof net.minecraft.world.entity.player.Player pl
                && pl.getCooldowns().getCooldownPercent(new ItemStack(Items.SHIELD), 0f) > 0.75f;
        boolean running = !stun && c.has(Style.WEB_RUNNERS) && webCooldown == 0 && c.dist > 1.8 && c.target.isSprinting() && runningAway(c);
        if (stun) {
            if (webCooldown >= 60) return false;
        } else if (running) {
            // They turned to run: a web in the next block stops them dead.
            if (webThink > 0 || !c.chance(0.25f + c.d.combo * 0.6f)) {
                webThink = Math.max(webThink, 8);
                return false;
            }
            Vec3 v = c.target.getKnownMovement();
            BlockPos next = BlockPos.containing(c.target.position().add(v.x * 3, 0.1, v.z * 3));
            if (c.level().getBlockState(next).canBeReplaced() && Build.place(c.body, next, Gear.COBWEB)) {
                webCooldown = c.ticksScaled(100);
                c.brain.note("webbed them as they ran");
                return true;
            }
        } else {
            if (webCooldown > 0 || webThink > 0 || !c.target.onGround()) return false;
            webThink = 20;
            if (c.has(Style.BUBBLE_WEB) && c.body.count(Items.COBWEB) <= 2) return false;
            Vec3 v = c.target.getKnownMovement();
            Vec3 toUs = c.self().position().subtract(c.target.position());
            boolean rushing = c.target.isSprinting() && v.x * toUs.x + v.z * toUs.z > 0;
            boolean wantRoom = c.hp() <= c.d.gappleBelow + 4 && c.body.has(Gear.GAPPLE);
            float p = 0.1f + c.d.combo * 0.15f + (rushing ? 0.2f : 0) + (wantRoom ? 0.35f : 0);
            if (!c.chance(p)) return false;
        }
        BlockPos feet = c.target.blockPosition();
        BlockState s = c.level().getBlockState(feet);
        if (s.is(Blocks.COBWEB) || !s.canBeReplaced()) return false;
        if (Build.place(c.body, feet, Gear.COBWEB)) {
            webCooldown = c.ticksScaled(160);
            c.brain.note((stun ? "stun-webbed " : "webbed ") + c.target.getName().getString());
            return true;
        }
        return false;
    }

    private static boolean runningAway(Ctx c) {
        Vec3 v = c.target.getKnownMovement(), away = c.target.position().subtract(c.self().position());
        double len = Math.hypot(away.x, away.z), sp = Math.hypot(v.x, v.z);
        return sp > 0.12 && len > 0.3 && (v.x * away.x + v.z * away.z) / (len * sp) > 0.7;
    }

    /** The web cell we are knocking them into (wall web), or null. */
    public BlockPos wallWebCell() {
        return wallWeb;
    }

    /**
     * Wall web: a web hung on the side of a wall at head height, one block
     * behind them, with the floor under it open. A sprint hit sends them into
     * the wall; they stop in that column with their head in the web and their
     * feet free - a head web without the plate. Brain lines us up opposite the
     * web, Melee sprint-hits, then crouches and hits their feet.
     * @return true if it placed the web this tick
     */
    public boolean wallWeb(Ctx c) {
        if (wallWeb != null) {
            if (!c.level().getBlockState(wallWeb).is(Blocks.COBWEB) || Melee.headWebbed(c)
                    || c.target.position().distanceTo(Vec3.atCenterOf(wallWeb)) > 3.5) {
                wallWeb = null;
                wallWebTicks = 0;
            }
            return false;
        }
        if (!c.has(Style.WALL_WEB) || !c.has(Style.COBWEB) || wallWebCooldown > 0 || wallThink > 0) return false;
        if (!c.body.has(Gear.COBWEB) || c.dist > 4.3 || c.dist < 1.6 || !c.target.onGround() || Math.abs(c.dy) > 0.6) return false;
        if (webbed(c.target) || Melee.headWebbed(c)) return false;
        wallThink = 15;
        if (!c.chance(0.25f + c.d.combo * 0.45f)) return false;
        var lvl = c.level();
        BlockPos feet = c.target.blockPosition();
        Vec3 away = c.target.position().subtract(c.self().position());
        double len = Math.hypot(away.x, away.z);
        if (len < 0.1) return false;
        BlockPos best = null;
        double bestScore = 0;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            double along = (d.getStepX() * away.x + d.getStepZ() * away.z) / len;
            if (along < 0.35) continue;                  // only a wall our hit pushes them toward
            BlockPos gap = feet.relative(d), cell = gap.above();
            if (!lvl.getBlockState(gap).isAir() || !lvl.getBlockState(cell).isAir()) continue;
            if (!Nav.solid(lvl, gap.below())) continue;            // floor: they stand there, feet in the open
            if (!Nav.solid(lvl, gap.relative(d)) || !Nav.solid(lvl, cell.relative(d))) continue;  // the wall stops them
            if (Build.placement(c.self(), cell) == null) continue;
            if (along > bestScore) {
                bestScore = along;
                best = cell;
            }
        }
        if (best == null || !Build.place(c.body, best, Gear.COBWEB)) return false;
        wallWeb = best;
        wallWebTicks = 50;
        wallWebCooldown = c.ticksScaled(200);
        webCooldown = Math.max(webCooldown, 40);
        c.brain.note("hung a web on the wall behind " + c.target.getName().getString());
        return true;
    }

    /**
     * Head web: plate/button into their feet block, then a web into their head
     * block on top of it. Two ticks, like a player doing it by hand.
     * @return true while it owns the hands
     */
    public boolean headWeb(Ctx c) {
        if (!c.has(Style.HEAD_WEB) || !c.has(Style.COBWEB)) return false;
        if (headWebStep == 0) {
            if (headWebCooldown > 0 || headThink > 0 || c.dist > 4.0 || c.dist < 1.5 || !c.target.onGround()) return false;
            if (webbed(c.target)) return false;
            headThink = 20;
            if (!c.body.has(Gear.COBWEB) || !c.body.has(Gear.PLATE) || !c.chance(0.35f * c.d.combo + 0.1f)) return false;
            BlockPos feet = c.target.blockPosition();
            BlockPos head = feet.above();
            BlockState fs = c.level().getBlockState(feet), hs = c.level().getBlockState(head);
            if (!hs.isAir()) return false;
            if (!fs.isAir() && !Gear.PLATE.test(new ItemStack(fs.getBlock().asItem()))) return false;
            if (!c.level().getBlockState(feet.below()).isFaceSturdy(c.level(), feet.below(), net.minecraft.core.Direction.UP)) return false;
            headWebFeet = feet;
            headWebTimeout = 10;
            if (fs.isAir()) {
                if (!Build.place(c.body, feet, Gear.PLATE)) {
                    headWebCooldown = 20;
                    return false;
                }
            }
            headWebStep = 1;
            return true;
        }
        // Step 2: the web on their head, if they are still standing there.
        headWebStep = 0;
        headWebCooldown = c.ticksScaled(200);
        if (headWebFeet == null || !c.target.blockPosition().equals(headWebFeet)) return false;
        BlockPos head = headWebFeet.above();
        if (Build.place(c.body, head, Gear.COBWEB)) {
            c.brain.note("head-webbed " + c.target.getName().getString());
            return true;
        }
        return false;
    }

    /**
     * Bubble web: low health, enemy close, two webs - centre up, web the feet,
     * web the head, then sit tight and heal (Survival handles the eating).
     * @return true while it owns movement
     */
    public boolean bubbleWeb(Ctx c, boolean canHeal, boolean eating) {
        if (!c.has(Style.BUBBLE_WEB) || !c.has(Style.COBWEB)) return false;
        var self = c.self();
        if (bubbleStep == 0) {
            if (c.target == null || c.hp() > 6 || c.dist > 6 || !self.onGround() || self.isInWater()) return false;
            if (c.body.count(Items.COBWEB) < 2 || !canHeal || !c.chance(c.d.combo)) return false;
            bubbleFeet = self.blockPosition();
            BlockState f = c.level().getBlockState(bubbleFeet), h = c.level().getBlockState(bubbleFeet.above());
            if (!f.canBeReplaced() || !h.canBeReplaced()) return false;
            c.build.ownWebs.clear();
            bubbleStep = 1;
            bubbleTicks = 0;
            c.brain.note("bubble-webbing");
        }
        bubbleTicks++;
        if (bubbleTicks > 220 || !self.blockPosition().equals(bubbleFeet) && bubbleStep < 3) {
            // Knocked out of position or took too long: abandon - and forget the webs, or we would
            // sit in our own web for good (webs that count as ours are never cut).
            bubbleStep = 0;
            c.build.ownWebs.clear();
            return false;
        }
        switch (bubbleStep) {
            case 1 -> {
                // Centre in the block so the whole hitbox sits inside the webs.
                Vec3 centre = Vec3.atBottomCenterOf(bubbleFeet);
                double dx = centre.x - self.getX(), dz = centre.z - self.getZ();
                if (Math.abs(dx) > 0.12 || Math.abs(dz) > 0.12) {
                    c.body.moveToward(dx, dz, 0.4f);
                    c.body.sprint(false);
                    c.body.sneak(true);       // sneaking keeps us from sliding off the block
                    return true;
                }
                c.body.stop();
                c.body.sneak(false);
                if (Build.place(c.body, bubbleFeet, Gear.COBWEB)) {
                    c.build.ownWebs.add(bubbleFeet);
                    bubbleStep = 2;
                }
                return true;
            }
            case 2 -> {
                c.body.stop();
                BlockPos head = bubbleFeet.above();
                if (Build.place(c.body, head, Gear.COBWEB)) {
                    c.build.ownWebs.add(head);
                    bubbleStep = 3;
                    c.brain.note("bubble-webbed, healing");
                }
                return true;
            }
            default -> {
                c.body.stop();
                if (eating) return true;                  // never cancel the gapple to patch a web
                // Rebuild if they cut a web; leave once healed.
                for (BlockPos w : new BlockPos[]{bubbleFeet, bubbleFeet.above()}) {
                    if (!c.level().getBlockState(w).is(Blocks.COBWEB) && c.level().getBlockState(w).canBeReplaced()
                            && c.body.has(Gear.COBWEB)) {
                        Build.place(c.body, w, Gear.COBWEB);
                        return true;
                    }
                }
                if (c.hp() >= 16 || (!canHeal && bubbleTicks > 80) || bubbleTicks > 160) {
                    // Cut our way out through the head web and go back to fighting.
                    BlockPos head = bubbleFeet.above();
                    if (c.level().getBlockState(head).is(Blocks.COBWEB)) {
                        c.build.mine(c.body, head);
                        return true;
                    }
                    c.build.ownWebs.clear();
                    bubbleStep = 0;
                    return false;
                }
                if (c.target != null) c.aim.at(c.body, c.target, c.d);
                return true;
            }
        }
    }

    // --- lava -----------------------------------------------------------------------------------

    /**
     * UHC-style lava: pour it at their feet from a safe step away, then scoop it
     * back up a moment later so it doesn't flood the fight (or us).
     * @return true if it used the hands this tick
     */
    public boolean lava(Ctx c) {
        if (lavaAt != null) {
            if (--lavaTimer <= 0 || c.self().position().distanceTo(Vec3.atCenterOf(lavaAt)) < 1.8) {
                BlockPos at = lavaAt;
                lavaAt = null;
                if (c.level().getBlockState(at).is(Blocks.LAVA) && c.body.equip(Gear.EMPTY_BUCKET)
                        && c.self().getEyePosition().distanceTo(Vec3.atCenterOf(at)) <= Build.REACH) {
                    c.aim.snap(c.body, Vec3.atCenterOf(at));
                    c.body.use(InteractionHand.MAIN_HAND);
                    return true;
                }
            }
            return false;
        }
        if (!c.has(Style.LAVA) || lavaCooldown > 0 || !c.body.has(Gear.LAVA_BUCKET)) return false;
        if (c.dist < 2.6 || c.dist > 4.2 || Math.abs(c.dy) > 1 || c.target.fireImmune()
                || c.target.hasEffect(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE)
                || c.level().dimension() == net.minecraft.world.level.Level.NETHER || !c.chance(0.2f)) return false;
        BlockPos feet = c.target.blockPosition();
        if (!c.level().getBlockState(feet).isAir()) return false;
        if (!Nav.solid(c.level(), feet.below())) return false;
        if (!c.body.equip(Gear.LAVA_BUCKET)) return false;
        // Aim at the top of the block under their feet; the bucket raytraces from our view.
        c.aim.snap(c.body, Vec3.atCenterOf(feet.below()).add(0, 0.5, 0));
        if (c.body.use(InteractionHand.MAIN_HAND)) {
            lavaAt = feet;
            lavaTimer = 30;
            lavaCooldown = c.ticksScaled(200);
            c.brain.note("lava'd " + c.target.getName().getString());
            return true;
        }
        return false;
    }

    // --- wind-charge escape ------------------------------------------------------------------

    /**
     * Retreating with a wind charge: jump and fire it at the ground behind us,
     * which launches us up and away far faster than running.
     */
    public boolean windEscape(Ctx c) {
        if (!c.has(Style.WIND_KNOCKBACK) || windEscapeCooldown > 0 || c.target == null || c.dist > 6) return false;
        if (!c.body.has(Gear.WIND_CHARGE) || c.self().getCooldowns().isOnCooldown(new ItemStack(Items.WIND_CHARGE))) return false;
        var self = c.self();
        if (self.onGround()) {
            c.body.jump();
            return false;
        }
        if (self.getDeltaMovement().y < 0.1 || !c.body.equip(Gear.WIND_CHARGE)) return false;
        Vec3 away = self.position().subtract(c.target.position());
        // Face them and fire at the ground between us: the burst throws us backwards, away from them.
        float yaw = (float) (Math.toDegrees(Math.atan2(-away.z, -away.x)) - 90.0);
        c.body.look(yaw, 70f);
        if (c.body.use(InteractionHand.MAIN_HAND)) {
            windEscapeCooldown = c.ticksScaled(80);
            c.brain.note("wind-charged away");
            return true;
        }
        return false;
    }
}
