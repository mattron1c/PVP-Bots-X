package org.altarsmp.pbx.ai.mission;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Build;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Dig;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.ai.life.Life;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

import java.util.UUID;

/**
 * One bot's part in its sub-team's mission: getting there in the chosen
 * travel style (in formation behind its leader, or flat out), waiting at the
 * stage point, then the job itself - pushing in and breaching walls, holding a
 * post facing out, walking the patrol route, keeping its place in a sweep
 * line, building its stretch of wall, or gathering inside the area.
 *
 * Fights are still the Brain's: mission enemies are fed to it as threats,
 * and this only runs on ticks with nobody to fight.
 */
public final class MissionAgent {

    private int patrolIdx = -1;
    private int climbY = Integer.MIN_VALUE;
    private Direction climbDir = Direction.NORTH;
    private BlockPos climbFrom;
    private int climbTicks;
    private int stuckTicks;
    private int pearlCooldown;
    private int pauseTicks;
    private int pauseCooldown = 100;
    private int waitTicks;
    private double looseAngle = Double.NaN, looseRadius;
    private int looseTimer;
    private String note = "";
    private Vec3 lastPos = Vec3.ZERO;
    private Vec3 wpCache, wpGoal;

    public void reset() {
        patrolIdx = -1;
        climbY = Integer.MIN_VALUE;
        stuckTicks = 0;
        wpCache = null;
        wpGoal = null;
        pauseTicks = 0;
        note = "";
    }

    /** What the bot is doing for its mission ("marching to X", "on post"...). */
    public String describe() {
        return note;
    }

    public static boolean assigned(Bot b) {
        return Missions.assignment(b) != null;
    }

