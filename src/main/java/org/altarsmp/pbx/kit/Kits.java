package org.altarsmp.pbx.kit;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import org.altarsmp.pbx.PbxMod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Loadouts. Built-in kits cover every combat system the AI knows; custom kits
 * are saved from a player's own inventory with {@code /pbx kit save <name>}.
 */
public final class Kits {

    public static final List<String> BUILT_IN = List.of(
            "mace", "elytra-mace", "sword", "axe", "crystal", "anchor", "nethpot", "uhc", "spear", "spear-mace", "trident",
            "archer", "smp", "diamond", "iron", "pvp-practice", "none");

    private final Path dir;
    private final Map<String, JsonArray> custom = new LinkedHashMap<>();

    public Kits(Path dir) {
        this.dir = dir;
    }

    public void load() {
        custom.clear();
        try {
            Files.createDirectories(dir);
            try (var files = Files.list(dir)) {
                files.filter(f -> f.toString().endsWith(".json")).forEach(f -> {
                    try {
                        String name = f.getFileName().toString().replace(".json", "");
                        custom.put(name, JsonParser.parseString(Files.readString(f)).getAsJsonArray());
                    } catch (Exception e) {
                        PbxMod.LOG.warn("PBX: bad kit file {}", f, e);
                    }
                });
            }
        } catch (Exception e) {
            PbxMod.LOG.warn("PBX: could not read kits", e);
        }
    }

    public TreeSet<String> names() {
        TreeSet<String> all = new TreeSet<>(BUILT_IN);
        all.addAll(custom.keySet());
        all.add("random");
        return all;
    }

    public boolean exists(String name) {
        return name != null && (BUILT_IN.contains(name) || custom.containsKey(name) || name.equals("random"));
    }

