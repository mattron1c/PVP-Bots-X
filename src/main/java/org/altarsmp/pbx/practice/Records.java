package org.altarsmp.pbx.practice;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.altarsmp.pbx.PbxMod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Personal bests, kept in config/pbx/practice-records.json. */
final class Records {
    private Records() {
    }

    private static JsonObject data;

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("pbx").resolve("practice-records.json");
    }

    private static JsonObject data() {
        if (data == null) {
            data = new JsonObject();
            try {
                if (Files.exists(file())) data = JsonParser.parseString(Files.readString(file())).getAsJsonObject();
            } catch (Exception e) {
                PbxMod.LOG.warn("PBX practice: could not read the records", e);
            }
        }
        return data;
    }

    static Double best(UUID player, Drill d) {
        JsonObject o = data().getAsJsonObject(player.toString());
        return o == null || !o.has(d.id()) ? null : o.get(d.id()).getAsDouble();
    }

    /** @return true when it is a new best (a first score only counts when there is something to be proud of) */
    static boolean offer(UUID player, Drill d, double score) {
        Double old = best(player, d);
        boolean better = old == null ? !d.higherIsBetter || score > 0 : d.higherIsBetter ? score > old : score < old;
        if (!better) return false;
        JsonObject o = data().getAsJsonObject(player.toString());
        if (o == null) data().add(player.toString(), o = new JsonObject());
        o.addProperty(d.id(), score);
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), data().toString());
        } catch (Exception e) {
            PbxMod.LOG.warn("PBX practice: could not save the records", e);
        }
        return true;
    }
}
