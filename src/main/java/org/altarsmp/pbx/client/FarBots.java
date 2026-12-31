package org.altarsmp.pbx.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** Drawing less of bots that are only a few pixels tall anyway: no armour, held items or second skin layer, or not at all. */
public final class FarBots {
    private FarBots() {
    }

    /** Put on every player's render state: true = draw the bare body only. */
    public interface Flag {
        void pbx$bare(boolean bare);

        boolean pbx$bare();
    }

    static double bare2, hide2;

    static void set(Prefs p) {
        bare2 = p.simpleBots <= 0 ? Double.MAX_VALUE : (double) p.simpleBots * p.simpleBots;
        hide2 = p.hideBots <= 0 ? Double.MAX_VALUE : (double) p.hideBots * p.hideBots;
    }

    /** Bots have made-up ids (version 3); accounts have random ones (version 4). */
    private static boolean bot(Entity e) {
        return e instanceof Player && e.getUUID().version() == 3 && e != Minecraft.getInstance().player;
    }

    public static boolean bare(Entity e, double distance2) {
        return distance2 > bare2 && bot(e);
    }

    public static boolean hidden(Entity e, double camX, double camY, double camZ) {
        return hide2 != Double.MAX_VALUE && e.distanceToSqr(camX, camY, camZ) > hide2 && bot(e);
    }
}
