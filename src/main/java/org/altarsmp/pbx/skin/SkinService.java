package org.altarsmp.pbx.skin;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.mojang.authlib.properties.Property;
import net.minecraft.server.level.ServerPlayer;
import org.altarsmp.pbx.PbxMod;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Real player skins, signed by Mojang, so every client renders them.
 *
 * <p>Three sources:
 * <ul>
 *   <li><b>By name or UUID</b> - Mojang profile API, then the session server
 *       with {@code unsigned=false} for the signed textures.</li>
 *   <li><b>Completely random</b> - a background worker generates plausible
 *       usernames, asks Mojang's bulk endpoint which of them exist (ten per
 *       request), and fetches skins for the hits, skipping accounts on the
 *       default Steve/Alex skin. A pool of ready skins is kept topped up so a
 *       spawn never waits on the network. Nothing here is limited to players
 *       who have been on the server.</li>
 *   <li><b>Harvest</b> - skins of real players who join (optional).</li>
 * </ul>
 * Everything is cached in config/pbx/skins.json.
 */
public final class SkinService {

    public record Skin(String value, String signature, String owner, String ownerId) {
        public boolean present() {
            return value != null && !value.isEmpty();
        }
        public Property property() {
            return new Property("textures", value, signature);
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path file;
    private final Map<String, Skin> cache = new ConcurrentHashMap<>();
    private final ConcurrentLinkedDeque<Skin> pool = new ConcurrentLinkedDeque<>();
    /** Bots spawned while the pool was dry, waiting for a fresh random skin. */
    private final java.util.concurrent.ConcurrentLinkedQueue<java.util.function.Consumer<Skin>> waiters = new java.util.concurrent.ConcurrentLinkedQueue<>();
    /** Owners handed out recently, so a mass spawn doesn't repeat skins. */
    private final java.util.ArrayDeque<String> recent = new java.util.ArrayDeque<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
    private final ExecutorService lookups = Executors.newFixedThreadPool(2, r -> daemon(r, "PBX-Skins"));
    private final AtomicBoolean running = new AtomicBoolean(true);
    private volatile long backoffUntil;
    private Thread filler;

    public SkinService(Path file) {
        this.file = file;
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    public int poolSize() {
        return pool.size();
    }

    public int cachedCount() {
        return cache.size();
    }

    // --- persistence -------------------------------------------------------------

    public void load() {
        try {
            if (Files.exists(file)) {
                Map<String, Skin> loaded = GSON.fromJson(Files.readString(file),
                        new TypeToken<HashMap<String, Skin>>() { }.getType());
                if (loaded != null) cache.putAll(loaded);
            }
        } catch (Exception e) {
            PbxMod.LOG.warn("PBX: could not read skins.json", e);
        }
        // Previously seen random skins seed the pool, shuffled.
        List<Skin> seeds = randomCached();
        java.util.Collections.shuffle(seeds);
        for (Skin s : seeds) if (s.present() && pool.size() < 8) pool.add(s);
    }

    public void save() {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(cache));
        } catch (Exception e) {
            PbxMod.LOG.warn("PBX: could not save skins.json", e);
        }
    }

    public void start() {
        if (filler != null) return;
        filler = daemon(this::fillLoop, "PBX-SkinPool");
        filler.start();
    }

    public void shutdown() {
        running.set(false);
        lookups.shutdownNow();
        if (filler != null) filler.interrupt();
        save();
    }

    // --- public API ------------------------------------------------------------------

    /** A random real player's skin; never blocks. Empty if the pool is dry and offline. */
    public Optional<Skin> takeRandom() {
        if (filler == null && PbxMod.config().onlineSkinLookups) start();
        Skin s = pool.pollFirst();
        if (s == null) {
            // Dry pool: reuse one the random worker found before - never a skin of someone who just
            // joined this server - and not one handed out a moment ago.
            List<Skin> all = randomCached();
            all.removeIf(k -> recent.contains(k.owner()));
            if (!all.isEmpty()) s = all.get(ThreadLocalRandom.current().nextInt(all.size()));
        }
        if (s != null) remember(s);
        return Optional.ofNullable(s);
    }

    /**
     * Hands a fresh random skin to {@code then} as soon as the worker finds one
     * (on the worker thread - hop to the server thread yourself).
     */
    public void waitRandom(java.util.function.Consumer<Skin> then) {
        if (filler == null && PbxMod.config().onlineSkinLookups) start();
        Skin s = pool.pollFirst();
        if (s != null) {
            remember(s);
            then.accept(s);
            return;
        }
        waiters.add(then);
    }

