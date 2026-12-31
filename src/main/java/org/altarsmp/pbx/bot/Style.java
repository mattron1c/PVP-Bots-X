package org.altarsmp.pbx.bot;

import java.util.EnumSet;
import java.util.Locale;

/** Per-bot behaviour switches. Item-driven: a flag only matters if the bot carries the gear. */
public enum Style {
    CRITS("Jump Crits", "Jump and hit on the way down.", true),
    WTAP("W-Tap", "Reset sprint between hits for extra knockback.", true),
    STRAFE("Strafe", "Circle-strafe and side-step in melee.", true),
    CROUCH_TECH("Crouch Tech", "Crouch between swings to shrink the hitbox.", false),
    FAVOR_SWORD("Favor Sword", "Prefer a sword.", true),
    FAVOR_AXE("Favor Axe", "Prefer an axe.", false),
    FAVOR_MACE("Favor Mace", "Build every fight around the mace.", false),
    FAVOR_SPEAR("Favor Spear", "Prefer a spear: jabs and charges.", false),
    USE_SHIELD("Shield", "Block incoming hits with a shield.", true),
    AXE_SHIELD_BREAK("Axe Shield Break", "Swap to an axe to disable shields.", true),
    WIND_SLAM("Wind-Charge Slam", "Launch on wind charges and mace-smash on the way down.", true),
    MACE_STUN_SLAM("Stun Slam", "Axe the shield, then mace in the same window.", true),
    ELYTRA_DIVE("Elytra Dive", "Climb on rockets and dive-bomb with the mace.", true),
    MACE_COUNTER("Mace Counter", "Dodge, block or web incoming mace smashes.", true),
    BREACH_SWAP("Breach Swap", "Breach mace vs. heavy armour, density otherwise.", true),
    SPEAR_CHARGE("Spear Charge", "Sprint-charge with a spear for kinetic damage.", true),
    WIND_KNOCKBACK("Wind Knockback", "Shoot wind charges to knock enemies up and away.", true),
    COBWEB("Cobwebs", "Web targets, and web the landing spot of a mace diver.", true),
    HEAL_POTS("Healing Pots", "Splash or drink healing when low.", true),
    BUFF_POTS("Buff Pots", "Keep strength, speed and fire resistance up.", true),
    GAPPLE("Golden Apples", "Eat a gapple when hurt.", true),
    FOOD("Eat Food", "Eat when hungry and safe.", true),
    TOTEM("Auto Totem", "Keep a totem in the off hand.", true),
    CRYSTAL("End Crystals", "Place obsidian and crystals, then pop them.", true),
    ANCHOR("Respawn Anchors", "Charge and detonate anchors outside the Nether.", true),
    PEARL("Ender Pearls", "Pearl in to close gaps and out to escape.", true),
    RANGED("Bows & Crossbows", "Shoot at range.", true),
    TRIDENT("Trident", "Throw tridents; riptide in rain or water.", true),
    PLACE_BLOCKS("Place Blocks", "Pillar up to reach targets above.", true),
    WATER_CLUTCH("Water Clutch", "MLG water bucket on long falls.", true),
    FIGHT_MOBS("Fight Mobs", "Attack hostile mobs nearby.", true),
    RETREAT("Retreat", "Back off to heal when low.", true),
    ATTRIBUTE_SWAP("Attribute Swap", "Hit with the mace or axe while the previous weapon's damage still applies.", true),
    HEAD_WEB("Head Web", "Plate under their feet, web on their head - no water or web escape.", true),
    BUBBLE_WEB("Bubble Web", "Web own feet and head when nearly dead, then heal inside.", true),
    BREAK_WEBS("Cut Webs", "Cut through webs instead of swinging through them.", true),
    JUMP_RESET("Jump Reset", "Jump the instant you are hit to cut knockback.", true),
    HIT_SELECT("Hit Select", "Time hits around the enemy's swing and invulnerability frames.", true),
    S_TAP("S-Tap", "Step back after a hit to stay out of their combo.", true),
    LAVA("Lava", "Pour lava at their feet and scoop it back (UHC).", true),
    SPRINT_JUMP("Sprint-Jump Chase", "Sprint-jump to close distance faster.", true),
    SPEAR_SPAM("Spear Swap Spam", "Hold a fast item, flick to the spear and jab - no spear cooldown.", true),
    SPEAR_REACH("Spear Reach Swap", "Measure reach with the spear, land the hit with the mace or axe.", true),
    SPEAR_LUNGE("Spear Lunge", "Jab with a Lunge spear to dash at far-away targets.", true),
    WIND_CHAIN("Wind Burst Chain", "Chain smash after smash off Wind Burst rebounds.", true),
    WIND_PEARL("Wind Pearl", "Pearl straight up, wind charge into it - teleport high and smash down.", true),
    BACKSTAB("Back Stab", "Circle to the enemy's back and dive from behind them.", true),
    REDIVE("Elytra Re-Dive", "Rocket straight back up after a dive smash instead of landing.", true),
    MINE_THROUGH("Mine Through", "Break blocks in the way to a target: the right tool per block, anything for dirt and leaves.", true),
    WALL_WEB("Wall Web", "Web the wall behind them and knock them into it: head stuck, feet open to hits.", true),
    CROUCH_HITS("Crouch Hits", "Duck on some hits and crits to shrink the hitbox for their reply.", true),
    SMASH_TOTEM("Smash Totem", "Swap to a totem at the last moment before a mace smash or dive lands.", true),
    LIFE_SKILLS("Life Skills", "Between fights: loot, wear better armour, craft what ran out, cook, chop wood, mine stone.", true),
    BOAT_CHASE("Boat Chase", "Chase targets onto the water by boat - chop wood and craft one if needed.", true),
    ROAM("Roam", "With no orders, wander around home (or with the squad) and chop wood or mine stone.", true),
    TEAMWORK("Teamwork", "Squad play: focus fire, surround, peel for low mates, regroup, share gear, heal mates.", true),
    DODGE_ARROWS("Dodge Arrows", "Shield or side-step incoming arrows; weave in on someone drawing a bow.", true),
    SOCIAL("Social", "Greet bots, look back and wave at players who stare, hang out with friends.", true),
    RELENTLESS("Relentless", "Never gives up on a fight: keeps hunting the same enemy until one of them dies.", true),
    FLANK("Flanking", "Curve in, swing wide with the squad, come from behind, bait the first swing.", true),
    DUEL_SENSE("Duel Sense", "Plan steps ahead: in as our swing is ready, out while theirs is. Learns your habits.", true),
    PEARL_CATCH("Pearl Catch", "Run or pearl to where an enemy's pearl is going to land.", true),
    WEB_RUNNERS("Web Runners", "Web an enemy who turns and runs.", true),
    MENDING("Mend Armour", "Throw XP bottles to repair Mending gear when there is room.", true),
    CHORUS("Chorus Escape", "Eat chorus fruit to get out from under someone.", true);

    public final String label;
    public final String description;
    public final boolean defaultOn;

    Style(String label, String description, boolean defaultOn) {
        this.label = label;
        this.description = description;
        this.defaultOn = defaultOn;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static Style parse(String s) {
        if (s == null) return null;
        String n = s.replace('-', '_');
        for (Style f : values()) if (f.name().equalsIgnoreCase(n)) return f;
        return null;
    }

    public static EnumSet<Style> defaults() {
        EnumSet<Style> set = EnumSet.noneOf(Style.class);
        for (Style s : values()) if (s.defaultOn) set.add(s);
        return set;
    }
}
