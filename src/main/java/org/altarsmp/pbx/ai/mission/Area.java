package org.altarsmp.pbx.ai.mission;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Nav;

import java.util.ArrayList;
import java.util.List;

/** A named box in a dimension, made with /pbx mission area pos1/pos2/create. */
public final class Area {
    public final String name;
    public final String dim;
    public final int minX, minY, minZ, maxX, maxY, maxZ;

    public Area(String name, String dim, BlockPos a, BlockPos b) {
        this.name = name;
        this.dim = dim;
        minX = Math.min(a.getX(), b.getX());
        minY = Math.min(a.getY(), b.getY());
        minZ = Math.min(a.getZ(), b.getZ());
        maxX = Math.max(a.getX(), b.getX());
        maxY = Math.max(a.getY(), b.getY());
        maxZ = Math.max(a.getZ(), b.getZ());
    }

    public int sizeX() { return maxX - minX + 1; }
    public int sizeY() { return maxY - minY + 1; }
    public int sizeZ() { return maxZ - minZ + 1; }

    public Vec3 centre() {
        return new Vec3((minX + maxX + 1) / 2.0, (minY + maxY) / 2.0, (minZ + maxZ + 1) / 2.0);
    }

    /** Horizontally inside (grown by margin), and not far above or below. */
    public boolean contains(Vec3 p, double margin) {
        return p.x >= minX - margin && p.x <= maxX + 1 + margin && p.z >= minZ - margin && p.z <= maxZ + 1 + margin
                && p.y >= minY - 6 - margin && p.y <= maxY + 6 + margin;
    }

    public boolean contains(Entity e, double margin) {
        return dim.equals(e.level().dimension().identifier().toString()) && contains(e.position(), margin);
    }

    /** Horizontal distance from the box edge (0 inside). */
    public double outside(Vec3 p) {
        double dx = Math.max(0, Math.max(minX - p.x, p.x - (maxX + 1)));
        double dz = Math.max(0, Math.max(minZ - p.z, p.z - (maxZ + 1)));
        return Math.hypot(dx, dz);
    }

    /** Closest point of the box (at the given height) to {@code p}. */
    public Vec3 nearestPoint(Vec3 p) {
        return new Vec3(Math.max(minX + 0.5, Math.min(maxX + 0.5, p.x)), p.y, Math.max(minZ + 0.5, Math.min(maxZ + 0.5, p.z)));
    }

    /** A standing spot in the column, searching down from the top of the box (works in caves and on surfaces). */
    public BlockPos ground(ServerLevel level, int x, int z) {
        int top = Math.min(maxY + 2, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int y = top; y >= minY - 4; y--) {
            m.set(x, y, z);
            if (Nav.standable(level, m)) return m.immutable();
        }
        return new BlockPos(x, Math.max(minY, top), z);
    }

    public Vec3 groundVec(ServerLevel level, double x, double z) {
        return Vec3.atBottomCenterOf(ground(level, (int) Math.floor(x), (int) Math.floor(z)));
    }

    /** {@code n} spots evenly spaced round the edge of the box, {@code inset} blocks in. */
    public List<Vec3> perimeter(int n, double inset) {
        List<Vec3> out = new ArrayList<>();
        double x0 = minX + 0.5 + inset, x1 = maxX + 0.5 - inset, z0 = minZ + 0.5 + inset, z1 = maxZ + 0.5 - inset;
        if (x1 < x0) x0 = x1 = (minX + maxX + 1) / 2.0;
        if (z1 < z0) z0 = z1 = (minZ + maxZ + 1) / 2.0;
        double w = x1 - x0, d = z1 - z0, len = 2 * (w + d);
        if (len < 0.5 || n <= 0) {
            for (int i = 0; i < Math.max(1, n); i++) out.add(new Vec3((x0 + x1) / 2, 0, (z0 + z1) / 2));
            return out;
        }
        for (int i = 0; i < n; i++) {
            double t = len * i / n;
            double x, z;
            if (t < w) {
                x = x0 + t;
                z = z0;
            } else if (t < w + d) {
                x = x1;
                z = z0 + (t - w);
            } else if (t < 2 * w + d) {
                x = x1 - (t - w - d);
                z = z1;
            } else {
                x = x0;
                z = z1 - (t - 2 * w - d);
            }
            out.add(new Vec3(x, 0, z));
        }
        return out;
    }

    /** {@code n} spots spread over the inside of the box in a rough grid. */
    public List<Vec3> grid(int n) {
        List<Vec3> out = new ArrayList<>();
        int cols = Math.max(1, (int) Math.ceil(Math.sqrt(n * sizeX() / (double) Math.max(1, sizeZ()))));
        int rows = Math.max(1, (int) Math.ceil(n / (double) cols));
        for (int i = 0; i < n; i++) {
            int c = i % cols, r = i / cols;
            out.add(new Vec3(minX + (c + 0.5) * sizeX() / cols, 0, minZ + (r + 0.5) * sizeZ() / rows));
        }
        return out;
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("dim", dim);
        o.addProperty("minX", minX);
        o.addProperty("minY", minY);
        o.addProperty("minZ", minZ);
        o.addProperty("maxX", maxX);
        o.addProperty("maxY", maxY);
        o.addProperty("maxZ", maxZ);
        return o;
    }

    public static Area fromJson(JsonObject o) {
        return new Area(o.get("name").getAsString(), o.get("dim").getAsString(),
                new BlockPos(o.get("minX").getAsInt(), o.get("minY").getAsInt(), o.get("minZ").getAsInt()),
                new BlockPos(o.get("maxX").getAsInt(), o.get("maxY").getAsInt(), o.get("maxZ").getAsInt()));
    }
}
