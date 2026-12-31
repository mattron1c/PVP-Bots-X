package org.altarsmp.pbx.bot;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Brain;
import org.altarsmp.pbx.core.BotPlayer;

import java.util.EnumSet;
import java.util.UUID;

/**
 * Everything about a bot that outlives its body: identity, settings, orders and
 * stats. The {@link BotPlayer} is replaced on every respawn; this object is not.
 */
public final class Bot {

    public final UUID id;
    public String name;

    public Mode mode = Mode.HOSTILE;
    public Difficulty difficulty = Difficulty.NORMAL;
    public EnumSet<Style> styles = Style.defaults();
    public String kit = "none";
    public String team = "";
    /** "random", "name:&lt;player&gt;", "uuid:&lt;uuid&gt;", or "default". */
    public String skin = "default";
    public String skinValue;
    public String skinSignature;
    public double attackRange = 3.0;
    public double leash = 64.0;
    public double guardRadius = 12.0;
    public boolean respawn = true;
    public boolean persistent = false;
    public boolean regearOnRespawn = true;
    public boolean chatter = true;
    /** The client logo shown beside the name (looks only). */
    public ClientBrand client = ClientBrand.NONE;
    /** Shape kept while following someone. */
    public org.altarsmp.pbx.ai.team.Formations.Shape formation = org.altarsmp.pbx.ai.team.Formations.Shape.LOOSE;
    public UUID owner;
    public UUID duelOpponent;

    public final Order order = new Order();
    public final Stats stats = new Stats();

    /** Where the bot came from; also its guard post when it has none. */
    public Vec3 home = Vec3.ZERO;
    public ResourceKey<Level> dimension = Level.OVERWORLD;
    public BlockPos guardPost;

    // --- runtime only ---------------------------------------------------------
    private BotPlayer entity;
    private final Brain brain;
    public long respawnAt = -1;
    public int spawnedTick;
    /** Last automatic kit refill (config: autoRestock). */
    public long restockedAt = 1;
    /** Came from /pbx mass (selector "mass"). */
    public boolean massSpawned;
    /** The player this bot practises with (null = an ordinary bot). */
    public UUID practice;
    /** Practice dummy: does this one thing instead of fighting. */
    public org.altarsmp.pbx.practice.Drill.Role drill;
    /** The ping other players see in the tab list. */
    public int ping = 12 + java.util.concurrent.ThreadLocalRandom.current().nextInt(70);
    /** Operator freeze: the brain does nothing, the body stands still. */
    public boolean frozen;
    /** Server tick to despawn at (mass lifetime), or -1. */
    public long despawnAtTick = -1;

    public Bot(UUID id, String name) {
        this.id = id;
        this.name = name;
        this.brain = new Brain(this);
    }

    public BotPlayer entity() {
        return entity;
    }

    public void attach(BotPlayer entity) {
        this.entity = entity;
        entity.bind(this);
        brain.reset();
    }

    public void detach() {
        this.entity = null;
        brain.reset();
    }

    public boolean isSpawned() {
        return entity != null && !entity.isRemoved();
    }

    public boolean alive() {
        return isSpawned() && entity.isAlive();
    }

    public Brain brain() {
        return brain;
    }

    public boolean has(Style style) {
        return styles.contains(style);
    }
}