    /** Equipment slots a kit stores, in menu order. */
    public static final EquipmentSlot[] EQUIPMENT = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.OFFHAND};

    /** Where kit items go: a player, or a plain map for previews and editing. */
    public interface Sink {
        void slot(int index, ItemStack stack);

        void equip(EquipmentSlot slot, ItemStack stack);

        RegistryAccess reg();
    }

    /** Saves the player's full inventory (armour and off hand included) as a kit. */
    public void save(String name, ServerPlayer player) throws Exception {
        Map<String, ItemStack> items = new LinkedHashMap<>();
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) items.put("slot:" + i, inv.getItem(i).copy());
        for (EquipmentSlot s : EQUIPMENT) items.put(s.getName(), player.getItemBySlot(s).copy());
        saveContents(name, items, player.registryAccess());
    }

    /** Saves a slot map ("slot:N" or an equipment slot name to item) as a custom kit. */
    public void saveContents(String name, Map<String, ItemStack> items, RegistryAccess reg) throws Exception {
        RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, reg);
        JsonArray arr = new JsonArray();
        items.forEach((slot, stack) -> add(arr, ops, slot, stack));
        String key = name.toLowerCase(Locale.ROOT);
        custom.put(key, arr);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(key + ".json"), arr.toString());
    }

    public boolean isCustom(String name) {
        return custom.containsKey(name);
    }

    public boolean isBuiltIn(String name) {
        return BUILT_IN.contains(name);
    }

    /** The kit's items as a slot map, built-in or custom. */
    public Map<String, ItemStack> contents(String name, RegistryAccess reg) {
        Map<String, ItemStack> out = new LinkedHashMap<>();
        fill(name, new Sink() {
            @Override public void slot(int index, ItemStack stack) { if (!stack.isEmpty()) out.put("slot:" + index, stack); }
            @Override public void equip(EquipmentSlot slot, ItemStack stack) { if (!stack.isEmpty()) out.put(slot.getName(), stack); }
            @Override public RegistryAccess reg() { return reg; }
        });
        return out;
    }

    /** A representative item for menus. */
    public ItemStack icon(String name, RegistryAccess reg) {
        if (name.equals("random")) return new ItemStack(Items.ENDER_EYE);
        if (name.equals("none")) return new ItemStack(Items.BARRIER);
        Map<String, ItemStack> c = contents(name, reg);
        for (String k : new String[]{"slot:0", "chest", "head"}) {
            ItemStack s = c.get(k);
            if (s != null && !s.isEmpty()) return s.copy();
        }
        return c.values().stream().filter(s -> !s.isEmpty()).findFirst().map(ItemStack::copy).orElse(new ItemStack(Items.CHEST));
    }

    public boolean rename(String from, String to) throws Exception {
        JsonArray arr = custom.get(from);
        if (arr == null || exists(to)) return false;
        custom.remove(from);
        Files.deleteIfExists(dir.resolve(from + ".json"));
        custom.put(to, arr);
        Files.writeString(dir.resolve(to + ".json"), arr.toString());
        return true;
    }

    /**
     * Gives a kit to a real player without wiping them: items go to their kit
     * slot when it is free, otherwise anywhere; leftovers drop at their feet.
     */
    public void give(ServerPlayer p, String name) {
        Map<String, ItemStack> items = contents(name, p.registryAccess());
        var inv = p.getInventory();
        for (var en : items.entrySet()) {
            ItemStack stack = en.getValue().copy();
            String slot = en.getKey();
            if (slot.startsWith("slot:")) {
                int i = Integer.parseInt(slot.substring(5));
                if (inv.getItem(i).isEmpty()) {
                    inv.setItem(i, stack);
                    continue;
                }
            } else {
                EquipmentSlot es = EquipmentSlot.byName(slot);
                if (p.getItemBySlot(es).isEmpty()) {
                    p.setItemSlot(es, stack);
                    continue;
                }
            }
            if (!inv.add(stack) && !stack.isEmpty()) p.drop(stack, false);
        }
        p.inventoryMenu.broadcastChanges();
    }

    private void fill(String name, Sink sink) {
        JsonArray customKit = custom.get(name);
        if (customKit != null) {
            RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, sink.reg());
            for (JsonElement e : customKit) {
                JsonObject o = e.getAsJsonObject();
                ItemStack stack = ItemStack.CODEC.parse(ops, o.get("item")).result().orElse(ItemStack.EMPTY);
                String slot = o.get("slot").getAsString();
                try {
                    if (slot.startsWith("slot:")) sink.slot(Integer.parseInt(slot.substring(5)), stack);
                    else sink.equip(EquipmentSlot.byName(slot), stack);
                } catch (Exception ignored) {
                }
            }
        } else {
            new Builder(sink).build(name);
        }
    }

    public boolean delete(String name) {
        if (custom.remove(name) == null) return false;
        try {
            Files.deleteIfExists(dir.resolve(name + ".json"));
        } catch (Exception ignored) {
        }
        return true;
    }

    private static void add(JsonArray arr, RegistryOps<JsonElement> ops, String slot, ItemStack stack) {
        if (stack.isEmpty()) return;
        ItemStack.CODEC.encodeStart(ops, stack).result().ifPresent(json -> {
            JsonObject o = new JsonObject();
            o.addProperty("slot", slot);
            o.add("item", json);
            arr.add(o);
        });
    }

    /** Clears the bot and applies a kit. Returns the kit actually used (random resolves). */
    public String apply(ServerPlayer p, String name) {
        if (name == null) name = "none";
        if (name.equals("random")) {
            List<String> pick = new ArrayList<>(BUILT_IN);
            pick.remove("none");
            name = pick.get(ThreadLocalRandom.current().nextInt(pick.size()));
        }
        p.getInventory().clearContent();
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.OFFHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            p.setItemSlot(s, ItemStack.EMPTY);
        }
        fill(name, new Sink() {
            @Override public void slot(int index, ItemStack stack) { p.getInventory().setItem(index, stack); }
            @Override public void equip(EquipmentSlot slot, ItemStack stack) { p.setItemSlot(slot, stack); }
            @Override public RegistryAccess reg() { return p.registryAccess(); }
        });
        p.getInventory().setSelectedSlot(0);
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
        p.getFoodData().setSaturation(10f);
        p.inventoryMenu.broadcastChanges();
        return name;
    }

    /** Built-in loadouts. */
    private static final class Builder {
        private final Sink sink;
        private int slot;

        Builder(Sink sink) {
            this.sink = sink;
        }

        private Holder<Enchantment> e(ResourceKey<Enchantment> key) {
            return sink.reg().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
        }

        private ItemStack it(Item item, int count, Object... ench) {
            ItemStack s = new ItemStack(item, count);
            for (int i = 0; i + 1 < ench.length; i += 2) {
                @SuppressWarnings("unchecked")
                ResourceKey<Enchantment> key = (ResourceKey<Enchantment>) ench[i];
                s.enchant(e(key), (Integer) ench[i + 1]);
            }
            return s;
        }

        private ItemStack pot(Item kind, Holder<Potion> potion) {
            return PotionContents.createItemStack(kind, potion);
        }

        private void put(ItemStack s) {
            if (slot < 36) sink.slot(slot++, s);
        }

        private void at(int index, ItemStack s) {
            sink.slot(index, s);
            slot = Math.max(slot, index + 1);
        }

        private void armor(String tier, boolean prot) {
            Item[] set = switch (tier) {
                case "netherite" -> new Item[]{Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS};
                case "diamond" -> new Item[]{Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS};
                default -> new Item[]{Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS};
            };
            EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
            for (int i = 0; i < 4; i++) {
                ItemStack s = prot ? it(set[i], 1, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3)
                        : it(set[i], 1, Enchantments.UNBREAKING, 3);
                if (i == 3 && prot) s.enchant(e(Enchantments.FEATHER_FALLING), 4);
                if (i == 2 && prot && tier.equals("netherite")) {
                    s = it(set[i], 1, Enchantments.BLAST_PROTECTION, 4, Enchantments.UNBREAKING, 3);
                }
                sink.equip(slots[i], s);
            }
        }

        private ItemStack rockets(int n) {
            ItemStack s = new ItemStack(Items.FIREWORK_ROCKET, n);
            s.set(DataComponents.FIREWORKS, new Fireworks(3, List.of()));
            return s;
        }

        void build(String name) {
            switch (name) {
                case "mace" -> {
                    armor("netherite", true);
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(1, it(Items.MACE, 1, Enchantments.DENSITY, 5, Enchantments.WIND_BURST, 3, Enchantments.UNBREAKING, 3));
                    at(2, new ItemStack(Items.WIND_CHARGE, 64));
                    at(3, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(4, new ItemStack(Items.GOLDEN_APPLE, 32));
                    at(5, new ItemStack(Items.ENDER_PEARL, 16));
                    at(6, new ItemStack(Items.COBWEB, 32));
                    at(7, it(Items.MACE, 1, Enchantments.BREACH, 4, Enchantments.UNBREAKING, 3));
                    at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(9, new ItemStack(Items.WIND_CHARGE, 64));
                    at(10, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(11, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(12, new ItemStack(Items.WATER_BUCKET));
                    at(13, pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    at(14, pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    at(15, pot(Items.POTION, Potions.STRONG_STRENGTH));
                    at(16, pot(Items.POTION, Potions.SWIFTNESS));
                    at(17, new ItemStack(Items.COOKED_BEEF, 32));
                    at(21, new ItemStack(Items.STONE_PRESSURE_PLATE, 16));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "elytra-mace" -> {
                    build("mace");
                    at(18, it(Items.ELYTRA, 1, Enchantments.UNBREAKING, 3));
                    at(19, rockets(64));
                    at(20, rockets(64));
                }
                case "sword" -> {
                    armor("netherite", true);
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2, Enchantments.KNOCKBACK, 1));
                    at(1, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5));
                    at(2, new ItemStack(Items.GOLDEN_APPLE, 16));
                    at(3, new ItemStack(Items.ENDER_PEARL, 16));
                    at(4, pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    at(5, pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    at(6, new ItemStack(Items.COOKED_BEEF, 32));
                    at(7, new ItemStack(Items.WATER_BUCKET));
                    at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(9, new ItemStack(Items.COBWEB, 16));
                    at(10, new ItemStack(Items.STONE_PRESSURE_PLATE, 16));
                    sink.equip(EquipmentSlot.OFFHAND, it(Items.SHIELD, 1, Enchantments.UNBREAKING, 3));
                }
                case "axe" -> {
                    armor("diamond", true);
                    at(0, it(Items.DIAMOND_AXE, 1, Enchantments.SHARPNESS, 5));
                    at(1, it(Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 3));
                    at(2, new ItemStack(Items.GOLDEN_APPLE, 8));
                    at(3, new ItemStack(Items.COOKED_BEEF, 32));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "crystal" -> {
                    armor("netherite", true);
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5));
                    at(1, new ItemStack(Items.OBSIDIAN, 64));
                    at(2, new ItemStack(Items.END_CRYSTAL, 64));
                    at(3, new ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 8));
                    at(4, new ItemStack(Items.ENDER_PEARL, 16));
                    at(5, new ItemStack(Items.GOLDEN_APPLE, 32));
                    at(6, new ItemStack(Items.RESPAWN_ANCHOR, 16));
                    at(7, new ItemStack(Items.GLOWSTONE, 64));
                    at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                    for (int i = 9; i < 18; i++) at(i, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(18, new ItemStack(Items.END_CRYSTAL, 64));
                    at(19, new ItemStack(Items.OBSIDIAN, 64));
                    at(20, pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    at(21, pot(Items.SPLASH_POTION, Potions.SWIFTNESS));
                    at(22, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                }
                case "anchor" -> {
                    build("crystal");
                    at(1, new ItemStack(Items.RESPAWN_ANCHOR, 64));
                    at(2, new ItemStack(Items.GLOWSTONE, 64));
                }
                case "nethpot" -> {
                    armor("netherite", true);
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2));
                    at(1, new ItemStack(Items.ENDER_PEARL, 16));
                    at(2, pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    at(3, pot(Items.SPLASH_POTION, Potions.SWIFTNESS));
                    at(4, pot(Items.SPLASH_POTION, Potions.FIRE_RESISTANCE));
                    at(5, new ItemStack(Items.GOLDEN_APPLE, 16));
                    at(6, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(7, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
                    at(8, new ItemStack(Items.COOKED_BEEF, 32));
                    for (int i = 9; i < 30; i++) at(i, pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    for (int i = 30; i < 36; i++) at(i, new ItemStack(Items.TOTEM_OF_UNDYING));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                }
                case "uhc" -> {
                    armor("diamond", true);
                    at(0, it(Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 3));
                    at(1, it(Items.DIAMOND_AXE, 1, Enchantments.SHARPNESS, 1));
                    at(2, it(Items.BOW, 1, Enchantments.POWER, 3));
                    at(3, new ItemStack(Items.WATER_BUCKET));
                    at(4, new ItemStack(Items.LAVA_BUCKET));
                    at(5, new ItemStack(Items.GOLDEN_APPLE, 6));
                    at(6, new ItemStack(Items.COBWEB, 8));
                    at(7, new ItemStack(Items.COBBLESTONE, 64));
                    at(8, new ItemStack(Items.OAK_PLANKS, 64));
                    at(9, new ItemStack(Items.ARROW, 32));
                    at(10, it(Items.CROSSBOW, 1, Enchantments.PIERCING, 1));
                    at(11, new ItemStack(Items.WATER_BUCKET));
                    at(12, new ItemStack(Items.COOKED_BEEF, 32));
                    at(13, new ItemStack(Items.STONE_BUTTON, 8));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "spear" -> {
                    armor("netherite", true);
                    at(0, it(Items.NETHERITE_SPEAR, 1, Enchantments.SHARPNESS, 5, Enchantments.LUNGE, 3));
                    at(1, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5));
                    at(2, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5));
                    at(3, new ItemStack(Items.GOLDEN_APPLE, 16));
                    at(4, new ItemStack(Items.ENDER_PEARL, 8));
                    at(5, new ItemStack(Items.COOKED_BEEF, 32));
                    at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "spear-mace" -> {
                    // Spear reach swaps into the mace, swap-jab spam off the sword, lunges and wind chains.
                    armor("netherite", true);
                    at(0, it(Items.NETHERITE_SPEAR, 1, Enchantments.SHARPNESS, 5, Enchantments.LUNGE, 3, Enchantments.UNBREAKING, 3));
                    at(1, it(Items.MACE, 1, Enchantments.WIND_BURST, 3, Enchantments.DENSITY, 5, Enchantments.UNBREAKING, 3));
                    at(2, new ItemStack(Items.WIND_CHARGE, 64));
                    at(3, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(4, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(5, new ItemStack(Items.GOLDEN_APPLE, 32));
                    at(6, new ItemStack(Items.ENDER_PEARL, 16));
                    at(7, it(Items.MACE, 1, Enchantments.BREACH, 4, Enchantments.UNBREAKING, 3));
                    at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(9, new ItemStack(Items.WIND_CHARGE, 64));
                    at(10, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(11, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(12, new ItemStack(Items.COBWEB, 32));
                    at(13, new ItemStack(Items.STONE_PRESSURE_PLATE, 16));
                    at(14, pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    at(15, pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    at(16, pot(Items.POTION, Potions.STRONG_STRENGTH));
                    at(17, new ItemStack(Items.COOKED_BEEF, 32));
                    at(18, new ItemStack(Items.WATER_BUCKET));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "trident" -> {
                    armor("diamond", true);
                    at(0, it(Items.TRIDENT, 1, Enchantments.LOYALTY, 3, Enchantments.IMPALING, 5));
                    at(1, it(Items.TRIDENT, 1, Enchantments.RIPTIDE, 3));
                    at(2, it(Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 4));
                    at(3, new ItemStack(Items.GOLDEN_APPLE, 12));
                    at(4, new ItemStack(Items.WATER_BUCKET));
                    at(5, new ItemStack(Items.COOKED_BEEF, 32));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "archer" -> {
                    armor("iron", true);
                    at(0, it(Items.BOW, 1, Enchantments.POWER, 5, Enchantments.PUNCH, 2, Enchantments.FLAME, 1, Enchantments.INFINITY, 1));
                    at(1, it(Items.CROSSBOW, 1, Enchantments.QUICK_CHARGE, 3, Enchantments.MULTISHOT, 1));
                    at(2, it(Items.IRON_SWORD, 1, Enchantments.SHARPNESS, 2));
                    at(3, new ItemStack(Items.GOLDEN_APPLE, 6));
                    at(4, new ItemStack(Items.COOKED_BEEF, 32));
                    at(5, new ItemStack(Items.SNOWBALL, 16));
                    at(9, new ItemStack(Items.ARROW, 64));
                    at(10, new ItemStack(Items.SPECTRAL_ARROW, 32));
                }
                case "smp" -> {
                    armor("diamond", true);
                    at(0, it(Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 4));
                    at(1, it(Items.DIAMOND_AXE, 1, Enchantments.EFFICIENCY, 3));
                    at(2, it(Items.BOW, 1, Enchantments.POWER, 2));
                    at(3, new ItemStack(Items.GOLDEN_APPLE, 4));
                    at(4, new ItemStack(Items.COOKED_PORKCHOP, 32));
                    at(5, new ItemStack(Items.WATER_BUCKET));
                    at(6, new ItemStack(Items.COBBLESTONE, 64));
                    at(7, new ItemStack(Items.ENDER_PEARL, 4));
                    at(9, new ItemStack(Items.ARROW, 32));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "diamond" -> {
                    armor("diamond", false);
                    at(0, new ItemStack(Items.DIAMOND_SWORD));
                    at(1, new ItemStack(Items.GOLDEN_APPLE, 2));
                    at(2, new ItemStack(Items.COOKED_BEEF, 16));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "iron" -> {
                    armor("iron", false);
                    at(0, new ItemStack(Items.IRON_SWORD));
                    at(1, new ItemStack(Items.BREAD, 16));
                }
                case "pvp-practice" -> {
                    armor("diamond", true);
                    at(0, it(Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 2));
                    at(1, new ItemStack(Items.GOLDEN_APPLE, 3));
                }
                default -> {
                }
            }
        }
    }
}
