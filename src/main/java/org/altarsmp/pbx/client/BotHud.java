package org.altarsmp.pbx.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.bot.ClientBrand;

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

    static final int W = 158, H = 60;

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
        if (b != shown) {
            // Text is put together once per snapshot, not once per frame.
            shown = b;
            kit = b.kit + " • " + ClientState.pretty(b.difficulty) + " • " + ClientState.pretty(b.mode);
            doing = !b.target.isEmpty() ? "Fighting " + b.target : ClientState.pretty(b.state);
            String extra = !b.move.isEmpty() ? ClientState.pretty(b.move) : b.note;
            if (!extra.isEmpty()) doing += " • " + extra;
            stats = "K " + b.kills + "  D " + b.deaths + "  Streak " + b.streak;
        }
        Prefs pr = Prefs.get();
        int x = 6 + (int) Math.round((g.guiWidth() - W - 12) * pr.hudX), y = 6 + (int) Math.round((g.guiHeight() - H - 12) * pr.hudY);
        card(g, x, y, b.name, ClientBrand.parse(b.client), !p.isAlive() ? Ui.MUTED : b.target.isEmpty() ? Ui.GOOD : Ui.BAD, p.getHealth(), p.getMaxHealth(), p.getAbsorptionAmount());
    }

    private static ClientState.BotView shown;
    private static String kit = "", doing = "", stats = "";

    static void sample(GuiGraphicsExtractor g, int x, int y) {
        shown = null;
        kit = "diamond-smp • Hard • Hostile";
        doing = "Fighting you • Flank";
        stats = "K 12  D 3  Streak 4";
        card(g, x, y, "Ace", ClientBrand.NONE, Ui.BAD, 15, 20, 4);
    }

    private static void card(GuiGraphicsExtractor g, int x, int y, String name, ClientBrand brand, int dot, float hp, float max, float abs) {
        Ui.alpha = 1;
        Ui.shadow(g, x, y, W, H, 0.35f);
        Ui.pane(g, x, y, W, H, Ui.R, Ui.WIN, Ui.LINE);
        int tx = x + 8;
        if (brand != null && brand != ClientBrand.NONE) {
            ControlCenterScreen.logo(g, brand, tx, y + 5, 10);
            tx += 13;
        }
        Ui.text(g, Ui.fitted(Ui.raw(name), 90), tx, y + 7, Ui.ACCENT);
        Ui.dot(g, x + W - 13, y + 7, 6, dot);
        Ui.text(g, Ui.fitted(kit, W - 16), x + 8, y + 18, Ui.MUTED);
        Ui.text(g, Ui.fitted(doing, W - 16), x + 8, y + 28, Ui.TEXT);
        int bw = W - 16;
        Ui.round(g, x + 8, y + 40, bw, 4, 2, Ui.OFF);
        float share = Math.min(1, hp / Math.max(1, max));
        int fw = Math.round(bw * share);
        if (fw > 0) Ui.round(g, x + 8, y + 40, Math.max(4, fw), 4, 2, share > 0.6f ? Ui.GOOD : share > 0.3f ? 0xFFF2C45A : Ui.BAD);
        if (abs > 0) Ui.round(g, x + 8, y + 40, Math.max(2, Math.round(bw * Math.min(1, abs / Math.max(1, max)))), 2, 0, 0xFFFFD35A);
        Ui.text(g, stats, x + 8, y + 49, Ui.MUTED);
        String h = Math.round(hp + abs) + " hp";
        Ui.text(g, h, x + W - 8 - Ui.width(h), y + 49, Ui.TEXT);
    }
}