    public int waiting() {
        return waiters.size();
    }

    private synchronized void remember(Skin s) {
        recent.addLast(s.owner());
        while (recent.size() > 64) recent.removeFirst();
    }

    private List<Skin> randomCached() {
        List<Skin> out = new ArrayList<>();
        for (var e : cache.entrySet()) if (e.getKey().startsWith("rand:") && e.getValue().present()) out.add(e.getValue());
        return out;
    }

    public CompletableFuture<Optional<Skin>> byName(String name) {
        String key = "name:" + name.toLowerCase(Locale.ROOT);
        Skin cached = cache.get(key);
        if (cached != null) return CompletableFuture.completedFuture(Optional.of(cached));
        if (!PbxMod.config().onlineSkinLookups) return CompletableFuture.completedFuture(Optional.empty());
        return CompletableFuture.supplyAsync(() -> {
            try {
                JsonObject o = getJson("https://api.mojang.com/users/profiles/minecraft/" + name);
                if (o == null || !o.has("id")) return Optional.<Skin>empty();
                Optional<Skin> s = session(o.get("id").getAsString(), false);
                s.ifPresent(v -> cache.put(key, v));
                return s;
            } catch (Exception e) {
                return Optional.<Skin>empty();
            }
        }, lookups);
    }

    public CompletableFuture<Optional<Skin>> byUuid(UUID id) {
        String key = "uuid:" + id;
        Skin cached = cache.get(key);
        if (cached != null) return CompletableFuture.completedFuture(Optional.of(cached));
        if (!PbxMod.config().onlineSkinLookups) return CompletableFuture.completedFuture(Optional.empty());
        return CompletableFuture.supplyAsync(() -> {
            Optional<Skin> s = session(id.toString().replace("-", ""), false);
            s.ifPresent(v -> cache.put(key, v));
            return s;
        }, lookups);
    }

    public void harvest(ServerPlayer player) {
        if (!PbxMod.config().harvestJoinedSkins || player instanceof org.altarsmp.pbx.core.BotPlayer) return;
        for (Property p : player.getGameProfile().properties().get("textures")) {
            if (hasCustomSkin(p.value())) {
                Skin s = new Skin(p.value(), p.signature(), player.getGameProfile().name(), player.getUUID().toString());
                cache.put("name:" + player.getGameProfile().name().toLowerCase(Locale.ROOT), s);
            }
            return;
        }
    }

    // --- random pool ------------------------------------------------------------------

    private void fillLoop() {
        while (running.get()) {
            try {
                boolean wanted = !waiters.isEmpty();
                if (!PbxMod.config().onlineSkinLookups || (!wanted && pool.size() >= PbxMod.config().skinPoolTarget)
                        || System.currentTimeMillis() < backoffUntil) {
                    Thread.sleep(3000);
                    continue;
                }
                List<String> candidates = new ArrayList<>();
                for (int i = 0; i < 10; i++) candidates.add(randomName());
                List<String[]> found = bulk(candidates);
                for (String[] hit : found) {
                    if (!running.get()) return;
                    Thread.sleep(waiters.isEmpty() ? 400 : 250);
                    session(hit[0], true).ifPresent(s -> {
                        cache.put("rand:" + s.owner().toLowerCase(Locale.ROOT), s);
                        cache.put("name:" + s.owner().toLowerCase(Locale.ROOT), s);
                        var w = waiters.poll();
                        if (w != null) {
                            remember(s);
                            try {
                                w.accept(s);
                            } catch (Exception ignored) {
                            }
                        } else {
                            pool.addLast(s);
                        }
                    });
                    if (waiters.isEmpty() && pool.size() >= PbxMod.config().skinPoolTarget) break;
                }
                Thread.sleep(waiters.isEmpty() ? 1500 : 300);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                backoffUntil = System.currentTimeMillis() + 30_000;
            }
        }
    }

