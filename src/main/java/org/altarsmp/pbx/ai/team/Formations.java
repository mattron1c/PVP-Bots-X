package org.altarsmp.pbx.ai.team;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Order;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** The shapes followers keep around their leader. Slots are dealt out per leader, twice a second. */
public final class Formations {
    private Formations() {
    }

    public enum Shape {
        LOOSE, LINE, COLUMN, WEDGE, CIRCLE, BOX;

        public static Shape parse(String s) {
            for (Shape f : values()) if (f.name().equalsIgnoreCase(s)) return f;
            return null;
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final Map<UUID, List<UUID>> FOLLOWERS = new HashMap<>();
    private static final Map<UUID, Float> HEADING = new HashMap<>();
    private static long dealt = Long.MIN_VALUE;

    /** Where this bot belongs, or null when it just follows loosely. */
    public static Vec3 slot(Bot bot, Player leader, long now) {
        if (bot.formation == Shape.LOOSE) return null;
        if (now - dealt > 10 || now < dealt) deal(now);
        List<UUID> all = FOLLOWERS.get(leader.getUUID());
        int i = all == null ? -1 : all.indexOf(bot.id);
        if (i < 0) return null;
        // The shape turns with the way the leader walks, not with every glance over the shoulder.
        Vec3 v = leader.getKnownMovement();
        float yaw = HEADING.getOrDefault(leader.getUUID(), leader.getYRot());
        if (v.horizontalDistanceSqr() > 0.004) yaw = (float) Math.toDegrees(Math.atan2(-v.x, v.z));
        HEADING.put(leader.getUUID(), yaw);
        double a = Math.toRadians(yaw), fx = -Math.sin(a), fz = Math.cos(a);   // forward
        double side, back;
        int n = all.size();
        switch (bot.formation) {
            case LINE -> {
                side = ((i & 1) == 0 ? 1 : -1) * (i / 2 + 1) * 2.0;
                back = 0.5;
            }
            case COLUMN -> {
                side = (i & 1) == 0 ? 1.1 : -1.1;
                back = 2.5 + (i / 2) * 2.2;
            }
            case WEDGE -> {
                int row = i / 2 + 1;
                side = ((i & 1) == 0 ? 1 : -1) * row * 1.8;
                back = row * 1.8;
            }
            case CIRCLE -> {
                double r = Math.max(3, n * 0.35), t = Math.PI * 2 * i / n;
                side = Math.cos(t) * r;
                back = Math.sin(t) * r;
            }
            default -> {
                int cols = Math.max(2, (int) Math.ceil(Math.sqrt(n)));
                side = ((i % cols) - (cols - 1) / 2.0) * 2.0;
                back = 2.5 + (i / cols) * 2.0;
            }
        }
        return leader.position().add(-fz * side - fx * back, 0, fx * side - fz * back);
    }

    private static void deal(long now) {
        dealt = now;
        FOLLOWERS.clear();
        for (Bot b : PbxMod.bots().all()) {
            if (b.formation == Shape.LOOSE || b.order.type != Order.Type.FOLLOW || b.order.subject == null || !b.alive()) continue;
            FOLLOWERS.computeIfAbsent(b.order.subject, k -> new ArrayList<>()).add(b.id);
        }
        HEADING.keySet().retainAll(FOLLOWERS.keySet());
    }

    public static void clear() {
        FOLLOWERS.clear();
        HEADING.clear();
        dealt = Long.MIN_VALUE;
    }
}
