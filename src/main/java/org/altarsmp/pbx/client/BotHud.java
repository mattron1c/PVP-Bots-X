package org.altarsmp.pbx.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Small info card for the bot under your crosshair (up to 32 blocks away). */
public final class BotHud {
    private BotHud() {
    }

    /** The bot closest to the centre of view, within {@code range} blocks and ~5 degrees. */
    public static Player focused(Minecraft mc, double range) {
        if (mc.level == null || mc.player == null || ClientState.bots.isEmpty()) return null;
        Vec3 eye = mc.player.getEyePosition();
        Vec3 look = mc.player.getViewVector(1f);
        Player best = null;
        double bestDot = Math.cos(Math.toRadians(5));
        for (Player p : mc.level.players()) {
            if (p == mc.player || ClientState.byUuid(p.getUUID()) == null) continue;
            Vec3 to = p.getBoundingBox().getCenter().subtract(eye);
            double len = to.length();
            if (len > range || len < 0.01) continue;
            double dot = to.scale(1 / len).dot(look);
            // Widen the cone for close targets so the whole body counts.
            double need = Math.min(bestDot, Math.cos(Math.atan2(1.0, len)));
            if (dot > need && (best == null || dot > bestDot)) {
                best = p;
                bestDot = dot;
            }
        }
        return best;
    }

    private static Player looking;
    private static long lookedAt = -1;

    public static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (!PbxClient.hudEnabled || mc.gui.hud.isHidden() || mc.gui.screen() != null || mc.player == null) return;
        // Who we look at is worked out once a tick, not once a frame.
        long t = mc.level.getGameTime();
        if (t != lookedAt) {
            lookedAt = t;
            looking = focused(mc, 32);
        }
        Player p = looking;
        if (p == null || p.isRemoved() || p.level() != mc.level) return;
        ClientState.BotView b = ClientState.byUuid(p.getUUID());
        if (b == null) return;
        Font font = mc.font;
        int w = 156, h = 58;
        int x = g.guiWidth() - w - 6, y = 6;
        PbxScreen.sprite(g, "hud_card", x, y, w, h);
        PbxScreen.sprite(g, p.isAlive() ? (b.target.isEmpty() ? "pip_alive" : "pip_busy") : "pip_dead", x + 8, y + 6, 7, 7);
        g.text(font, b.name, x + 19, y + 5, PbxScreen.GOLD, true);
        String sub = b.kit + " • " + ClientState.pretty(b.difficulty) + " • " + ClientState.pretty(b.mode);
        g.text(font, sub, x + 8, y + 16, PbxScreen.MUTED, true);
        String doing = !b.target.isEmpty() ? "⚔ " + b.target : ClientState.pretty(b.state);
        if (!b.note.isEmpty()) doing += " • " + b.note;
        if (font.width(doing) > w - 15) {
            while (font.width(doing + "..") > w - 15 && !doing.isEmpty()) doing = doing.substring(0, doing.length() - 1);
            doing += "..";
        }
        g.text(font, doing, x + 8, y + 27, PbxScreen.TEXT, true);
        float hp = p.getHealth(), max = p.getMaxHealth(), abs = p.getAbsorptionAmount();
        int bw = w - 15;
        PbxScreen.sprite(g, "bar_bg", x + 8, y + 39, bw, 6);
        int fw = (int) ((bw - 2) * Math.min(1, hp / Math.max(1, max)));
        if (fw > 0) PbxScreen.sprite(g, "bar_hp", x + 9, y + 40, fw, 4);
        if (abs > 0) {
            int aw = (int) ((bw - 2) * Math.min(1, abs / Math.max(1, max)));
            PbxScreen.sprite(g, "bar_absorb", x + 9, y + 40, Math.max(1, aw), 2);
        }
        String stats = String.format("%.1f❤  K %d  D %d  ⚡%d", hp + abs, b.kills, b.deaths, b.streak);
        g.text(font, stats, x + 8, y + 47, PbxScreen.TEXT, true);
    }
}
