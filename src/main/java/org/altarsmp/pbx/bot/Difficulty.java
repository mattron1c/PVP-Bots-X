package org.altarsmp.pbx.bot;

/**
 * Skill tuning. Every number is something real players vary on: reaction time,
 * aim error, crosshair speed, leading moving targets, crit rate, re-totem speed.
 */
public enum Difficulty {
    //               react noise  slew  predict combo shield util totem charge wtap strafe gapHp
    EASY  ("Easy",   8, 11f,  0.22f, false, 0.25f, 0.30f, 1.8f, 30, 0.80f, 0.10f, 0.20f, 6f),
    NORMAL("Normal", 4,  5f,  0.40f, false, 0.55f, 0.60f, 1.25f, 14, 0.88f, 0.45f, 0.55f, 8f),
    HARD  ("Hard",   2,  2f,  0.65f, true,  0.85f, 0.85f, 1.0f, 6, 0.92f, 0.80f, 0.80f, 11f),
    ELITE ("Elite",  1,  0.9f, 0.82f, true, 0.95f, 0.95f, 0.8f, 3, 0.94f, 0.95f, 0.95f, 13f),
    INSANE("Insane", 0,  0.3f, 0.95f, true, 1.00f, 1.00f, 0.6f, 1, 0.96f, 1.00f, 1.00f, 14f);

    public final String label;
    public final int reactionTicks;
    public final float aimNoise;
    public final float aimSlew;
    public final boolean predicts;
    public final float combo;
    public final float shieldSkill;
    public final float utilityCooldown;
    public final int totemDelay;
    public final float chargeThreshold;
    public final float wtapChance;
    public final float strafeSkill;
    public final float gappleBelow;

    Difficulty(String label, int reactionTicks, float aimNoise, float aimSlew, boolean predicts, float combo,
               float shieldSkill, float utilityCooldown, int totemDelay, float chargeThreshold,
               float wtapChance, float strafeSkill, float gappleBelow) {
        this.label = label;
        this.reactionTicks = reactionTicks;
        this.aimNoise = aimNoise;
        this.aimSlew = aimSlew;
        this.predicts = predicts;
        this.combo = combo;
        this.shieldSkill = shieldSkill;
        this.utilityCooldown = utilityCooldown;
        this.totemDelay = totemDelay;
        this.chargeThreshold = chargeThreshold;
        this.wtapChance = wtapChance;
        this.strafeSkill = strafeSkill;
        this.gappleBelow = gappleBelow;
    }

    public static Difficulty parse(String s, Difficulty fallback) {
        if (s == null) return fallback;
        for (Difficulty d : values()) if (d.name().equalsIgnoreCase(s)) return d;
        return fallback;
    }
}
