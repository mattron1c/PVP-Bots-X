package org.altarsmp.pbx.bot;

import java.util.UUID;

/** A standing order. Mutable on purpose: commands and the GUI edit it in place. */
public final class Order {
    public enum Type { NONE, FOLLOW, HOLD, MARCH, ATTACK, PATROL }

    public Type type = Type.NONE;
    public UUID subject;          // leader (FOLLOW) or quarry (ATTACK)
    public double x, y, z;        // HOLD / MARCH / PATROL point A
    public double x2, y2, z2;     // PATROL point B
    public boolean patrolLeg;

    public String describe() {
        return switch (type) {
            case NONE -> "none";
            case FOLLOW -> "follow";
            case HOLD -> String.format("hold %.0f %.0f %.0f", x, y, z);
            case MARCH -> String.format("march %.0f %.0f %.0f", x, y, z);
            case ATTACK -> "attack";
            case PATROL -> String.format("patrol %.0f,%.0f <-> %.0f,%.0f", x, z, x2, z2);
        };
    }
}