    private static final String ALNUM = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final String[] SYL = {"ka", "ri", "zo", "mi", "ne", "ta", "lo", "ve", "xi", "ru", "sa", "do",
            "fen", "dar", "kai", "lux", "mor", "ash", "vyn", "rek", "tor", "zen", "bel", "nyx", "gal", "qua",
            "el", "an", "os", "ix", "um", "er", "ia", "on"};
    private static final String[] WORDS = {"shadow", "pixel", "dragon", "frost", "storm", "night", "blaze", "wolf",
            "ghost", "toxic", "ninja", "craft", "mine", "pvp", "gamer", "pro", "king", "lord", "dark", "fire",
            "ice", "sky", "void", "ender", "creeper", "steve", "nova", "echo", "venom", "rogue", "sniper", "cool"};

    /** Short or common-looking names are almost all taken, which is the point. */
    static String randomName() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int kind = r.nextInt(10);
        StringBuilder b = new StringBuilder();
        if (kind < 4) {
            int len = 3 + r.nextInt(2);
            for (int i = 0; i < len; i++) b.append(ALNUM.charAt(r.nextInt(ALNUM.length())));
        } else if (kind < 7) {
            int parts = 2 + r.nextInt(2);
            for (int i = 0; i < parts; i++) b.append(SYL[r.nextInt(SYL.length)]);
        } else {
            b.append(WORDS[r.nextInt(WORDS.length)]);
            if (r.nextBoolean()) b.append(WORDS[r.nextInt(WORDS.length)]);
            if (r.nextBoolean()) b.append(r.nextInt(100));
        }
        String s = b.toString();
        return s.length() > 16 ? s.substring(0, 16) : s;
    }

    /** Which candidate names exist. Returns [uuid, name] pairs. */
    private List<String[]> bulk(List<String> names) throws Exception {
        JsonArray body = new JsonArray();
        names.forEach(body::add);
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.minecraftservices.com/minecraft/profile/lookup/bulk/byname"))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .header("User-Agent", "PVPBOTSX-Fabric")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 429) {
            backoffUntil = System.currentTimeMillis() + 60_000;
            return List.of();
        }
        List<String[]> out = new ArrayList<>();
        if (res.statusCode() != 200) return out;
        JsonElement parsed = JsonParser.parseString(res.body());
        if (!parsed.isJsonArray()) return out;
        for (JsonElement e : parsed.getAsJsonArray()) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("id") && o.has("name")) out.add(new String[]{o.get("id").getAsString(), o.get("name").getAsString()});
        }
        return out;
    }

    /** Signed textures for a profile id (dashless or dashed). */
    private Optional<Skin> session(String id, boolean requireCustom) {
        try {
            JsonObject o = getJson("https://sessionserver.mojang.com/session/minecraft/profile/" + id.replace("-", "") + "?unsigned=false");
            if (o == null || !o.has("properties")) return Optional.empty();
            for (JsonElement e : o.getAsJsonArray("properties")) {
                JsonObject p = e.getAsJsonObject();
                if (!"textures".equals(p.get("name").getAsString())) continue;
                String value = p.get("value").getAsString();
                String sig = p.has("signature") ? p.get("signature").getAsString() : null;
                if (requireCustom && !hasCustomSkin(value)) return Optional.empty();
                return Optional.of(new Skin(value, sig, o.get("name").getAsString(), dashed(o.get("id").getAsString())));
            }
        } catch (Exception ignored) {
        }
        return Optional.empty();
    }

    private JsonObject getJson(String url) throws Exception {
        if (System.currentTimeMillis() < backoffUntil) return null;
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8))
                .header("User-Agent", "PVPBOTSX-Fabric").GET().build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 429) {
            backoffUntil = System.currentTimeMillis() + 60_000;
            return null;
        }
        if (res.statusCode() != 200 || res.body().isBlank()) return null;
        JsonElement e = JsonParser.parseString(res.body());
        return e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    /** True if the textures blob names a skin URL (not the default Steve/Alex). */
    static boolean hasCustomSkin(String base64) {
        try {
            String json = new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            JsonObject tex = o.getAsJsonObject("textures");
            return tex != null && tex.has("SKIN");
        } catch (Exception e) {
            return false;
        }
    }

    public static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw.length() == 32 ? dashed(raw) : raw);
        } catch (Exception e) {
            return null;
        }
    }

    private static String dashed(String id) {
        if (id.contains("-") || id.length() != 32) return id;
        return id.substring(0, 8) + "-" + id.substring(8, 12) + "-" + id.substring(12, 16) + "-"
                + id.substring(16, 20) + "-" + id.substring(20);
    }
}
