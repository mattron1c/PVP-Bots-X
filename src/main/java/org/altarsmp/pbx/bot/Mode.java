package org.altarsmp.pbx.bot;

public enum Mode {
    HOSTILE("Hostile", "Attacks any enemy it sees."),
    NEUTRAL("Neutral", "Only fights back when it or an ally is hit."),
    PEACEFUL("Peaceful", "Never fights. Runs from danger."),
    GUARD("Guard", "Holds a post and attacks intruders."),
    CIVILIAN("Civilian", "Wanders about; flees, fights back if cornered."),
    DUELIST("Duelist", "Fights only its duel opponent.");

    public final String label;
    public final String description;

    Mode(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public static Mode parse(String s, Mode fallback) {
        if (s == null) return fallback;
        for (Mode m : values()) if (m.name().equalsIgnoreCase(s)) return m;
        return fallback;
    }
}
