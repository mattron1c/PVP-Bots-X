package org.altarsmp.pbx.bot;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** Which client a bot looks like it plays on: its logo sits beside the name, above the head and in the tab list. */
public enum ClientBrand {
    NONE("No logo", 0),
    LUNAR("Lunar Client", 36),
    ESSENTIAL("Essential Mod", 26),
    DAWN("Dawn Client", 12),
    ONECLIENT("One Client", 14),
    NORISK("No Risk Client", 12);

    public final String label;
    /** Share among the bots that show a client at all; together 100. */
    private final int weight;

    ClientBrand(String label, int weight) {
        this.label = label;
        this.weight = weight;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static ClientBrand parse(String s) {
        for (ClientBrand b : values()) if (b.name().equalsIgnoreCase(s)) return b;
        return null;
    }

    /** Mostly nothing: only {@code chance} bots out of 100 play on a client others can see. */
    public static ClientBrand rare(int chance) {
        return ThreadLocalRandom.current().nextInt(100) < chance ? random() : NONE;
    }

    /** One of the clients, the common ones more often. */
    public static ClientBrand random() {
        int r = ThreadLocalRandom.current().nextInt(100);
        for (ClientBrand b : values()) if ((r -= b.weight) < 0) return b;
        return NONE;
    }

    /** What a new bot gets under this setting ("off", "random" or one client). */
    public static ClientBrand forNew(String setting) {
        if ("random".equalsIgnoreCase(setting)) return rare(org.altarsmp.pbx.PbxMod.config().clientLogoChance);
        ClientBrand b = parse(setting);
        return b == null ? NONE : b;
    }
}
