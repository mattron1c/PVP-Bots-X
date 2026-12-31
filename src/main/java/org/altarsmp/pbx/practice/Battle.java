package org.altarsmp.pbx.practice;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.TeamColor;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.BotManager;
import org.altarsmp.pbx.bot.Difficulty;
import org.altarsmp.pbx.bot.Mode;
import org.altarsmp.pbx.bot.Relations;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** /pbx battle: two bot armies line up in front of you, count down and fight it out. */
public final class Battle {
    private static final class Match {
        final List<Bot> red = new ArrayList<>(), blue = new ArrayList<>();
        ServerPlayer host;
        long startAt, began;
        int each, queued;
        boolean on;
    }

    private static Match match;

    private Battle() {
    }

    public static String start(ServerPlayer p, int each, String redKit, String blueKit, Difficulty d) {
        if (match != null) return "A battle is already on. /pbx battle stop ends it.";
        if (cleanup != null) gone(cleanup);
        cleanup = null;
        if (PbxMod.bots().count() + each * 2 > PbxMod.config().maxBots) return "That would go over the bot limit (/pbx config maxBots).";
        Match m = match = new Match();
        m.host = p;
        m.each = each;
        PbxMod.teams().ensure("Red", TeamColor.RED);
        PbxMod.teams().ensure("Blue", TeamColor.BLUE);
        Relations.set("Red", "Blue", Relations.Stance.HOSTILE);
        double yaw = Math.toRadians(p.getYRot());
        Vec3 f = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw)), side = new Vec3(f.z, 0, -f.x);
        double gap = 8 + Math.min(14, each * 0.4);
        Vec3 mid = p.position().add(f.scale(10 + gap * 0.5));
        ServerLevel level = p.level();
        for (int i = 0; i < each * 2; i++) {
            boolean red = i % 2 == 0;
            int n = i / 2, row = n / 10, col = n % 10, cols = Math.min(10, each);
            Vec3 at = mid.add(side.scale((red ? -1 : 1) * (gap + row * 2.2))).add(f.scale((col - (cols - 1) / 2.0) * 1.8));
            m.queued++;
            PbxMod.bots().queueSpawn(() -> {
                m.queued--;
                if (match != m) return;
                BotManager.SpawnRequest r = new BotManager.SpawnRequest();
                r.name = "random";
                r.level = level;
                r.pos = ground(level, at);
                r.yaw = (float) Math.toDegrees(Math.atan2(-(red ? side.x : -side.x), red ? side.z : -side.z));
                r.kit = red ? redKit : blueKit;
                r.difficulty = d;
                r.mode = Mode.HOSTILE;
                r.team = red ? "Red" : "Blue";
                Bot b = PbxMod.bots().spawn(r);
                b.respawn = false;
                b.frozen = true;
                (red ? m.red : m.blue).add(b);
            });
        }
        return null;
    }

    private static Vec3 ground(ServerLevel level, Vec3 want) {
        BlockPos base = BlockPos.containing(want);
        for (int i = 0; i <= 12; i++) for (int dy : new int[]{i, -i}) {
            BlockPos f = base.offset(0, dy, 0);
            if (Nav.standable(level, f)) return Vec3.atBottomCenterOf(f);
        }
        return want;
    }

    private static Match cleanup;
    private static long cleanupAt;

    static void tick(MinecraftServer server) {
        long now = server.getTickCount();
        if (cleanup != null && now >= cleanupAt) {
            gone(cleanup);
            cleanup = null;
        }
        Match m = match;
        if (m == null) return;
        if (!m.on) {
            if (m.queued > 0) return;
            if (m.startAt == 0) m.startAt = now + 60;
            long left = m.startAt - now;
            if (left > 0) {
                if (left % 20 == 0) Practice.title(m.host, String.valueOf(left / 20), ChatFormatting.GOLD);
                return;
            }
            m.on = true;
            m.began = now;
            Practice.title(m.host, "Fight!", ChatFormatting.RED);
            for (Bot b : m.red) b.frozen = false;
            for (Bot b : m.blue) b.frozen = false;
            return;
        }
        if (now % 10 != 0) return;
        int red = alive(m.red), blue = alive(m.blue);
        if (red > 0 && blue > 0) {
            m.host.sendOverlayMessage(Component.literal("Red " + red).withStyle(ChatFormatting.RED)
                    .append(Component.literal("  vs  ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal("Blue " + blue).withStyle(ChatFormatting.BLUE)));
            return;
        }
        match = null;
        String winner = red > 0 ? "Red wins" : blue > 0 ? "Blue wins" : "Nobody is left standing";
        List<Bot> all = new ArrayList<>(m.red);
        all.addAll(m.blue);
        all.sort(Comparator.comparingDouble((Bot b) -> b.stats.kills * 100 + b.stats.damageDealt).reversed());
        Practice.title(m.host, winner + "!", ChatFormatting.GOLD);
        StringBuilder top = new StringBuilder();
        for (int i = 0; i < Math.min(3, all.size()); i++) {
            Bot b = all.get(i);
            top.append(i == 0 ? "" : ", ").append(b.name).append(" (").append(b.stats.kills).append(" kills, ").append(Math.round(b.stats.damageDealt)).append(" damage)");
        }
        m.host.sendSystemMessage(Component.literal("[Battle] ").withStyle(ChatFormatting.GOLD).append(Component.literal(winner + " with "
                + Math.max(red, blue) + " of " + m.each + " left after " + (now - m.began) / 20 + " s. Best: " + top).withStyle(ChatFormatting.YELLOW)));
        cleanup = m;
        cleanupAt = now + 100;
    }

    private static int alive(List<Bot> bots) {
        int n = 0;
        for (Bot b : bots) if (b.alive()) n++;
        return n;
    }

    private static void gone(Match m) {
        for (Bot b : m.red) if (PbxMod.bots().get(b.id) == b) PbxMod.bots().despawn(b, true);
        for (Bot b : m.blue) if (PbxMod.bots().get(b.id) == b) PbxMod.bots().despawn(b, true);
    }

    public static boolean stop() {
        Match m = match;
        match = null;
        if (m == null) return false;
        gone(m);
        return true;
    }

    static void clear() {
        match = null;
        cleanup = null;
    }
}
