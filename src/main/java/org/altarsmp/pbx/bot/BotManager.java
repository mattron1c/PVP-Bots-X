package org.altarsmp.pbx.bot;

import com.google.common.collect.LinkedHashMultimap;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.core.BotPlayer;
import org.altarsmp.pbx.core.FakeConnection;
import org.altarsmp.pbx.core.FakeListener;
import org.altarsmp.pbx.skin.SkinService;
import org.altarsmp.pbx.util.NameGen;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Owns every bot: spawning real players onto the server, live skin changes,
 * death/respawn, kills and stats, and persistence to world/pbx/bots.json.
 */
public final class BotManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Map<UUID, Bot> bots = new LinkedHashMap<>();
    private MinecraftServer server;

    public void attach(MinecraftServer server) {
        this.server = server;
    }

    public MinecraftServer server() {
        return server;
    }

    public Collection<Bot> all() {
        return bots.values();
    }

    public int count() {
        return bots.size();
    }

    public Bot get(UUID id) {
        return bots.get(id);
    }

    public Bot byName(String name) {
        for (Bot b : bots.values()) if (b.name.equalsIgnoreCase(name)) return b;
        return null;
    }

    public static Bot of(Entity e) {
        return e instanceof BotPlayer bp ? bp.bot() : null;
    }

    /** How many other bots already fight this entity - squads spread their targets. */
    private long attackCacheTick = -1;
    private final java.util.Map<UUID, Integer> attackCache = new java.util.HashMap<>();

    /**
     * How many other bots are on this target. Counted once per tick: target
     * scoring asks this for every candidate of every bot, which was
     * bots x players x bots work per think with big armies.
     */
    public int attackersOn(UUID target, Bot except) {
        long now = server == null ? 0 : server.getTickCount();
        if (now != attackCacheTick) {
            attackCacheTick = now;
            attackCache.clear();
            for (Bot b : bots.values()) {
                if (!b.alive()) continue;
                LivingEntity t = b.brain().target();
                if (t != null) attackCache.merge(t.getUUID(), 1, Integer::sum);
            }
        }
        int n = attackCache.getOrDefault(target, 0);
        if (except != null && except.alive()) {
            LivingEntity t = except.brain().target();
            if (t != null && t.getUUID().equals(target)) n--;
        }
        return n;
    }

    // --- spawning ------------------------------------------------------------------

    public static final class SpawnRequest {
        public String name;
        public ServerLevel level;
        public Vec3 pos;
        public float yaw;
        public String kit;
        public Difficulty difficulty;
        public Mode mode;
        public String skin = "auto";     // auto | random | default | name:X | uuid:X
        public UUID owner;
        public String team = "";
    }

    /**
     * Creates and spawns a bot. Skins that need Mojang are resolved off-thread
     * and applied live when they arrive, so the spawn itself never waits.
     */
    public Bot spawn(SpawnRequest req) {
        if (bots.size() >= PbxMod.config().maxBots) throw new IllegalStateException("Bot limit reached (" + PbxMod.config().maxBots + ")");
        boolean randomName = req.name == null || req.name.isBlank() || req.name.equalsIgnoreCase("random");
        Optional<SkinService.Skin> randomSkin = Optional.empty();
        String skinMode = req.skin == null ? "auto" : req.skin;
        if (skinMode.equals("auto")) skinMode = (randomName && PbxMod.config().randomSkins) ? "random" : "name:" + req.name;
        if (skinMode.equals("random")) randomSkin = PbxMod.skins().takeRandom();

        String name;
        if (randomName) {
            name = (PbxMod.config().randomBotsUseSkinOwnerName && randomSkin.isPresent())
                    ? randomSkin.get().owner() : NameGen.next(this::nameTaken);
        } else {
            name = req.name;
        }
        if (nameTaken(name)) name = NameGen.uniquify(name, this::nameTaken);
        if (name.length() > 16) name = name.substring(0, 16);
        if (!name.matches("[A-Za-z0-9_]{1,16}")) name = NameGen.next(this::nameTaken);

        UUID id = UUID.nameUUIDFromBytes(("PBXBot:" + name.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
        Bot bot = new Bot(id, name);
        bot.kit = req.kit == null ? PbxMod.config().defaultKit : req.kit;
        bot.difficulty = req.difficulty == null ? Difficulty.parse(PbxMod.config().defaultDifficulty, Difficulty.HARD) : req.difficulty;
        bot.mode = req.mode == null ? Mode.parse(PbxMod.config().defaultMode, Mode.HOSTILE) : req.mode;
        bot.owner = req.owner;
        bot.team = req.team == null ? "" : req.team;
        bot.home = req.pos;
        bot.dimension = req.level.dimension();
        bot.client = ClientBrand.forNew(PbxMod.config().clientLogos);
        suitStyle(bot);
        randomSkin.ifPresent(s -> setSkinData(bot, "random", s));
        if (skinMode.equals("default")) bot.skin = "default";
        bots.put(id, bot);
        place(bot, req.level, req.pos, req.yaw, true);
        suitStyle(bot);         // again, now that "random" has turned into a real kit
        if (skinMode.startsWith("name:") || skinMode.startsWith("uuid:")) changeSkin(bot, skinMode, null);
        if (skinMode.equals("random") && randomSkin.isEmpty()) queueRandomSkin(bot);
        return bot;
    }

    /** Kits imply a fighting style: what lies on the hotbar is what the kit is about, custom kits included. */
    public static void suitStyle(Bot bot) {
        EnumSet<Style> s = bot.styles;
        boolean mace, axe, spear, crystal;
        if (bot.alive()) {
            var inv = bot.entity().getInventory();
            mace = spear = crystal = false;
            for (int i = 0; i < 9; i++) {
                var it = inv.getItem(i);
                mace |= org.altarsmp.pbx.util.Gear.MACE.test(it);
                spear |= org.altarsmp.pbx.util.Gear.SPEAR.test(it);
                crystal |= org.altarsmp.pbx.util.Gear.CRYSTAL.test(it) || org.altarsmp.pbx.util.Gear.ANCHOR.test(it);
            }
            axe = bot.kit.equals("axe") || org.altarsmp.pbx.util.Gear.AXE.test(inv.getItem(0));
        } else {
            mace = bot.kit.endsWith("mace");
            spear = bot.kit.startsWith("spear");
            axe = bot.kit.equals("axe");
            crystal = bot.kit.equals("crystal") || bot.kit.equals("anchor");
        }
        favour(s, Style.FAVOR_MACE, mace);
        favour(s, Style.FAVOR_SPEAR, spear);
        favour(s, Style.FAVOR_AXE, axe);
        favour(s, Style.FAVOR_SWORD, !mace && !spear && !axe);
        // The spare elytra and mace in a crystal kit are for getting around, not for dive-bombing all fight long.
        if (crystal && !mace) s.remove(Style.ELYTRA_DIVE);
        else if (mace) s.add(Style.ELYTRA_DIVE);
    }

    private static void favour(EnumSet<Style> s, Style style, boolean on) {
        if (on) s.add(style);
        else s.remove(style);
    }

    public boolean nameTaken(String name) {
        if (byName(name) != null) return true;
        return server != null && server.getPlayerList().getPlayerByName(name) != null;
    }

    private GameProfile profile(Bot bot) {
        if (bot.skinValue == null || bot.skinValue.isEmpty()) return new GameProfile(bot.id, bot.name);
        LinkedHashMultimap<String, Property> props = LinkedHashMultimap.create();
        props.put("textures", new Property("textures", bot.skinValue, bot.skinSignature));
        return new GameProfile(bot.id, bot.name, new PropertyMap(props));
    }

    /** Puts the bot's body into the world as a fully registered player. */
    private void place(Bot bot, ServerLevel level, Vec3 pos, float yaw, boolean gear) {
        // A body placed now must not be swept away by the cleanup of the one that just died.
        pendingRemoval.remove(bot.id);
        bot.respawnAt = -1;
        GameProfile profile = profile(bot);
        BotPlayer body = new BotPlayer(server, level, profile, PbxMod.config().botViewDistance);
        body.snapTo(pos.x, pos.y, pos.z, yaw, 0f);
        FakeConnection connection = new FakeConnection();
        CommonListenerCookie cookie = new CommonListenerCookie(profile, PbxMod.config().fakePing ? bot.ping : 0, body.clientInformation(), false);
        server.getPlayerList().placeNewPlayer(connection, body, cookie);
        try {
            body.connection = new FakeListener(server, connection, body, cookie);
            body.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        } catch (Throwable t) {
            PbxMod.LOG.warn("PBX: bot listener setup failed for {}", bot.name, t);
        }
        // placeNewPlayer may have loaded old player data into another world; put it back.
        if (body.level() != level) {
            body.teleportTo(level, pos.x, pos.y, pos.z, java.util.Set.of(), yaw, 0f, true);
        } else {
            body.connection.teleport(pos.x, pos.y, pos.z, yaw, 0f);
        }
        body.setDeltaMovement(Vec3.ZERO);
        body.fallDistance = 0;
        body.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        body.revive();
        bot.attach(body);
        bot.spawnedTick = server.getTickCount();
        if (gear) bot.kit = PbxMod.kits().apply(body, bot.kit);
        if (!bot.team.isEmpty()) PbxMod.teams().join(bot, bot.team);
        if (bot.client != ClientBrand.NONE) org.altarsmp.pbx.net.PbxNet.badgesChanged();
        server.getPlayerList().broadcastAll(new ClientboundRotateHeadPacket(body, (byte) (yaw * 256 / 360)), level.dimension());
    }

    public void despawn(Bot bot, boolean forget) {
        BotPlayer body = bot.entity();
        if (body != null && !body.isRemoved()) {
            try {
                server.getPlayerList().remove(body);
                if (PbxMod.config().quitMessages) {
                    server.getPlayerList().broadcastSystemMessage(
                            Component.translatable("multiplayer.player.left", body.getDisplayName()).withStyle(ChatFormatting.YELLOW), false);
                }
            } catch (Throwable t) {
                body.discard();
            }
        }
        bot.detach();
        if (forget) {
            bots.remove(bot.id);
            deletePlayerData(bot);
            PbxMod.teams().forget(bot.name);
            org.altarsmp.pbx.ai.mission.Missions.forget(bot);
        }
    }

    private boolean aiPaused;

    /** Global AI pause (/pbx pause): every bot stands still until resumed. */
    public boolean aiPaused() {
        return aiPaused;
    }

    public void setAiPaused(boolean v) {
        aiPaused = v;
    }

    public void despawnAll() {
        for (Bot b : new ArrayList<>(bots.values())) {
            despawn(b, false);
            // Non-persistent bots don't come back after a restart: take them off the scoreboard now.
            if (!b.persistent) PbxMod.teams().forget(b.name);
        }
    }

    /** Names of every bot PBX still knows about (spawned or waiting to respawn). */
    public java.util.List<String> names() {
        java.util.List<String> n = new ArrayList<>();
        for (Bot b : bots.values()) n.add(b.name);
        return n;
    }

    private void deletePlayerData(Bot bot) {
        try {
            Path data = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(bot.id + ".dat");
            Files.deleteIfExists(data);
            Files.deleteIfExists(server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(bot.id + ".dat_old"));
        } catch (Exception ignored) {
        }
    }

    // --- skins ----------------------------------------------------------------------

    /** Pool was dry: spawn now on the default skin, put a fresh random one on live when it arrives. */
    private void queueRandomSkin(Bot bot) {
        bot.skin = "random";
        PbxMod.skins().waitRandom(s -> server.execute(() -> {
            if (bots.get(bot.id) != bot || bot.skinValue != null) return;
            setSkinData(bot, "random", s);
            refreshProfile(bot);
        }));
    }

    private static void setSkinData(Bot bot, String source, SkinService.Skin skin) {
        bot.skin = source;
        bot.skinValue = skin.value();
        bot.skinSignature = skin.signature();
    }

    /**
     * Changes skin: "random", "default", "name:&lt;player&gt;", "uuid:&lt;uuid&gt;".
     * Lookups run off-thread; the swap itself happens on the server thread and is
     * live - clients see the new skin without the bot leaving.
     */
    public void changeSkin(Bot bot, String spec, java.util.function.Consumer<String> feedback) {
        java.util.function.Consumer<String> say = feedback == null ? s -> { } : feedback;
        if (spec.equalsIgnoreCase("default")) {
            bot.skin = "default";
            bot.skinValue = null;
            bot.skinSignature = null;
            refreshProfile(bot);
            say.accept("Skin reset to default.");
            return;
        }
        if (spec.equalsIgnoreCase("random")) {
            Optional<SkinService.Skin> s = PbxMod.skins().takeRandom();
            if (s.isEmpty()) {
                bot.skinValue = null;
                queueRandomSkin(bot);
                say.accept("No random skin ready yet - it will go on as soon as one is found ("
                        + PbxMod.skins().waiting() + " waiting).");
                return;
            }
            setSkinData(bot, "random", s.get());
            refreshProfile(bot);
            say.accept("Skin set to " + s.get().owner() + "'s.");
            return;
        }
        java.util.concurrent.CompletableFuture<Optional<SkinService.Skin>> lookup;
        String source;
        if (spec.startsWith("uuid:")) {
            UUID u = SkinService.parseUuid(spec.substring(5));
            if (u == null) {
                say.accept("That is not a valid UUID.");
                return;
            }
            lookup = PbxMod.skins().byUuid(u);
            source = "uuid:" + u;
        } else {
            String name = spec.startsWith("name:") ? spec.substring(5) : spec;
            lookup = PbxMod.skins().byName(name);
            source = "name:" + name;
        }
        lookup.thenAccept(result -> server.execute(() -> {
            if (result.isEmpty()) {
                say.accept("No skin found for " + source.substring(5) + ".");
                return;
            }
            setSkinData(bot, source, result.get());
            refreshProfile(bot);
            say.accept("Skin set from " + source.substring(5) + ".");
        }));
    }

    /** Re-sends the bot's player info and re-tracks its entity so every client reloads the skin. */
    private void refreshProfile(Bot bot) {
        BotPlayer body = bot.entity();
        if (body == null || body.isRemoved()) return;
        body.gameProfile = profile(bot);
        var list = server.getPlayerList();
        list.broadcastAll(new ClientboundPlayerInfoRemovePacket(List.of(body.getUUID())));
        list.broadcastAll(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(body)));
        ServerLevel level = (ServerLevel) body.level();
        try {
            level.getChunkSource().chunkMap.removeEntity(body);
            level.getChunkSource().chunkMap.addEntity(body);
        } catch (Throwable t) {
            PbxMod.LOG.debug("PBX: re-track failed", t);
        }
    }

    // --- death, kills, respawn ----------------------------------------------------------

    public void onBotDeath(Bot bot, DamageSource source) {
        bot.stats.deaths++;
        bot.stats.killStreak = 0;
        org.altarsmp.pbx.ai.mission.Missions.onDeath(bot);
        Entity killer = source.getEntity();
        if (killer instanceof ServerPlayer && killer != bot.entity()) {
            Bot k = of(killer);
            if (k != null) onKill(k, bot.entity());
        }
        long now = server.getTickCount();
        bot.respawnAt = bot.respawn ? now + Math.max(1, PbxMod.config().respawnSeconds) * 20L : -2;
        // Remove the body after the death animation.
        server.execute(() -> { });
        pendingRemoval.put(bot.id, now + 20);
    }

    private final Map<UUID, Long> pendingRemoval = new LinkedHashMap<>();

    public void onKill(Bot killer, LivingEntity victim) {
        if (victim instanceof net.minecraft.world.entity.player.Player) {
            killer.stats.kills++;
            org.altarsmp.pbx.ai.mission.Missions.onKill(killer);
            killer.stats.killStreak++;
            killer.stats.bestStreak = Math.max(killer.stats.bestStreak, killer.stats.killStreak);
            if (killer.alive()) killer.brain().celebrate(victim.position());
            if (killer.chatter && PbxMod.config().chatter && killer.practice == null && killer.entity() != null) {
                String[] lines = {"gg", "gg ez", "ggs", "too easy", "nice try", "L", "get good", "rip", "gg wp", "1"};
                String line = lines[java.util.concurrent.ThreadLocalRandom.current().nextInt(lines.length)];
                server.getPlayerList().broadcastSystemMessage(Component.literal("<" + killer.name + "> " + line), false);
            }
        }
    }

    private static final int SPAWNS_PER_TICK = 5;
    private final java.util.ArrayDeque<Runnable> spawnQueue = new java.util.ArrayDeque<>();

    public void queueSpawn(Runnable r) {
        spawnQueue.add(r);
    }

    public int queued() {
        return spawnQueue.size();
    }

    public void cancelSpawns() {
        spawnQueue.clear();
    }

    /**
     * The world is closing. In singleplayer the game keeps running and may open another one, so
     * every bot, queue and timer of this world has to go - or its bots turn up in (and get saved
     * into) the next world.
     */
    public void shutdown() {
        clear();
        pendingRemoval.clear();
        attackCache.clear();
        attackCacheTick = -1;
        aiPaused = false;
        org.altarsmp.pbx.ai.team.Squads.clear();
        org.altarsmp.pbx.ai.team.Formations.clear();
        org.altarsmp.pbx.ai.Crowd.clear();
        server = null;
    }

    public void tick() {
        if (server == null) return;
        long now = server.getTickCount();
        if (!pendingRemoval.isEmpty()) {
            var it = pendingRemoval.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                if (e.getValue() > now) continue;
                it.remove();
                Bot b = bots.get(e.getKey());
                if (b == null) continue;
                despawn(b, b.respawnAt == -2 && !b.persistent);
            }
        }
        // Big spawns are spread out, a few bodies per tick, instead of freezing the server.
        for (int i = 0; i < SPAWNS_PER_TICK && !spawnQueue.isEmpty(); i++) {
            try {
                spawnQueue.poll().run();
            } catch (Exception e) {
                PbxMod.LOG.warn("PBX: stopped a mass spawn: {}", e.getMessage());
                spawnQueue.clear();
            }
        }
        int respawned = 0;
        for (Bot b : new ArrayList<>(bots.values())) {
            if (b.despawnAtTick > 0 && now >= b.despawnAtTick && !b.persistent) {
                despawn(b, true);
                continue;
            }
            if (b.respawnAt > 0 && now >= b.respawnAt && !b.isSpawned() && respawned < SPAWNS_PER_TICK) {
                respawned++;
                b.respawnAt = -1;
                respawn(b);
            }
        }
        if (PbxMod.config().autoRestock && now % 100 == 0) restock(now);
        org.altarsmp.pbx.ai.team.Squads.tick(server, bots.values());
        org.altarsmp.pbx.ai.mission.Missions.tick(server, bots.values());
        if (now % 6000 == 0) save();
    }

    /** Fresh kits for bots that have been out of a fight for a while (config: autoRestock). */
    private void restock(long now) {
        for (Bot b : bots.values()) {
            if (!b.alive() || b.practice != null || b.kit.equals("none") || b.brain().target() != null || b.brain().inDanger()) continue;
            if (now - b.brain().lastHurt() < 200 || b.restockedAt > b.brain().lastHurt()) continue;
            b.restockedAt = now;
            PbxMod.kits().apply(b.entity(), b.kit);
        }
    }

    public void respawn(Bot bot) {
        ServerLevel level = server.getLevel(bot.dimension);
        if (level == null) level = server.overworld();
        Vec3 at = bot.guardPost != null ? Vec3.atBottomCenterOf(bot.guardPost) : bot.home;
        if (bot.isSpawned()) despawn(bot, false);
        place(bot, level, at, 0f, bot.regearOnRespawn);
    }

    // --- persistence ----------------------------------------------------------------------

    private Path file() {
        return server.getWorldPath(LevelResource.ROOT).resolve("pbx").resolve("bots.json");
    }

    public void save() {
        if (server == null) return;
        JsonArray arr = new JsonArray();
        for (Bot b : bots.values()) {
            if (!b.persistent) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", b.id.toString());
            o.addProperty("name", b.name);
            o.addProperty("mode", b.mode.name());
            o.addProperty("difficulty", b.difficulty.name());
            JsonArray st = new JsonArray();
            b.styles.forEach(s -> st.add(s.name()));
            o.add("styles", st);
            o.addProperty("styleRev", 10);
            o.addProperty("kit", b.kit);
            o.addProperty("team", b.team);
            o.addProperty("skin", b.skin);
            if (b.skinValue != null) o.addProperty("skinValue", b.skinValue);
            if (b.skinSignature != null) o.addProperty("skinSignature", b.skinSignature);
            o.addProperty("attackRange", b.attackRange);
            o.addProperty("leash", b.leash);
            o.addProperty("guardRadius", b.guardRadius);
            o.addProperty("respawn", b.respawn);
            o.addProperty("chatter", b.chatter);
            o.addProperty("client", b.client.name());
            o.addProperty("formation", b.formation.name());
            if (b.owner != null) o.addProperty("owner", b.owner.toString());
            Vec3 pos = b.isSpawned() ? b.entity().position() : b.home;
            o.addProperty("x", pos.x);
            o.addProperty("y", pos.y);
            o.addProperty("z", pos.z);
            o.addProperty("homeX", b.home.x);
            o.addProperty("homeY", b.home.y);
            o.addProperty("homeZ", b.home.z);
            o.addProperty("dimension", (b.isSpawned() ? b.entity().level().dimension() : b.dimension).identifier().toString());
            if (b.guardPost != null) o.addProperty("guardPost", b.guardPost.asLong());
            o.add("order", GSON.toJsonTree(b.order));
            o.add("stats", GSON.toJsonTree(b.stats));
            arr.add(o);
        }
        try {
            Files.createDirectories(file().getParent());
            // Write beside it, then swap: a crash half way never leaves a broken bots.json.
            Path tmp = file().resolveSibling("bots.json.tmp");
            Files.writeString(tmp, GSON.toJson(arr));
            Files.move(tmp, file(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            PbxMod.LOG.warn("PBX: could not save bots.json", e);
        }
    }

    public void loadAndSpawn() {
        Path f = file();
        if (!Files.exists(f)) return;
        try {
            JsonArray arr = JsonParser.parseString(Files.readString(f)).getAsJsonArray();
            for (JsonElement el : arr) try {
                JsonObject o = el.getAsJsonObject();
                Bot b = new Bot(UUID.fromString(o.get("id").getAsString()), o.get("name").getAsString());
                b.persistent = true;
                int rev = o.has("styleRev") ? o.get("styleRev").getAsInt() : 1;
                b.mode = Mode.parse(str(o, "mode"), Mode.HOSTILE);
                b.difficulty = Difficulty.parse(str(o, "difficulty"), Difficulty.HARD);
                if (o.has("styles")) {
                    b.styles.clear();
                    for (JsonElement s : o.getAsJsonArray("styles")) {
                        Style st = Style.parse(s.getAsString());
                        if (st != null) b.styles.add(st);
                    }
                    // Bots saved before V2 get the new techniques switched on.
                    if (!o.has("styleRev")) for (Style ns : new Style[]{Style.ATTRIBUTE_SWAP, Style.HEAD_WEB, Style.BUBBLE_WEB,
                            Style.BREAK_WEBS, Style.JUMP_RESET, Style.HIT_SELECT, Style.S_TAP, Style.LAVA, Style.SPRINT_JUMP}) b.styles.add(ns);
                    if (rev < 3) for (Style ns : new Style[]{Style.SPEAR_SPAM, Style.SPEAR_REACH, Style.SPEAR_LUNGE, Style.WIND_CHAIN}) b.styles.add(ns);
                    if (rev < 4) for (Style ns : new Style[]{Style.WIND_PEARL, Style.BACKSTAB, Style.REDIVE}) b.styles.add(ns);
                    if (rev < 8) for (Style ns : new Style[]{Style.RELENTLESS, Style.FLANK, Style.DUEL_SENSE, Style.PEARL_CATCH,
                            Style.WEB_RUNNERS, Style.MENDING, Style.CHORUS}) b.styles.add(ns);
                    if (rev < 7) for (Style ns : new Style[]{Style.ROAM, Style.TEAMWORK, Style.DODGE_ARROWS, Style.SOCIAL}) b.styles.add(ns);
                    if (rev < 6) for (Style ns : new Style[]{Style.LIFE_SKILLS, Style.BOAT_CHASE}) b.styles.add(ns);
                    if (rev < 5) for (Style ns : new Style[]{Style.MINE_THROUGH, Style.WALL_WEB, Style.CROUCH_HITS, Style.SMASH_TOTEM}) b.styles.add(ns);
                }
                b.kit = str(o, "kit", "none");
                b.team = str(o, "team", "");
                b.skin = str(o, "skin", "default");
                b.skinValue = str(o, "skinValue");
                b.skinSignature = str(o, "skinSignature");
                b.attackRange = o.has("attackRange") ? o.get("attackRange").getAsDouble() : 3.0;
                b.leash = o.has("leash") ? o.get("leash").getAsDouble() : 64;
                b.guardRadius = o.has("guardRadius") ? o.get("guardRadius").getAsDouble() : 12;
                b.respawn = !o.has("respawn") || o.get("respawn").getAsBoolean();
                // Before V13 "chatter" was copied from the server setting; now that setting rules them all.
                b.chatter = rev < 9 || !o.has("chatter") || o.get("chatter").getAsBoolean();
                ClientBrand brand = ClientBrand.parse(str(o, "client", ""));
                // Up to V13 four out of five bots had a logo: old worlds get the new, rarer mix once.
                if (rev < 10 && "random".equalsIgnoreCase(PbxMod.config().clientLogos)) brand = null;
                b.client = brand == null ? ClientBrand.forNew(PbxMod.config().clientLogos) : brand;
                var shape = org.altarsmp.pbx.ai.team.Formations.Shape.parse(str(o, "formation", ""));
                if (shape != null) b.formation = shape;
                // V1/V2 made the spawner the owner of every command bot, so they never fought them. Clear that.
                if (o.has("owner") && rev >= 3) b.owner = UUID.fromString(o.get("owner").getAsString());
                b.home = new Vec3(o.get("homeX").getAsDouble(), o.get("homeY").getAsDouble(), o.get("homeZ").getAsDouble());
                b.dimension = ResourceKey.create(Registries.DIMENSION, Identifier.parse(str(o, "dimension", "minecraft:overworld")));
                if (o.has("guardPost")) b.guardPost = BlockPos.of(o.get("guardPost").getAsLong());
                if (o.has("order")) {
                    Order saved = GSON.fromJson(o.get("order"), Order.class);
                    b.order.type = saved.type;
                    b.order.subject = saved.subject;
                    b.order.x = saved.x; b.order.y = saved.y; b.order.z = saved.z;
                    b.order.x2 = saved.x2; b.order.y2 = saved.y2; b.order.z2 = saved.z2;
                }
                if (o.has("stats")) {
                    Stats s = GSON.fromJson(o.get("stats"), Stats.class);
                    b.stats.kills = s.kills; b.stats.deaths = s.deaths; b.stats.hits = s.hits;
                    b.stats.crits = s.crits; b.stats.smashes = s.smashes; b.stats.damageDealt = s.damageDealt;
                    b.stats.damageTaken = s.damageTaken; b.stats.bestSmash = s.bestSmash; b.stats.bestStreak = s.bestStreak;
                    b.stats.bestCombo = s.bestCombo;
                }
                ServerLevel level = server.getLevel(b.dimension);
                if (level == null) level = server.overworld();
                bots.put(b.id, b);
                place(b, level, new Vec3(o.get("x").getAsDouble(), o.get("y").getAsDouble(), o.get("z").getAsDouble()), 0f, true);
            } catch (Exception one) {
                PbxMod.LOG.warn("PBX: skipped a saved bot that could not be restored", one);
            }
            PbxMod.LOG.info("PBX: restored {} persistent bot(s)", arr.size());
        } catch (Exception e) {
            PbxMod.LOG.warn("PBX: could not load bots.json - kept a copy as bots.json.bad", e);
            try {
                Files.copy(f, f.resolveSibling("bots.json.bad"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignored) {
            }
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }

    private static String str(JsonObject o, String k, String def) {
        String s = str(o, k);
        return s == null ? def : s;
    }

    public void clear() {
        spawnQueue.clear();
        despawnAll();
        bots.clear();
    }

    public static ResourceKey<Level> overworld() {
        return Level.OVERWORLD;
    }
}