    private static double flat(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    /** @return true if the mission used the body this tick */
    public boolean tick(Ctx c, Life life, Dig dig) {
        Missions.Assignment as = Missions.assignment(c.bot);
        if (as == null) {
            note = "";
            return false;
        }
        if (pearlCooldown > 0) pearlCooldown--;
        var p = c.self();
        Mission m = as.mission();
        Area a = as.area();
        SubTeam st = as.sub();
        if (!a.dim.equals(p.level().dimension().identifier().toString())) {
            note = "mission is in another dimension";
            return false;
        }
        // Stuck bookkeeping for breaching.
        if (p.position().distanceToSqr(lastPos) < 0.003) stuckTicks++;
        else stuckTicks = Math.max(0, stuckTicks - 3);
        lastPos = p.position();

        // Supplies for a mate come first between fights.
        if (deliver(c)) return true;

        boolean stealthy = m.type == MissionType.STEALTH && !m.go && a.outside(p.position()) < 48;
        switch (m.phase) {
            case RETURN -> {
                Vec3 home = c.bot.home == null || c.bot.home.equals(Vec3.ZERO) ? a.centre() : c.bot.home;
                if (flat(p.position(), home) < 3) {
                    c.body.stop();
                    note = "home";
                    return false;
                }
                note = "heading home";
                travel(c, home, m, st, as.slot(), dig);
                return true;
            }
            case TRAVEL, STAGE -> {
                if (st.stage == null) return false;
                if (flat(p.position(), st.stage) > (m.type == MissionType.STEALTH ? 4 : 6)) {
                    note = (stealthy ? "sneaking to " : travelWord(m.travel) + " to ") + a.name;
                    travel(c, st.stage, m, st, as.slot(), dig);
                    if (stealthy) sneak(c);
                    return true;
                }
                // At the stage point: wait for the others, facing the objective.
                note = st.ready ? "in position" : "waiting for the group";
                waitAt(c, st.stage, a.centre(), as.slot(), stealthy);
                return true;
            }
            default -> {
            }
        }
        // EXECUTE / SECURED
        switch (m.type) {
            case SIEGE, STEALTH, RAID -> {
                if (m.phase == Mission.Phase.SECURED) return holdPost(c, a, m, as, dig, "holding " + a.name);
                if (st.role == SubTeam.Role.OVERWATCH && st.stage != null) {
                    // Archers stay back on the stage point and shoot what the Brain finds.
                    note = "overwatch";
                    if (flat(p.position(), st.stage) > 4) travel(c, st.stage, m, st, as.slot(), dig);
                    else waitAt(c, st.stage, a.centre(), as.slot(), false);
                    return true;
                }
                if (m.type == MissionType.RAID && a.contains(p.position(), 0) && m.enemies.isEmpty() && life.tick(c, true)) {
                    note = "looting";
                    return true;
                }
                Vec3 goal = nearestEnemy(c, m);
                if (goal == null) goal = a.contains(p.position(), 0) ? sweepInside(c, a) : a.centre();
                note = goal == null ? "clearing" : m.enemies.isEmpty() ? "pushing in" : "going for them";
                if (goal == null) return false;
                if (m.type == MissionType.STEALTH && !p.isSprinting() && c.target == null && m.enemies.isEmpty()) sneak(c);
                push(c, goal, dig, st.role == SubTeam.Role.ENGINEER);
                return true;
            }
            case PROTECT -> {
                return holdPost(c, a, m, as, dig, isOnDuty(m, st) ? "on post" : "off shift");
            }
            case FORTIFY -> {
                if (st.role == SubTeam.Role.GUARD || m.phase == Mission.Phase.SECURED) return holdPost(c, a, m, as, dig, "guarding the wall");
                return build(c, a, m, life, dig);
            }
            case PATROL -> {
                return patrol(c, a, m, st, as.slot(), dig);
            }
            case HUNT -> {
                Vec3 spot = Missions.sweepSpot(m, a, c.bot, c.level());
                note = "sweeping";
                if (flat(p.position(), spot) > 1.5) push(c, spot, dig, false);
                else {
                    c.body.stop();
                    scan(c, spot.add(m.sweepDir * (a.sizeX() >= a.sizeZ() ? 1 : 0), 0, m.sweepDir * (a.sizeX() >= a.sizeZ() ? 0 : 1)), 60);
                }
                return true;
            }
            case GATHER -> {
                if (!a.contains(p.position(), 0)) {
                    note = "going to gather";
                    travel(c, a.centre(), m, st, as.slot(), dig);
                    return true;
                }
                note = "gathering";
                if (life.tick(c, true)) return true;
                if (!life.hobby() && life.startHobby(c)) return true;
                Vec3 r = sweepInside(c, a);
                if (r != null) c.nav.moveTo(c.body, r, false, true);
                return true;
            }
        }
        return false;
    }

    private static String travelWord(Travel t) {
        return switch (t) {
            case FRANTIC -> "rushing";
            case MARCH -> "marching";
            case TACTICAL -> "moving";
            case LEISURE -> "strolling";
        };
    }

    private static boolean isOnDuty(Mission m, SubTeam st) {
        return st.role == SubTeam.Role.GUARD || (st.role == SubTeam.Role.SHIFT_A) != m.shiftB;
    }

    // --- travel -----------------------------------------------------------------------------------------

    /**
     * Gets the bot toward {@code dest} in the mission's travel style. Leaders
     * pick the route; members keep their formation slot behind the leader.
     */
    private void travel(Ctx c, Vec3 dest, Mission m, SubTeam st, int slot, Dig dig) {
        var p = c.self();
        Travel mode = m.travel;
        if (mode == Travel.FRANTIC) {
            frantic(c, dest, dig);
            return;
        }
        Bot leader = Missions.leaderOf(st);
        boolean lead = leader == null || leader == c.bot || !leader.alive() || leader.entity().level() != p.level()
                || flat(leader.entity().position(), dest) < 6;
        if (lead) {
            leadTo(c, dest, m, st, dig);
            return;
        }
        Vec3 lp = leader.entity().position();
        if (flat(p.position(), lp) > 40) {
            go(c, lp, true, dig, true);
            return;
        }
        Vec3 h = st.heading.lengthSqr() < 1.0E-4 ? leader.entity().getLookAngle() : st.heading;
        h = new Vec3(h.x, 0, h.z);
        if (h.lengthSqr() < 1.0E-4) h = new Vec3(0, 0, 1);
        h = h.normalize();
        Vec3 side = new Vec3(-h.z, 0, h.x);
        int k = Math.max(0, slot - 1);
        Vec3 spot;
        switch (mode) {
            case MARCH -> {
                int row = k / 2 + 1;
                spot = lp.subtract(h.scale(row * 2.2)).add(side.scale(k % 2 == 0 ? -1.1 : 1.1));
            }
            case TACTICAL -> {
                int row = k / 2 + 1;
                spot = lp.subtract(h.scale(row * 2.6)).add(side.scale((k % 2 == 0 ? -1 : 1) * row * 2.4));
            }
            default -> {
                if (Double.isNaN(looseAngle) || --looseTimer <= 0) {
                    looseTimer = 200 + p.getRandom().nextInt(200);
                    looseAngle = Math.PI + (p.getRandom().nextDouble() - 0.5) * 2.4;
                    looseRadius = 2.5 + p.getRandom().nextDouble() * 3;
                }
                double ca = Math.cos(looseAngle), sa = Math.sin(looseAngle);
                spot = lp.add(h.scale(ca * looseRadius)).add(side.scale(sa * looseRadius));
            }
        }
        double d = flat(p.position(), spot);
        boolean stealth = m.type == MissionType.STEALTH && !m.go && c.self().position().distanceTo(dest) < 60;
        if (d > 1.0) {
            boolean run = !stealth && (d > 6 || (mode == Travel.TACTICAL && leader.entity().isSprinting()));
            go(c, spot, run, dig, stuckTicks > 40);
        } else {
            c.body.stop();
            if (mode == Travel.MARCH) {
                // In step: same facing as the leader.
                c.body.look(c.body.yaw() + Mth.wrapDegrees(leader.entity().getYRot() - c.body.yaw()) * 0.4f, 0f);
            } else {
                scan(c, p.position().add(h.scale(10)), 50);
            }
        }
        if (stealth) sneak(c);
    }

    /** The group leader's walk: route choice, keeping the group together, pauses. */
    private void leadTo(Ctx c, Vec3 dest, Mission m, SubTeam st, Dig dig) {
        var p = c.self();
        Travel mode = m.travel;
        Vec3 pos = p.position();
        double dist = flat(pos, dest);
        // Stragglers: the column waits; tactical waits longer before pressing on.
        double maxGap = 0;
        Vec3 behind = null;
        for (UUID id : st.members) {
            if (id.equals(c.bot.id)) continue;
            Bot b = org.altarsmp.pbx.PbxMod.bots().get(id);
            if (b == null || !b.alive() || b.entity().level() != p.level()) continue;
            double g = flat(b.entity().position(), pos);
            if (g > maxGap) {
                maxGap = g;
                behind = b.entity().position();
            }
        }
        double allowed = mode == Travel.MARCH ? 9 : mode == Travel.LEISURE ? 10 : 16;
        if (maxGap > allowed && maxGap < 60 && waitTicks < 160 && dist > 8) {
            waitTicks++;
            c.body.stop();
            if (behind != null) scan(c, behind, 20);
            return;
        }
        if (maxGap <= allowed * 0.6) waitTicks = 0;
        // Pauses: leisure stops to look around, tactical stops to scan ahead.
        if (pauseTicks > 0) {
            pauseTicks--;
            c.body.stop();
            scan(c, dest, 70);
            if (mode == Travel.TACTICAL) c.body.sneak(true);
            return;
        }
        if (--pauseCooldown <= 0 && dist > 20) {
            pauseCooldown = mode == Travel.LEISURE ? 120 + p.getRandom().nextInt(200) : 220 + p.getRandom().nextInt(160);
            if (mode == Travel.LEISURE || mode == Travel.TACTICAL) {
                pauseTicks = mode == Travel.LEISURE ? 30 + p.getRandom().nextInt(50) : 20 + p.getRandom().nextInt(15);
                return;
            }
        }
        Vec3 wp = dest;
        if (mode == Travel.TACTICAL && st.of > 1 && dist > 12) {
            // Each group on its own route: offset sideways, closing in as they get near.
            Vec3 dir = new Vec3(dest.x - pos.x, 0, dest.z - pos.z).normalize();
            Vec3 perp = new Vec3(-dir.z, 0, dir.x);
            double off = (st.index - (st.of - 1) / 2.0) * 16 * Mth.clamp((dist - 12) / 40, 0, 1);
            double ahead = Math.min(dist, 20);
            wp = pos.add(dir.scale(ahead)).add(perp.scale(off));
        }
        Vec3 moveDir = new Vec3(wp.x - pos.x, 0, wp.z - pos.z);
        if (moveDir.lengthSqr() > 0.01) st.heading = st.heading.scale(0.8).add(moveDir.normalize().scale(0.2));
        boolean stealth = m.type == MissionType.STEALTH && !m.go && dist < 60;
        boolean run = mode == Travel.TACTICAL && !stealth;
        go(c, wp, run, dig, stuckTicks > 60);
        if (stealth) sneak(c);
    }

    /** Flat out: sprint-jumping, pearling ahead, pillaring up and digging through. */
    private void frantic(Ctx c, Vec3 dest, Dig dig) {
        var p = c.self();
        double dist = flat(p.position(), dest);
        if (dist > 22 && pearlCooldown == 0 && c.has(Style.PEARL) && c.body.count(net.minecraft.world.item.Items.ENDER_PEARL) >= 2
                && p.onGround() && p.getRandom().nextFloat() < 0.04f) {
            pearl(c, dest);
            return;
        }
        go(c, dest, true, dig, true);
        if (p.onGround() && p.isSprinting() && !p.horizontalCollision && dist > 6 && c.chance(0.3f)) c.body.jump();
    }

    private void pearl(Ctx c, Vec3 dest) {
        var p = c.self();
        Vec3 pos = p.position();
        Vec3 dir = new Vec3(dest.x - pos.x, 0, dest.z - pos.z).normalize();
        Vec3 land = pos.add(dir.scale(Math.min(30, flat(pos, dest))));
        if (!c.body.equip(org.altarsmp.pbx.util.Gear.PEARL)) return;
        float yaw = (float) (Math.toDegrees(Math.atan2(land.z - pos.z, land.x - pos.x)) - 90);
        c.body.look(yaw, -28f);
        c.body.use(InteractionHand.MAIN_HAND);
        pearlCooldown = 160;
        c.brain.note("pearling ahead");
    }

    /**
     * Walk toward a point a short way at a time (long trips stay local path
     * searches), and when walls get in the way: scale them with blocks, or mine
     * through.
     */
    private void go(Ctx c, Vec3 goal, boolean sprint, Dig dig, boolean breach) {
        var p = c.self();
        Vec3 pos = p.position();
        if (climbY != Integer.MIN_VALUE && climb(c)) return;
        double d = flat(pos, goal);
        Vec3 wp = goal;
        if (d > 24) {
            // Keep the same waypoint until it's nearly reached (or the goal moved), so the path
            // search isn't redone every few ticks as the bot walks.
            if (wpCache != null && wpGoal != null && wpGoal.distanceToSqr(goal) < 16 && flat(pos, wpCache) > 6) {
                wp = wpCache;
            } else {
                Vec3 dir = new Vec3(goal.x - pos.x, 0, goal.z - pos.z).normalize();
                wp = new Vec3(pos.x + dir.x * 24, goal.y, pos.z + dir.z * 24);
                wpCache = wp;
                wpGoal = goal;
            }
        } else {
            wpCache = null;
        }
        if (breach && (c.nav.stuck() || stuckTicks > 30) && d > 2) {
            if (startClimb(c, goal)) return;
            if (dig.toward(c, BlockPos.containing(goal))) return;
        } else if (dig.active() && !breach) {
            dig.reset();
        }
        if (dig.active() && dig.toward(c, BlockPos.containing(goal))) return;
        c.nav.moveTo(c.body, wp, sprint, true);
    }

    /** Breaching on a mission: same as go, always allowed to break and climb. */
    private void push(Ctx c, Vec3 goal, Dig dig, boolean engineer) {
        boolean stuck = c.nav.stuck() || stuckTicks > (engineer ? 15 : 30);
        go(c, goal, !(c.self().isShiftKeyDown()), dig, stuck || engineer && c.nav.hasPath() && c.nav.cutOff(goal, c.self().position()));
    }

    private static Direction facing(double dx, double dz) {
        return Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    /** A wall 2-6 high in front and blocks to spare: pillar up it. */
    private boolean startClimb(Ctx c, Vec3 goal) {
        if (!c.has(Style.PLACE_BLOCKS) || !c.body.has(Nav.BUILDING_BLOCK)) return false;
        var p = c.self();
        var lvl = c.level();
        Direction d = facing(goal.x - p.getX(), goal.z - p.getZ());
        BlockPos feet = p.blockPosition();
        BlockPos front = feet.relative(d);
        int h = 0;
        while (h < 7 && !Nav.passable(lvl, front.above(h))) h++;
        if (h < 2 || h > 6) return false;
        if (!Nav.passable(lvl, front.above(h)) || !Nav.passable(lvl, front.above(h + 1))) return false;
        int blocks = 0;
        var inv = c.body.inv();
        for (int i = 0; i < 36; i++) if (Nav.BUILDING_BLOCK.test(inv.getItem(i))) blocks += inv.getItem(i).getCount();
        if (blocks < h) return false;
        climbY = feet.getY() + h;
        climbDir = d;
        climbFrom = feet;
        climbTicks = 0;
        c.brain.note("scaling the wall");
        return climb(c);
    }

    private boolean climb(Ctx c) {
        var p = c.self();
        if (++climbTicks > 200) {
            climbY = Integer.MIN_VALUE;
            return false;
        }
        if (p.getY() < climbY - 0.02) {
            if (!c.nav.pillar(c.body, c.aim)) {
                climbY = Integer.MIN_VALUE;
                return false;
            }
            return true;
        }
        // On top: step over and drop down the far side.
        c.body.look(climbDir.toYRot(), 15f);
        c.body.moveToward(climbDir.getStepX(), climbDir.getStepZ(), 1f);
        if (p.onGround() && p.horizontalCollision) c.body.jump();
        double moved = Math.abs((p.getX() - (climbFrom.getX() + 0.5)) * climbDir.getStepX()) + Math.abs((p.getZ() - (climbFrom.getZ() + 0.5)) * climbDir.getStepZ());
        if (moved > 2.2 || p.getY() < climbY - 1.5) climbY = Integer.MIN_VALUE;
        return true;
    }

    // --- on the objective ---------------------------------------------------------------------------------

    private boolean holdPost(Ctx c, Area a, Mission m, Missions.Assignment as, Dig dig, String what) {
        var p = c.self();
        Vec3 post = Missions.post(c.bot);
        if (post == null) post = a.groundVec(c.level(), a.centre().x, a.centre().z);
        note = what;
        if (flat(p.position(), post) > 1.4) {
            go(c, post, flat(p.position(), post) > 10, dig, stuckTicks > 30);
            return true;
        }
        c.body.stop();
        boolean duty = m.type != MissionType.PROTECT || isOnDuty(m, as.sub());
        Vec3 centre = a.centre();
        Vec3 out = post.add(post.subtract(centre).normalize().scale(10));
        if (duty) {
            // Watching outward, sweeping the view - and the odd crouch while standing still, as players do.
            scan(c, out, 55);
            if (c.chance(0.004f)) c.body.sneak(true);
        } else {
            scan(c, centre, 120);
        }
        return true;
    }

    private boolean patrol(Ctx c, Area a, Mission m, SubTeam st, int slot, Dig dig) {
        var route = Missions.route(m);
        if (route == null || route.isEmpty()) return false;
        var p = c.self();
        Bot leader = Missions.leaderOf(st);
        boolean lead = leader == null || leader == c.bot || !leader.alive();
        note = "patrolling";
        if (!lead && flat(p.position(), leader.entity().position()) < 30) {
            // Followers walk the route behind their leader.
            travel(c, leader.entity().position(), m, st, slot, dig);
            return true;
        }
        if (patrolIdx < 0) patrolIdx = (st.index * route.size()) / Math.max(1, st.of);
        Vec3 wp = route.get(patrolIdx % route.size());
        if (flat(p.position(), wp) < 2) patrolIdx = (patrolIdx + 1) % route.size();
        Vec3 moveDir = new Vec3(wp.x - p.getX(), 0, wp.z - p.getZ());
        if (moveDir.lengthSqr() > 0.01) st.heading = moveDir.normalize();
        go(c, wp, false, dig, stuckTicks > 40);
        return true;
    }

    private boolean build(Ctx c, Area a, Mission m, Life life, Dig dig) {
        var p = c.self();
        var lvl = c.level();
        if (!c.body.has(Nav.BUILDING_BLOCK)) {
            // Out of blocks: planks from logs, otherwise go and get some (a mate may also bring some).
            note = "getting blocks";
            if (c.body.has(s -> s.is(net.minecraft.tags.ItemTags.LOGS))) {
                life.want("planks", "for the wall");
                if (life.work(c)) return true;
            }
            if (life.tick(c, true)) return true;
            if (!life.hobby()) life.startHobby(c);
            return life.tick(c, true);
        }
        BlockPos cell = Missions.claimWall(m, c.bot, p.position(), lvl);
        if (cell == null) {
            note = "wall done here";
            return holdPost(c, a, m, Missions.assignment(c.bot), dig, "guarding the wall");
        }
        note = "building the wall";
        Vec3 centre = Vec3.atCenterOf(cell);
        Vec3 in = a.centre().subtract(centre);
        in = new Vec3(in.x, 0, in.z).normalize();
        Vec3 stand = a.groundVec(lvl, centre.x + in.x * 2, centre.z + in.z * 2);
        if (p.getEyePosition().distanceTo(centre) <= Build.REACH - 0.3 && flat(p.position(), centre) > 0.9) {
            c.body.stop();
            Build.place(c.body, cell, Nav.BUILDING_BLOCK);
            return true;
        }
        go(c, stand, false, dig, stuckTicks > 40);
        return true;
    }

    // --- supplies ------------------------------------------------------------------------------------------

    /** Walk a mate's missing supplies over to them and toss them. */
    public boolean deliver(Ctx c) {
        var d = Missions.delivery(c.bot, c.tick);
        if (d == null) return false;
        var to = c.level().getPlayerByUUID(d.to());
        if (to == null || !to.isAlive()) {
            Missions.delivered(c.bot);
            return false;
        }
        var p = c.self();
        double dist = p.distanceTo(to);
        if (dist > 3.2) {
            note = "bringing " + to.getName().getString() + " " + Missions.KIND_NAMES[d.kind()];
            c.nav.moveTo(c.body, to.position(), dist > 8, true);
            return true;
        }
        var kind = Missions.KINDS[d.kind()];
        int have = 0;
        var inv = c.body.inv();
        for (int i = 0; i < 36; i++) if (kind.test(inv.getItem(i))) have += inv.getItem(i).getCount();
        int give = Math.max(1, (have - Missions.KEEP[d.kind()]) / 2);
        if (d.kind() == 0) give = Math.min(give, 2);
        int slot = c.body.anywhere(kind);
        if (slot >= 0 && have > Missions.KEEP[d.kind()]) {
            c.aim.snap(c.body, to.getEyePosition());
            var stack = inv.getItem(slot);
            var out = stack.split(Math.min(give, stack.getCount()));
            var e = p.drop(out, false, true);
            if (e != null) {
                e.setTarget(to.getUUID());
                e.setPickUpDelay(10);
            }
            c.body.swing();
            c.brain.note("brought " + to.getName().getString() + " " + Missions.KIND_NAMES[d.kind()]);
        }
        Missions.delivered(c.bot);
        return true;
    }

    // --- helpers ---------------------------------------------------------------------------------------------

    private void waitAt(Ctx c, Vec3 at, Vec3 face, int slot, boolean stealthy) {
        var p = c.self();
        // Spread out a little round the stage point rather than stacking on it.
        double ang = slot * 2.4;
        Vec3 spot = at.add(Math.cos(ang) * Math.min(3, slot * 0.8), 0, Math.sin(ang) * Math.min(3, slot * 0.8));
        if (flat(p.position(), spot) > 1.2) c.nav.moveTo(c.body, spot, false, true);
        else c.body.stop();
        scan(c, face, 40);
        if (stealthy) sneak(c);
    }

    private static void sneak(Ctx c) {
        c.body.sneak(true);
        c.body.sprint(false);
    }

    /** Look toward a point, panning a little either side like someone keeping watch. */
    private static void scan(Ctx c, Vec3 toward, float sweep) {
        float[] r = c.body.rotationTo(toward);
        float pan = (float) Math.sin((c.tick + c.bot.id.hashCode()) * 0.035) * sweep;
        float yaw = r[0] + pan;
        c.body.look(c.body.yaw() + Mth.wrapDegrees(yaw - c.body.yaw()) * 0.12f, c.body.pitch() + (r[1] * 0.3f - c.body.pitch()) * 0.1f);
    }

    private static Vec3 nearestEnemy(Ctx c, Mission m) {
        Vec3 best = null;
        double bd = Double.MAX_VALUE;
        for (UUID id : m.enemies) {
            Player e = c.level().getPlayerByUUID(id);
            if (e == null || !e.isAlive()) continue;
            double d = e.distanceToSqr(c.self());
            if (d < bd) {
                bd = d;
                best = e.position();
            }
        }
        return best;
    }

    private Vec3 sweepTarget;
    private int sweepTimer;

    /** Inside with nobody in sight: walk to random spots to search the place. */
    private Vec3 sweepInside(Ctx c, Area a) {
        var p = c.self();
        if (sweepTarget == null || --sweepTimer <= 0 || flat(p.position(), sweepTarget) < 2) {
            sweepTimer = 200;
            var r = p.getRandom();
            sweepTarget = a.groundVec(c.level(), a.minX + r.nextDouble() * a.sizeX(), a.minZ + r.nextDouble() * a.sizeZ());
        }
        return sweepTarget;
    }

    /** Whether this bot carries a bow and arrows (overwatch keeps distance in fights too). */
    public static boolean archer(Ctx c) {
        return (c.body.has(Gear.BOW) || c.body.has(Gear.CROSSBOW)) && c.body.has(Gear.ARROW);
    }
}
