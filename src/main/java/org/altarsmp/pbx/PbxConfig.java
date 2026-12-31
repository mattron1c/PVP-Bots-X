package org.altarsmp.pbx;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Global settings, stored at config/pbx/config.json. */
public final class PbxConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public int maxBots = 200;
    public boolean joinMessages = true;
    public boolean quitMessages = true;
    public boolean botFallDamage = true;
    public boolean botsFightBots = true;
    public boolean botsFightPlayers = true;
    public boolean botsFightMobs = true;
    /** Bots may break blocks to reach a target (right tool per block; dirt and leaves with anything). */
    public boolean botsBreakBlocks = true;
    public boolean ignoreCreative = true;
    public boolean followTeleport = true;
    public boolean dropsOnDeath = true;
    public int respawnSeconds = 5;
    public int botViewDistance = 4;
    public String defaultKit = "mace";
    public String defaultDifficulty = "HARD";
    public String defaultMode = "HOSTILE";
    /** Random bots get a random real player's skin from Mojang. */
    public boolean randomSkins = true;
    /** Allow Mojang lookups at all (name/UUID skins, random pool). */
    public boolean onlineSkinLookups = true;
    /** How many random skins to keep ready so spawns never wait on the network. */
    public int skinPoolTarget = 24;
    /** Random bots also borrow the skin owner's name instead of a generated one. */
    public boolean randomBotsUseSkinOwnerName = false;
    /** Remember skins of real players who join, for the random pool. */
    public boolean harvestJoinedSkins = true;
    /** Bots talk in chat (kill messages, team callouts, mission calls). Off = not a word from any of them. */
    public boolean chatter = true;
    /** Client logo beside new bots' names: "random", "off", or lunar / essential / dawn / oneclient / norisk. */
    public String clientLogos = "random";
    /** With "random": how many new bots out of 100 show a client logo at all. The rest look like plain players. */
    public int clientLogoChance = 8;
    /** Bots show a believable ping in the tab list instead of 0 ms. */
    public boolean fakePing = true;
    /** Bots refill their kit when they have been out of a fight for ten seconds. */
    public boolean autoRestock = false;

    // --- mass spawning (/pbx mass ...) ---
    /** Mode for mass-spawned bots: neutral means they only fight back. */
    public String massMode = "NEUTRAL";
    /** Mass-spawned bots are removed when they die instead of respawning. */
    public boolean massDespawnOnDeath = true;
    /** Minutes before a mass-spawned bot despawns on its own (0 = never). */
    public int massLifetimeMinutes = 0;
    /** Team every mass-spawned bot joins ("" = none). /pbx mass team set name */
    public String massTeam = "";
    /** Kit and difficulty for mass spawns ("" = the normal defaults). */
    public String massKit = "";
    public String massDifficulty = "";

    // --- fighting ---
    /** Bots never give up a fight: they keep hunting the same enemy until one of them dies. */
    public boolean relentless = true;
    /** How far a relentless bot follows its enemy. */
    public int pursuitRange = 96;
    /** How far hostile bots notice enemies. */
    public int sightRange = 40;
    /** How many bots swing at one target at a time; the rest hold a ring round it (0 = everyone). */
    public int maxMeleeAttackers = 6;
    /** Health (half hearts) below which a bot that can heal pulls out. 0 = never. */
    public int retreatHealth = 6;
    /** Teamless bots fighting the same player work as a pack (only when bots don't fight each other). */
    public boolean packTactics = true;

    // --- performance ---
    /** Watches the tick time and lets bots do less while the server struggles, more again once it breathes. */
    public boolean autoPerformance = true;
    /** Bots count as players for mob spawning. Off: only real players bring mobs, however many bots stand around. */
    public boolean botsWakeMobs = false;
    /** Items a dead bot drops vanish after this many seconds (0 = five minutes, as usual). */
    public int botDropSeconds = 90;
    /** Grid path searches allowed per tick across all bots (the rest wait a tick). */
    public int pathSearchesPerTick = 6;
    /** Idle bots with no real player this close think 4x less often. */
    public int dormantDistance = 64;
    /** Bots may gather, craft and do other non-PvP chores. */
    public boolean botsLifeSkills = true;
    /** Bots with no orders roam around their home (or their squad leader) and do chores. */
    public boolean botsRoam = true;
    /** How far from home a roaming bot goes. */
    public int roamRadius = 20;
    /** Squad play for bots on the same team / with the same owner. */
    public boolean botsTeamwork = true;
    /** Far-away fighting bots (no real player within this many blocks) think every other tick. 0 = off. */
    public int farThinkDistance = 96;
    /** Who hears mission callouts: "ops" (the team plus operators), "team" or "off". */
    public String missionCallouts = "ops";
    public boolean showHudInfo = true;

    public static PbxConfig load(Path file) {
        try {
            if (Files.exists(file)) {
                PbxConfig c = GSON.fromJson(Files.readString(file), PbxConfig.class);
                if (c != null) return c;
            }
        } catch (Exception e) {
            PbxMod.LOG.warn("PBX: could not read {}, using defaults", file, e);
        }
        PbxConfig c = new PbxConfig();
        c.save(file);
        return c;
    }

    public void save(Path file) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(this));
        } catch (IOException e) {
            PbxMod.LOG.warn("PBX: could not save {}", file, e);
        }
    }
}
