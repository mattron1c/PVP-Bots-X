package org.altarsmp.pbx.ai.mission;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A group inside a team with its own leader and job: an assault group, an
 * overwatch of archers, engineers, a flank, a shift on guard, a patrol...
 * Teams split into these on their own to do several things at once.
 */
public final class SubTeam {

    public enum Role {
        ASSAULT("Assault"), OVERWATCH("Overwatch"), ENGINEER("Engineers"), FLANK("Flank"), SHIFT_A("Shift A"),
        SHIFT_B("Shift B"), GUARD("Guard"), PATROL("Patrol"), SWEEP("Sweep line"), BUILDER("Builders"),
        GATHERER("Gatherers"), RAIDER("Raiders"), RESERVE("Reserve");

        public final String label;

        Role(String label) {
            this.label = label;
        }
    }

    public static final String[] NAMES = {"Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot", "Golf", "Hotel",
            "India", "Juliett", "Kilo", "Lima", "Mike", "November", "Oscar", "Papa"};

    public final String team;
    public final String name;
    public String mission;          // area name, or null for the reserve
    public Role role;
    /** Flank direction index (stealth), patrol offset, sweep rank... */
    public int index;
    public int of = 1;
    public UUID leader;
    public String leaderName = "";
    public double leaderScore;
    public final List<UUID> members = new ArrayList<>();
    /** Per-group phase (the stealth flank reaching its point, the shift on duty...). */
    public boolean ready;
    public Vec3 stage;
    public String status = "";
    // travel bookkeeping (the leader's route)
    public Vec3 heading = Vec3.ZERO;
    public long waitUntil;

    public SubTeam(String team, String name) {
        this.team = team;
        this.name = name;
    }

    public int slot(UUID bot) {
        return members.indexOf(bot);
    }

    public String label() {
        return name + " (" + role.label + ")";
    }
}
