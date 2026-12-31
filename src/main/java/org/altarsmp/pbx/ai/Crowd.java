package org.altarsmp.pbx.ai;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.core.BotPlayer;
import org.altarsmp.pbx.util.Gear;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * One look at the battlefield per tick, shared by every bot. Who is near, who is
 * coming down with a mace and which arrows are in the air are questions every bot
 * asks all the time; answering them from one snapshot keeps a 300-bot brawl from
 * doing 300 entity searches for each.
 */
public final class Crowd {

    private static final Map<ServerLevel, Crowd> LEVELS = new IdentityHashMap<>();
    private static int stamp = Integer.MIN_VALUE;

    private final Long2ObjectOpenHashMap<List<ServerPlayer>> cells = new Long2ObjectOpenHashMap<>();
    private final List<ServerPlayer> divers = new ArrayList<>();
    private final List<ServerPlayer> humans = new ArrayList<>();
    private List<AbstractArrow> arrows;
    private List<ThrownEnderpearl> pearls;
    private final ServerLevel level;

    private int size;

    private Crowd(ServerLevel level) {
        this.level = level;
        for (ServerPlayer p : level.players()) {
            if (p.isRemoved() || p.isSpectator()) continue;
            cells.computeIfAbsent(key(Mth.floor(p.getX()) >> 4, Mth.floor(p.getZ()) >> 4), k -> new ArrayList<>(4)).add(p);
            size++;
            if (!(p instanceof BotPlayer)) humans.add(p);
            if (!p.onGround() && Gear.MACE.test(p.getMainHandItem())) divers.add(p);
        }
    }

    public static Crowd of(ServerLevel level) {
        int now = level.getServer().getTickCount();
        if (now != stamp) {
            stamp = now;
            LEVELS.clear();
        }
        return LEVELS.computeIfAbsent(level, Crowd::new);
    }

    /** Dropped when a world closes, so nothing keeps it in memory. */
    public static void clear() {
        LEVELS.clear();
        stamp = Integer.MIN_VALUE;
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }

    /** Every living player within {@code range} blocks of a point. */
    public List<ServerPlayer> list(Vec3 at, double range) {
        List<ServerPlayer> out = new ArrayList<>();
        int x0 = Mth.floor(at.x - range) >> 4, x1 = Mth.floor(at.x + range) >> 4;
        int z0 = Mth.floor(at.z - range) >> 4, z1 = Mth.floor(at.z + range) >> 4;
        double r2 = range * range;
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                List<ServerPlayer> cell = cells.get(key(x, z));
                if (cell == null) continue;
                for (ServerPlayer p : cell) if (p.isAlive() && p.distanceToSqr(at) <= r2) out.add(p);
            }
        }
        return out;
    }

    /** Airborne players with a mace in hand: the only ones who can be about to smash somebody. */
    public List<ServerPlayer> divers() {
        return divers;
    }

    /** Real players (not bots) in this world. */
    public List<ServerPlayer> humans() {
        return humans;
    }

    /** Arrows and tridents in flight, gathered once on first use each tick. */
    public List<AbstractArrow> arrows() {
        if (arrows == null) scan();
        return arrows;
    }

    /** Ender pearls in flight. */
    public List<ThrownEnderpearl> pearls() {
        if (pearls == null) scan();
        return pearls;
    }

    private void scan() {
        arrows = new ArrayList<>();
        pearls = new ArrayList<>();
        for (Entity e : level.getAllEntities()) {
            if (e instanceof AbstractArrow a) {
                if (a.isAlive() && a.getDeltaMovement().lengthSqr() > 0.25) arrows.add(a);
            } else if (e instanceof ThrownEnderpearl t && t.isAlive()) pearls.add(t);
        }
    }

    /** Players of any kind in this world. */
    public int size() {
        return size;
    }
}
