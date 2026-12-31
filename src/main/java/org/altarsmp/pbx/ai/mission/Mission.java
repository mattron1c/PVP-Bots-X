package org.altarsmp.pbx.ai.mission;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A team's job at an area. Saved; the runtime fields below are rebuilt after a restart. */
public final class Mission {

    public enum Phase { TRAVEL, STAGE, EXECUTE, SECURED, RETURN, DONE }

    public final String area;
    public String team;
    public MissionType type;
    public Travel travel;
    public boolean active;

    // --- runtime ---
    public Phase phase = Phase.TRAVEL;
    public String status = "assigned";
    public long startedTick;
    public long phaseTick;
    /** Enemies inside the area (+ a margin) at the last scan. */
    public final List<UUID> enemies = new ArrayList<>();
    public int membersInside;
    public int members;
    public int clearTicks;
    public int kills;
    public int losses;
    public boolean go;
    public long shiftTick;
    public boolean shiftB;
    public int sweeps;
    public double sweepT;
    public int sweepDir = 1;
    /** Fortify: wall cells still to place, and who has claimed which. */
    public List<BlockPos> wall;
    public int wallBuilt;
    public final Map<BlockPos, UUID> claims = new HashMap<>();

    public Mission(String area, String team, MissionType type, Travel travel) {
        this.area = area;
        this.team = team;
        this.type = type;
        this.travel = travel;
    }

    public void restart(long now) {
        phase = Phase.TRAVEL;
        status = "moving out";
        startedTick = now;
        phaseTick = now;
        clearTicks = 0;
        go = false;
        shiftTick = now;
        shiftB = false;
        sweeps = 0;
        sweepT = 0;
        sweepDir = 1;
        wall = null;
        wallBuilt = 0;
        claims.clear();
        enemies.clear();
    }

    public void phase(Phase p, long now) {
        if (phase == p) return;
        phase = p;
        phaseTick = now;
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("area", area);
        o.addProperty("team", team);
        o.addProperty("type", type.name());
        o.addProperty("travel", travel.name());
        o.addProperty("active", active);
        return o;
    }

    public static Mission fromJson(JsonObject o) {
        MissionType t = MissionType.parse(o.get("type").getAsString());
        Travel tr = Travel.parse(o.get("travel").getAsString());
        Mission m = new Mission(o.get("area").getAsString(), o.get("team").getAsString(),
                t == null ? MissionType.SIEGE : t, tr == null ? Travel.TACTICAL : tr);
        m.active = o.has("active") && o.get("active").getAsBoolean();
        return m;
    }
}
