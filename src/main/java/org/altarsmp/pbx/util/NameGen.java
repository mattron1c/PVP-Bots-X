package org.altarsmp.pbx.util;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/** Usernames that look like real players picked them. */
public final class NameGen {
    private NameGen() {
    }

    private static final String[] PRE = {"Dark", "xX", "Its", "The", "Mr", "Lil", "Not", "Real", "Pro", "Epic",
            "Sir", "Big", "Tiny", "Silent", "Toxic", "Frosty", "Crimson", "Void", "Ender", "Shadow", "Neon",
            "Swift", "Lucky", "Sneaky", "Angry", "Sweaty", "Cracked", "Cozy", "Feral", "Ghostly"};
    private static final String[] CORE = {"Wolf", "Blade", "Mace", "Crystal", "Pearl", "Nova", "Storm", "Fox",
            "Raven", "Golem", "Creeper", "Totem", "Anchor", "Knight", "Ninja", "Pixel", "Dragon", "Blaze",
            "Viper", "Reaper", "Comet", "Specter", "Hunter", "Warden", "Breeze", "Spear", "Trident", "Axe",
            "Phantom", "Titan", "Ember", "Echo", "Rogue", "Sniper", "Clutch", "Combo", "Crit", "Wtap"};
    private static final String[] POST = {"", "", "", "Xx", "_", "YT", "TV", "PvP", "MC", "HD", "Gaming", "OP", "God"};

    public static String next(Predicate<String> taken) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 50; attempt++) {
            StringBuilder b = new StringBuilder();
            int style = r.nextInt(6);
            if (style == 0) b.append(PRE[r.nextInt(PRE.length)]);
            if (style == 1) b.append(PRE[r.nextInt(PRE.length)]).append('_');
            b.append(CORE[r.nextInt(CORE.length)]);
            if (style >= 3) b.append(r.nextInt(style == 5 ? 1000 : 100));
            b.append(POST[r.nextInt(POST.length)]);
            String s = b.toString();
            if (r.nextInt(5) == 0) s = s.toLowerCase();
            if (s.length() > 16) s = s.substring(0, 16);
            if (!taken.test(s)) return s;
        }
        return uniquify("Bot", taken);
    }

    public static String uniquify(String base, Predicate<String> taken) {
        String b = base.length() > 12 ? base.substring(0, 12) : base;
        for (int i = 1; i < 10000; i++) {
            String s = b + i;
            if (!taken.test(s)) return s;
        }
        return b + ThreadLocalRandom.current().nextInt(100000);
    }
}
