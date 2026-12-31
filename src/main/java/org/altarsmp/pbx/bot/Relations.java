package org.altarsmp.pbx.bot;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;
import org.altarsmp.pbx.PbxMod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Diplomacy between teams. Allied teams never target each other, help each other in fights
 * and share missions' "friendly" checks; hostile teams attack each other on sight, even bots
 * in neutral mode and even with bot-vs-bot or bot-vs-player fighting switched off in the config.
 * Teams with no relation (neutral) behave as before. Works for any scoreboard team, so real
 * players on a team are covered too.
 */
public final class Relations {
    private Relations() {
    }

    public enum Stance {
        ALLY, NEUTRAL, HOSTILE;

        public static Stance parse(String s) {
            if (s == null) return null;
            return switch (s.toLowerCase(Locale.ROOT)) {
                case "ally", "allies", "allied", "friend", "friends", "peace" -> ALLY;
                case "neutral", "none", "clear", "reset" -> NEUTRAL;
                case "hostile", "enemy", "enemies", "war", "rival", "rivals" -> HOSTILE;
                default -> null;
            };
        }
    }

    /** Keyed by the two lower-cased team names, sorted, joined with '|'. */
    private static final Map<String, Stance> stances = new TreeMap<>();
    private static Path file;

    private static String key(String a, String b) {
        String x = a.toLowerCase(Locale.ROOT), y = b.toLowerCase(Locale.ROOT);
        return x.compareTo(y) <= 0 ? x + "|" + y : y + "|" + x;
    }

    /** Cheap early-out for the hot paths: most servers have no relations set at all. */
    public static boolean any() {
        return !stances.isEmpty();
    }

    /**
     * Lookups by the exact names as they come in, so the hot path (every bot's target scan) does no
     * string building after the first time a pair is seen. Cleared whenever a relation changes.
     */
    private static final Map<String, Map<String, Stance>> cache = new java.util.HashMap<>();

    public static Stance get(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return Stance.NEUTRAL;
        Map<String, Stance> row = cache.computeIfAbsent(a, k -> new java.util.HashMap<>());
        Stance s = row.get(b);
        if (s == null) {
            s = a.equalsIgnoreCase(b) ? Stance.ALLY : stances.getOrDefault(key(a, b), Stance.NEUTRAL);
            if (cache.size() > 256) cache.clear();
            else row.put(b, s);
        }
        return s;
    }

    public static boolean allied(String a, String b) {
        return !a.equalsIgnoreCase(b) && get(a, b) == Stance.ALLY;
    }

    public static boolean hostile(String a, String b) {
        return get(a, b) == Stance.HOSTILE;
    }

    public static void set(String a, String b, Stance s) {
        if (a.equalsIgnoreCase(b)) return;
        if (s == Stance.NEUTRAL) stances.remove(key(a, b));
        else stances.put(key(a, b), s);
        cache.clear();
        save();
    }

    /** The team name of any entity: a bot's own team, or a player's scoreboard team. */
    public static String teamOf(LivingEntity e) {
        if (e instanceof org.altarsmp.pbx.core.BotPlayer bp && bp.bot() != null) return bp.bot().team;
        if (e instanceof Player p) {
            PlayerTeam t = p.getTeam();
            return t == null ? "" : t.getName();
        }
        return "";
    }

    /** Every team with this stance towards the given one. */
    public static List<String> with(String team, Stance s) {
        List<String> out = new ArrayList<>();
        String t = team.toLowerCase(Locale.ROOT);
        for (var e : stances.entrySet()) {
            if (e.getValue() != s) continue;
            String[] p = e.getKey().split("\\|", 2);
            if (p[0].equals(t)) out.add(p[1]);
            else if (p[1].equals(t)) out.add(p[0]);
        }
        return out;
    }

    public static Map<String, Stance> all() {
        return stances;
    }

    /** A team was renamed away or emptied: drop its relations. */
    public static void dropTeam(String team) {
        String t = team.toLowerCase(Locale.ROOT);
        if (stances.keySet().removeIf(k -> k.startsWith(t + "|") || k.endsWith("|" + t))) {
            cache.clear();
            save();
        }
    }

    public static void load(Path dir) {
        file = dir.resolve("relations.json");
        stances.clear();
        cache.clear();
        try {
            if (!Files.exists(file)) return;
            JsonObject o = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            for (var e : o.entrySet()) {
                Stance s = Stance.parse(e.getValue().getAsString());
                if (s != null && s != Stance.NEUTRAL && e.getKey().contains("|")) stances.put(e.getKey(), s);
            }
        } catch (Exception ex) {
            PbxMod.LOG.warn("PBX: could not read relations.json", ex);
        }
    }

    public static void save() {
        if (file == null) return;
        try {
            JsonObject o = new JsonObject();
            for (var e : stances.entrySet()) o.addProperty(e.getKey(), e.getValue().name().toLowerCase(Locale.ROOT));
            Files.createDirectories(file.getParent());
            Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(o));
        } catch (Exception ex) {
            PbxMod.LOG.warn("PBX: could not save relations.json", ex);
        }
    }
}
