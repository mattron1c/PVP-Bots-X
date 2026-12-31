package org.altarsmp.pbx.ai.mission;

import java.util.Locale;

/** How a team gets to its mission area. */
public enum Travel {
    FRANTIC("Frantic", "Every bot for itself, flat out: sprint-jumping, pillaring and bridging, mining through, pearling ahead."),
    MARCH("March", "Lined up two by two behind the leader, walking in step. The column waits for stragglers."),
    TACTICAL("Tactical", "Sub-teams split onto different routes in loose wedges at a quick pace, pausing to scan."),
    LEISURE("Leisure", "A slow, loose stroll together, stopping to look around - nobody wanders off from the group.");

    public final String label;
    public final String description;

    Travel(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public static Travel parse(String s) {
        if (s == null) return null;
        for (Travel t : values()) if (t.name().equalsIgnoreCase(s)) return t;
        return null;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
