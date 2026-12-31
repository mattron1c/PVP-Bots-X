package org.altarsmp.pbx.practice;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.kit.Kits;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Everything a player had before practising, written to disk first: even if the game
 * crashes in the middle of a drill, it is put back the next time they join.
 */
final class Backup {
    private Backup() {
    }

    private static Path file(UUID id) {
        return FabricLoader.getInstance().getConfigDir().resolve("pbx").resolve("practice").resolve(id + ".json");
    }

    static boolean exists(UUID id) {
        return Files.exists(file(id));
    }

    static void save(ServerPlayer p, Arena arena) throws Exception {
        RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, p.registryAccess());
        JsonObject o = new JsonObject();
        JsonArray items = new JsonArray();
        for (ItemStack s : Kits.list(p)) {
            // An item that can't be written must stop the session, not vanish.
            items.add(s.isEmpty() ? new JsonObject() : ItemStack.CODEC.encodeStart(ops, s).getOrThrow());
        }
        o.add("items", items);
        JsonArray effects = new JsonArray();
        for (MobEffectInstance e : p.getActiveEffects()) MobEffectInstance.CODEC.encodeStart(ops, e).result().ifPresent(effects::add);
        o.add("effects", effects);
        o.addProperty("dim", p.level().dimension().identifier().toString());
        o.addProperty("x", p.getX());
        o.addProperty("y", p.getY());
        o.addProperty("z", p.getZ());
        o.addProperty("yaw", p.getYRot());
        o.addProperty("pitch", p.getXRot());
        o.addProperty("mode", p.gameMode().getName());
        o.addProperty("health", p.getHealth());
        o.addProperty("absorb", p.getAbsorptionAmount());
        o.addProperty("food", p.getFoodData().getFoodLevel());
        o.addProperty("sat", p.getFoodData().getSaturationLevel());
        o.addProperty("level", p.experienceLevel);
        o.addProperty("points", Math.round(p.experienceProgress * p.getXpNeededForNextLevel()));
        o.addProperty("slot", p.getInventory().getSelectedSlot());
        if (arena != null) {
            o.addProperty("arenaMin", arena.min().asLong());
            o.addProperty("arenaMax", arena.max().asLong());
        }
        Files.createDirectories(file(p.getUUID()).getParent());
        Files.writeString(file(p.getUUID()), o.toString());
    }

    static void restore(ServerPlayer p) {
        Path f = file(p.getUUID());
        if (!Files.exists(f)) return;
        try {
            RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, p.registryAccess());
            JsonObject o = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
            List<ItemStack> items = new ArrayList<>();
            for (JsonElement e : o.getAsJsonArray("items")) {
                items.add(e.getAsJsonObject().isEmpty() ? ItemStack.EMPTY : ItemStack.CODEC.parse(ops, e).getOrThrow());
            }
            ServerLevel level = p.level().getServer().getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(o.get("dim").getAsString())));
            if (level == null) level = p.level();
            p.stopUsingItem();
            p.teleportTo(level, d(o, "x"), d(o, "y"), d(o, "z"), java.util.Set.of(), (float) d(o, "yaw"), (float) d(o, "pitch"), true);
            p.resetFallDistance();
            p.setGameMode(GameType.byName(o.get("mode").getAsString(), GameType.SURVIVAL));
            p.containerMenu.setCarried(ItemStack.EMPTY);
            Kits.wear(p, items);
            p.getInventory().setSelectedSlot(Math.max(0, Math.min(8, (int) d(o, "slot"))));
            p.removeAllEffects();
            for (JsonElement e : o.getAsJsonArray("effects")) MobEffectInstance.CODEC.parse(ops, e).result().ifPresent(p::addEffect);
            p.setHealth((float) Math.max(1, d(o, "health")));
            p.setAbsorptionAmount((float) d(o, "absorb"));
            p.clearFire();
            p.getFoodData().setFoodLevel((int) d(o, "food"));
            p.getFoodData().setSaturation((float) d(o, "sat"));
            p.setExperienceLevels((int) d(o, "level"));
            p.setExperiencePoints((int) d(o, "points"));
            // After a crash the arena is still up there: its corners were written down for exactly this.
            if (o.has("arenaMin")) Arena.remove(level, BlockPos.of(o.get("arenaMin").getAsLong()), BlockPos.of(o.get("arenaMax").getAsLong()));
            Files.delete(f);
        } catch (Exception e) {
            PbxMod.LOG.error("PBX practice: could not restore {} - the backup is kept at {}", p.getGameProfile().name(), f, e);
            try {
                Files.move(f, f.resolveSibling(f.getFileName() + ".failed"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignored) {
            }
        }
    }

    private static double d(JsonObject o, String k) {
        return o.has(k) ? o.get(k).getAsDouble() : 0;
    }
}
