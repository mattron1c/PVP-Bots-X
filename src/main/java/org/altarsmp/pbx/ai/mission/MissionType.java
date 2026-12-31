package org.altarsmp.pbx.ai.mission;

import java.util.Locale;

/** What a team does once it gets to a mission area. */
public enum MissionType {
    SIEGE("Siege", "Take the area by force: scale or mine through walls, kill every enemy inside, then hold it.", 3, true),
    STEALTH("Stealth", "Split up and crouch round to every side of the area, then sneak in together and strike at once.", 2, true),
    PROTECT("Protect", "Surround the area and take shifts on posts round it. Never retreat; intruders are killed.", 2, false),
    RAID("Raid", "Hit the area hard, kill what's there, grab the loot, then go home.", 2, true),
    PATROL("Patrol", "Walk the edge of the area in groups, dealing with anyone who wanders in.", 1, false),
    HUNT("Hunt", "Sweep the area in a line, searching every corner for enemies hiding in it.", 2, true),
    FORTIFY("Fortify", "Build a wall round the area with whatever blocks they have (mining more when they run out).", 1, false),
    GATHER("Gather", "Chop the trees and mine the stone in the area, sharing what they get with the team.", 1, false);

    public final String label;
    public final String description;
    /** Share of the team this mission asks for when the team runs several at once. */
    public final int weight;
    /** Enemies inside make it a fight to take the area (as opposed to defending it). */
    public final boolean offensive;

    MissionType(String label, String description, int weight, boolean offensive) {
        this.label = label;
        this.description = description;
        this.weight = weight;
        this.offensive = offensive;
    }

    public static MissionType parse(String s) {
        if (s == null) return null;
        for (MissionType t : values()) if (t.name().equalsIgnoreCase(s)) return t;
        return null;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
