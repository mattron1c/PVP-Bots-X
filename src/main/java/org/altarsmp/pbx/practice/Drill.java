package org.altarsmp.pbx.practice;

import java.util.Locale;

/** Everything /pbx practice can train. Labels and hints are what the menu shows. */
public enum Drill {
    DUEL("1v1 duel", "Best of a few rounds against one bot. It gets better when you win and eases off when you lose.",
            "diamond-smp", 0, "rounds won", true),
    COMBO("Combo trainer", "The bot keeps walking at you and never hits back. Keep it in the air: how long a combo can you hold?",
            "diamond-smp", 90, "longest combo", true),
    TRACKING("Aim tracking", "The bot strafes, jumps and changes direction at random. Land as many hits as you can.",
            "sword", 60, "hits", true),
    CRITS("Crit timing", "Only critical hits count. Jump, fall, swing - and let the sword charge.",
            "sword", 60, "crits", true),
    REACH("Spacing", "Hit from as far away as you can: only hits from 2.5 blocks or more score.",
            "sword", 60, "far hits", true),
    SHIELD("Shield breaking", "The bot hides behind a shield and only swings when you don't. Bring the axe down on it.",
            "axe", 90, "shields broken", true),
    RETOTEM("Re-totem", "You get popped without warning. Put the next totem in your off hand as fast as you can.",
            "crystal", 0, "ms on average", false),
    MACE("Mace smash", "A bot that dodges while you practise wind charges and falls. Your biggest smash counts.",
            "mace", 120, "biggest smash", true),
    RUNNER("Catch the runner", "It pearls, sprints and never fights. How fast can you bring it down?",
            "diamond-smp", 180, "seconds", false),
    ARROWS("Arrow dodging", "Three archers, no way to hit back. Stay out of the arrows for a minute.",
            "archer", 60, "hits taken", false),
    CLUTCH("1 versus many", "One bot, then two, then three... How many can you beat at once?",
            "netherite-smp", 0, "bots at once", true),
    GAUNTLET("Gauntlet", "Endless waves with a short break between them. Every wave is bigger or better.",
            "netherite-smp", 0, "waves", true);

    public final String label, hint, kit, unit;
    /** Seconds, or 0 when it ends some other way. */
    public final int seconds;
    public final boolean higherIsBetter;

    Drill(String label, String hint, String kit, int seconds, String unit, boolean higherIsBetter) {
        this.label = label;
        this.hint = hint;
        this.kit = kit;
        this.seconds = seconds;
        this.unit = unit;
        this.higherIsBetter = higherIsBetter;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Drill parse(String s) {
        for (Drill d : values()) if (d.name().equalsIgnoreCase(s)) return d;
        return null;
    }

    /** What the bot does instead of its normal fighting brain (null = it really fights). */
    public Role role() {
        return switch (this) {
            case COMBO -> Role.WALKER;
            case TRACKING, CRITS, REACH, MACE -> Role.STRAFER;
            case SHIELD -> Role.BLOCKER;
            case RUNNER -> Role.RUNNER;
            case RETOTEM -> Role.STATUE;
            default -> null;
        };
    }

    public enum Role { WALKER, STRAFER, BLOCKER, RUNNER, STATUE }
}
