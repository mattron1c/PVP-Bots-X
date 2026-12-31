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
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.component.Consumables;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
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
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Loadouts. Built-in kits cover every combat system the AI knows; custom kits
 * are saved from a player's own inventory with {@code /pbx kit save <name>}.
 */
public final class Kits {

    public static final List<String> BUILT_IN = List.of(
            "basic-diamond", "diamond-smp", "netherite-smp", "money-smp",
            "sword", "axe", "mace", "elytra-mace", "uhc", "nethop", "nethpot", "pot", "smp", "crystal", "anchor", "spear", "spear-mace", "trident",
            "archer", "diamond", "iron", "pvp-practice", "none");

    /** The kits that follow a ranked mode of the big PvP servers and tier lists. */
    public static final Set<String> TIER = Set.of("sword", "axe", "mace", "uhc", "nethop", "nethpot", "pot", "smp", "crystal");

    private static final Map<String, String> ABOUT = Map.ofEntries(
            Map.entry("sword", "Diamond armour, one sword, nothing else. Pure spacing and combos"),
            Map.entry("axe", "Plain diamond, axe, shield, bow and crossbow with six arrows"),
            Map.entry("mace", "Breach and Density maces, wind charges, pearls and an elytra. Protection IV only, so wind launches stay high"),
            Map.entry("elytra-mace", "The mace kit with rockets and Wind Burst III: climb, dive, smash, climb again"),
            Map.entry("uhc", "Apples and golden heads, water, lava, webs, planks, bow and crossbow"),
            Map.entry("nethop", "Netherite, 22 healing splashes, strength, speed and two totems"),
            Map.entry("nethpot", "Netherite with Fire Aspect, 21 healing splashes, three totems"),
            Map.entry("pot", "Diamond, a sword and splash potions to the brim"),
            Map.entry("smp", "Full netherite with everything a rich SMP player carries. No mace, no crystals"),
            Map.entry("crystal", "Crystals, anchors, totems. Blast Protection on legs and boots"),
            Map.entry("anchor", "The crystal kit with anchors only"),
            Map.entry("spear", "Lunge III spear in front, sword, axe and shield behind"),
            Map.entry("spear-mace", "Spear reach into mace smashes, with wind charges"),
            Map.entry("trident", "One trident that comes back, one that carries you through water"),
            Map.entry("archer", "Punch bow, multishot crossbow, three kinds of arrows"),
            Map.entry("basic-diamond", "Early-game diamond with a totem and a few potions"),
            Map.entry("diamond-smp", "Maxed diamond and the full SMP bag"),
            Map.entry("netherite-smp", "Maxed netherite and the full SMP bag"),
            Map.entry("money-smp", "Netherite tools, trimmed diamond, weaving and healing potions"),
            Map.entry("diamond", "Plain diamond, two apples"),
            Map.entry("iron", "Plain iron and some bread"),
            Map.entry("pvp-practice", "Protection IV diamond and a Sharpness II sword"));

    /** One line about a built-in kit, "" for the others. */
    public static String about(String name) {
        return ABOUT.getOrDefault(name, "");
    }

    private final Path dir;
    private final Map<String, JsonArray> custom = new LinkedHashMap<>();

    public Kits(Path dir) {
        this.dir = dir;
    }

    public void load() {
        custom.clear();
        iconIds.clear();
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
        iconIds.remove(key);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(key + ".json"), arr.toString());
    }

    /** Slots in the order the client editor sends them: 36 inventory slots, then head, chest, legs, feet, off hand. */
    public static final int LIST_SIZE = 41;

    /** The kit as a flat list of {@link #LIST_SIZE} stacks (empty ones included). */
    public List<ItemStack> list(String name, RegistryAccess reg) {
        Map<String, ItemStack> c = contents(name, reg);
        List<ItemStack> out = new ArrayList<>(LIST_SIZE);
        for (int i = 0; i < 36; i++) out.add(c.getOrDefault("slot:" + i, ItemStack.EMPTY));
        for (EquipmentSlot s : EQUIPMENT) out.add(c.getOrDefault(s.getName(), ItemStack.EMPTY));
        return out;
    }

    /** What a player is carrying and wearing, in the same order. */
    public static List<ItemStack> list(ServerPlayer p) {
        List<ItemStack> out = new ArrayList<>(LIST_SIZE);
        for (int i = 0; i < 36; i++) out.add(p.getInventory().getItem(i).copy());
        for (EquipmentSlot s : EQUIPMENT) out.add(p.getItemBySlot(s).copy());
        return out;
    }

    public static void wear(ServerPlayer p, List<ItemStack> items) {
        for (int i = 0; i < 36; i++) p.getInventory().setItem(i, i < items.size() ? items.get(i).copy() : ItemStack.EMPTY);
        for (int i = 0; i < EQUIPMENT.length; i++) {
            p.setItemSlot(EQUIPMENT[i], 36 + i < items.size() ? items.get(36 + i).copy() : ItemStack.EMPTY);
        }
        p.inventoryMenu.broadcastChanges();
    }

    public void saveList(String name, List<ItemStack> items, RegistryAccess reg) throws Exception {
        Map<String, ItemStack> m = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(items.size(), LIST_SIZE); i++) {
            ItemStack s = items.get(i);
            if (s.isEmpty()) continue;
            m.put(i < 36 ? "slot:" + i : EQUIPMENT[i - 36].getName(), s);
        }
        saveContents(name, m, reg);
    }

    public static boolean validName(String name) {
        return name != null && name.matches("[a-z0-9_\\-]{1,24}") && !name.equals("random");
    }

    private static final String CODE = "PBX1:";

    /** A kit as one line of text that can be pasted into chat, Discord, another world... */
    public String share(String name, RegistryAccess reg) throws Exception {
        RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, reg);
        JsonArray arr = new JsonArray();
        contents(name, reg).forEach((slot, stack) -> add(arr, ops, slot, stack));
        var bytes = new java.io.ByteArrayOutputStream();
        try (var out = new java.util.zip.DeflaterOutputStream(bytes, new java.util.zip.Deflater(9))) {
            out.write(arr.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return CODE + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
    }

    /** Reads a share code. @return the kit's items, or null when the code is not one */
    public Map<String, ItemStack> readCode(String code, RegistryAccess reg) {
        String c = code == null ? "" : code.trim();
        if (!c.startsWith(CODE)) return null;
        try (var in = new java.util.zip.InflaterInputStream(new java.io.ByteArrayInputStream(
                java.util.Base64.getUrlDecoder().decode(c.substring(CODE.length()))))) {
            byte[] raw = in.readNBytes(1 << 20);       // a real kit is a few kB: never unpack more than this
            RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, reg);
            Map<String, ItemStack> out = new LinkedHashMap<>();
            for (JsonElement e : JsonParser.parseString(new String(raw, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                String slot = o.get("slot").getAsString();
                if (!slot.matches("slot:([0-9]|[12][0-9]|3[0-5])|head|chest|legs|feet|offhand")) continue;
                ItemStack.CODEC.parse(ops, o.get("item")).result().ifPresent(s -> out.put(slot, s));
            }
            return out.isEmpty() ? null : out;
        } catch (Exception e) {
            return null;
        }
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

    private static final Map<String, String> PICTURES = Map.ofEntries(Map.entry("anchor", "respawn_anchor"), Map.entry("archer", "bow"),
            Map.entry("axe", "diamond_axe"), Map.entry("basic-diamond", "diamond_leggings"), Map.entry("crystal", "end_crystal"),
            Map.entry("diamond", "diamond_helmet"), Map.entry("diamond-smp", "diamond_chestplate"), Map.entry("elytra-mace", "elytra"),
            Map.entry("iron", "iron_chestplate"), Map.entry("mace", "mace"), Map.entry("money-smp", "totem_of_undying"),
            Map.entry("netherite-smp", "netherite_chestplate"), Map.entry("nethpot", "netherite_helmet"), Map.entry("pvp-practice", "target"),
            Map.entry("smp", "shield"), Map.entry("spear", "netherite_spear"), Map.entry("spear-mace", "wind_charge"), Map.entry("sword", "diamond_sword"), Map.entry("nethop", "netherite_sword"), Map.entry("pot", "splash_potion"),
            Map.entry("trident", "trident"), Map.entry("uhc", "golden_apple"));

    private final Map<String, String> iconIds = new java.util.HashMap<>();

    /** Item id of the kit's picture, remembered until the kit changes (the menu asks once a second). */
    public String iconId(String name, RegistryAccess reg) {
        return iconIds.computeIfAbsent(name, k -> net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(icon(k, reg).getItem()).toString());
    }

    /** A representative item for menus. */
    public ItemStack icon(String name, RegistryAccess reg) {
        if (name.equals("random")) return new ItemStack(Items.ENDER_EYE);
        if (name.equals("none")) return new ItemStack(Items.BARRIER);
        // Half the built-in kits start with the same sword: each gets a picture of what it is about instead.
        String own = isCustom(name) ? null : PICTURES.get(name);
        if (own != null) return new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(own)));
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
        iconIds.remove(name);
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

        /** One armour set where every piece carries the same enchantments, plus extras per piece. */
        private void set(String tier, int prot, int unbreaking, boolean mending, boolean extras, boolean soulSpeed) {
            Item[] set = pieces(tier);
            EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
            for (int i = 0; i < 4; i++) {
                ItemStack s = it(set[i], 1, Enchantments.PROTECTION, prot, Enchantments.UNBREAKING, unbreaking);
                if (mending) s.enchant(e(Enchantments.MENDING), 1);
                if (extras && i == 0) {
                    s.enchant(e(Enchantments.RESPIRATION), 3);
                    s.enchant(e(Enchantments.AQUA_AFFINITY), 1);
                }
                if (extras && i == 2) s.enchant(e(Enchantments.SWIFT_SNEAK), 3);
                if (extras && i == 3) {
                    s.enchant(e(Enchantments.FEATHER_FALLING), 4);
                    s.enchant(e(Enchantments.DEPTH_STRIDER), 3);
                    if (soulSpeed) s.enchant(e(Enchantments.SOUL_SPEED), 3);
                }
                sink.equip(slots[i], s);
            }
        }

        /** The SMP inventory everyone uses: tools, pearls, gapples, water, webs, wind and totem on the hotbar, potions behind. */
        private void smpLayout(String tier) {
            boolean neth = tier.equals("netherite");
            at(0, it(neth ? Items.NETHERITE_SWORD : Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3,
                    Enchantments.SWEEPING_EDGE, 3, Enchantments.FIRE_ASPECT, 2));
            at(1, it(neth ? Items.NETHERITE_AXE : Items.DIAMOND_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3,
                    Enchantments.EFFICIENCY, 5));
            at(2, it(neth ? Items.NETHERITE_PICKAXE : Items.DIAMOND_PICKAXE, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3,
                    Enchantments.MENDING, 1));
            at(3, new ItemStack(Items.ENDER_PEARL, 16));
            at(4, new ItemStack(Items.GOLDEN_APPLE, 64));
            at(5, new ItemStack(Items.WATER_BUCKET));
            at(6, new ItemStack(Items.COBWEB, 64));
            at(7, new ItemStack(Items.WIND_CHARGE, 64));
            at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
            for (int i = 9; i < 12; i++) at(i, pot(Items.SPLASH_POTION, Potions.LONG_FIRE_RESISTANCE));
            for (int i = 12; i < 15; i++) at(i, pot(Items.SPLASH_POTION, Potions.LONG_SWIFTNESS));
            for (int i = 15; i < 27; i++) at(i, pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
            at(27, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
            at(29, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
            at(30, new ItemStack(Items.ENDER_PEARL, 16));
            at(31, new ItemStack(Items.BLUE_ICE, 64));
            at(32, new ItemStack(Items.COBWEB, 64));
            at(33, new ItemStack(Items.GOLDEN_APPLE, 64));
            at(34, new ItemStack(Items.CHORUS_FRUIT, 64));
            at(35, new ItemStack(Items.TOTEM_OF_UNDYING));
            sink.equip(EquipmentSlot.OFFHAND, it(Items.SHIELD, 1, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
        }

        /** Random armour trims, one material across the set - the way people with money dress. */
        private ItemStack trimmed(ItemStack s, Holder<net.minecraft.world.item.equipment.trim.TrimMaterial> material) {
            if (material == null) return s;
            var patterns = sink.reg().lookupOrThrow(Registries.TRIM_PATTERN).listElements().toList();
            if (patterns.isEmpty()) return s;
            Holder<net.minecraft.world.item.equipment.trim.TrimPattern> p = patterns.get(ThreadLocalRandom.current().nextInt(patterns.size()));
            s.set(DataComponents.TRIM, new net.minecraft.world.item.equipment.trim.ArmorTrim(material, p));
            return s;
        }

        private static Item[] pieces(String tier) {
            return switch (tier) {
                case "netherite" -> new Item[]{Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS};
                case "diamond" -> new Item[]{Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS};
                default -> new Item[]{Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS};
            };
        }

        private void at(int index, ItemStack s) {
            sink.slot(index, s);
            slot = Math.max(slot, index + 1);
        }

        private void armor(String tier, boolean prot) {
            Item[] set = pieces(tier);
            EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
            for (int i = 0; i < 4; i++) {
                ItemStack s = prot ? it(set[i], 1, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3)
                        : it(set[i], 1, Enchantments.UNBREAKING, 3);
                if (i == 3 && prot) s.enchant(e(Enchantments.FEATHER_FALLING), 4);
                sink.equip(slots[i], s);
            }
        }

        private static final int[] PROT = {4, 4, 4, 4};

        /** Helmet to boots with one Protection level each; a negative level is that much Blast Protection instead. */
        private void worn(String tier, int[] prot, int unbreaking, boolean mending, boolean featherFalling) {
            Item[] set = pieces(tier);
            EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
            for (int i = 0; i < 4; i++) {
                ItemStack s = new ItemStack(set[i]);
                if (prot[i] != 0) s.enchant(e(prot[i] > 0 ? Enchantments.PROTECTION : Enchantments.BLAST_PROTECTION), Math.abs(prot[i]));
                if (unbreaking > 0) s.enchant(e(Enchantments.UNBREAKING), unbreaking);
                if (mending) s.enchant(e(Enchantments.MENDING), 1);
                if (featherFalling && i == 3) s.enchant(e(Enchantments.FEATHER_FALLING), 4);
                sink.equip(slots[i], s);
            }
        }

        private void row(int from, int to, Supplier<ItemStack> each) {
            for (int i = from; i <= to; i++) at(i, each.get());
        }

        /** The golden head of UHC servers: gone in a second, quick healing and a heart of absorption. */
        private static ItemStack goldenHead(int count) {
            ItemStack s = new ItemStack(Items.GOLDEN_APPLE, count);
            s.set(DataComponents.CONSUMABLE, Consumables.defaultFood().consumeSeconds(1f).onConsume(new ApplyStatusEffectsConsumeEffect(List.of(
                    new MobEffectInstance(MobEffects.REGENERATION, 100, 2), new MobEffectInstance(MobEffects.ABSORPTION, 2400, 0)))).build());
            s.set(DataComponents.CUSTOM_NAME, Component.literal("Golden Head").withStyle(st -> st.withItalic(false).withColor(0xFFC83D)));
            s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            return s;
        }

        private ItemStack rockets(int n) {
            ItemStack s = new ItemStack(Items.FIREWORK_ROCKET, n);
            s.set(DataComponents.FIREWORKS, new Fireworks(3, List.of()));
            return s;
        }

        void build(String name) {
            switch (name) {
                case "basic-diamond" -> {
                    set("diamond", 3, 2, false, false, false);
                    at(0, it(Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 2, Enchantments.UNBREAKING, 2));
                    at(1, it(Items.DIAMOND_AXE, 1, Enchantments.SHARPNESS, 1, Enchantments.UNBREAKING, 2));
                    at(2, it(Items.DIAMOND_PICKAXE, 1, Enchantments.EFFICIENCY, 1, Enchantments.UNBREAKING, 2));
                    at(4, new ItemStack(Items.WATER_BUCKET));
                    at(5, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(7, new ItemStack(Items.COOKED_BEEF, 6));
                    at(8, new ItemStack(Items.GOLDEN_APPLE, 16));
                    for (int i : new int[]{9, 10, 11, 18, 19}) at(i, pot(Items.SPLASH_POTION, Potions.LONG_STRENGTH));
                    for (int i : new int[]{14, 23, 32}) at(i, pot(Items.SPLASH_POTION, Potions.LONG_SWIFTNESS));
                    at(34, pot(Items.SPLASH_POTION, Potions.LONG_FIRE_RESISTANCE));
                    sink.equip(EquipmentSlot.OFFHAND, it(Items.SHIELD, 1, Enchantments.UNBREAKING, 1));
                }
                case "diamond-smp" -> {
                    set("diamond", 4, 2, true, true, false);
                    smpLayout("diamond");
                }
                case "netherite-smp" -> {
                    set("netherite", 4, 3, true, true, false);
                    smpLayout("netherite");
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.FIRE_ASPECT, 2,
                            Enchantments.SWEEPING_EDGE, 3, Enchantments.MENDING, 1));
                    at(1, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.EFFICIENCY, 5,
                            Enchantments.MENDING, 1));
                    at(2, it(Items.NETHERITE_PICKAXE, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3, Enchantments.SILK_TOUCH, 1,
                            Enchantments.MENDING, 1));
                }
                case "money-smp" -> {
                    set("diamond", 4, 3, true, true, true);
                    smpLayout("netherite");
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.FIRE_ASPECT, 2,
                            Enchantments.SWEEPING_EDGE, 3, Enchantments.MENDING, 1));
                    at(1, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.EFFICIENCY, 5,
                            Enchantments.MENDING, 1));
                    at(2, it(Items.NETHERITE_PICKAXE, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3, Enchantments.SILK_TOUCH, 1,
                            Enchantments.MENDING, 1));
                    for (int i : new int[]{3, 30, 34}) at(i, pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    for (int i = 9; i < 12; i++) at(i, pot(Items.SPLASH_POTION, Potions.WEAVING));
                    // Trims: one random material for the whole set, sometimes none at all.
                    var mats = sink.reg().lookupOrThrow(Registries.TRIM_MATERIAL).listElements().toList();
                    int pick = ThreadLocalRandom.current().nextInt(mats.size() + 1);
                    Item[] set = pieces("diamond");
                    EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
                    for (int i = 0; i < 4 && pick < mats.size(); i++) {
                        ItemStack s = it(set[i], 1, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
                        if (i == 0) s.enchant(e(Enchantments.RESPIRATION), 3);
                        if (i == 2) s.enchant(e(Enchantments.SWIFT_SNEAK), 3);
                        if (i == 3) {
                            s.enchant(e(Enchantments.FEATHER_FALLING), 4);
                            s.enchant(e(Enchantments.DEPTH_STRIDER), 3);
                            s.enchant(e(Enchantments.SOUL_SPEED), 3);
                        }
                        sink.equip(slots[i], trimmed(s, mats.get(pick)));
                    }
                }
                // --- the tier-list kits: same items, same hotbar order as on the ranked PvP servers ---
                case "sword" -> {
                    worn("diamond", new int[]{4, 4, 3, 3}, 3, false, false);
                    at(0, it(Items.DIAMOND_SWORD, 1, Enchantments.UNBREAKING, 3));
                    at(9, new ItemStack(Items.COOKED_BEEF, 16));        // hunger is off on those servers, not in your world
                }
                case "axe" -> {
                    worn("diamond", new int[4], 0, false, false);
                    at(0, new ItemStack(Items.DIAMOND_SWORD));
                    at(1, new ItemStack(Items.DIAMOND_AXE));
                    at(2, new ItemStack(Items.BOW));
                    at(3, new ItemStack(Items.CROSSBOW));
                    at(8, new ItemStack(Items.ARROW, 6));
                    at(9, new ItemStack(Items.COOKED_BEEF, 16));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "mace", "elytra-mace" -> {
                    boolean fly = name.equals("elytra-mace");
                    // Protection on every piece: Blast Protection would swallow the launch of our own wind charges.
                    worn("netherite", PROT, 3, true, true);
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(1, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(2, new ItemStack(Items.ENDER_PEARL, 16));
                    at(3, new ItemStack(Items.GOLDEN_APPLE, 64));
                    at(4, new ItemStack(Items.WIND_CHARGE, 64));
                    at(5, it(Items.ELYTRA, 1, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
                    at(6, it(Items.MACE, 1, Enchantments.BREACH, 4, Enchantments.UNBREAKING, 3));
                    at(7, it(Items.MACE, 1, Enchantments.DENSITY, 5, Enchantments.WIND_BURST, fly ? 3 : 1, Enchantments.UNBREAKING, 3));
                    ItemStack shield = it(Items.SHIELD, 1, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
                    at(8, fly ? rockets(64) : shield);
                    at(9, new ItemStack(Items.WIND_CHARGE, 64));
                    row(10, 16, () -> pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    at(17, new ItemStack(Items.GOLDEN_APPLE, 64));
                    at(18, fly ? rockets(64) : new ItemStack(Items.ENDER_PEARL, 16));
                    row(19, 25, () -> pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    at(26, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(27, fly ? shield : new ItemStack(Items.WIND_CHARGE, 64));
                    at(28, new ItemStack(Items.ENDER_PEARL, 16));
                    row(29, 31, () -> pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    row(32, 34, () -> fly ? rockets(64) : pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    at(35, new ItemStack(Items.TOTEM_OF_UNDYING));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                }
                case "uhc" -> {
                    worn("diamond", new int[]{3, 2, 2, 3}, 0, false, false);
                    at(0, it(Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 3));
                    at(1, it(Items.DIAMOND_AXE, 1, Enchantments.EFFICIENCY, 3));
                    at(2, new ItemStack(Items.GOLDEN_APPLE, 8));
                    at(3, goldenHead(2));
                    at(4, new ItemStack(Items.OAK_PLANKS, 64));
                    at(5, new ItemStack(Items.WATER_BUCKET));
                    at(6, new ItemStack(Items.LAVA_BUCKET));
                    ItemStack crossbow = it(Items.CROSSBOW, 1, Enchantments.PIERCING, 1);
                    crossbow.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.ofNonEmpty(List.of(new ItemStack(Items.ARROW))));
                    at(7, crossbow);
                    at(8, new ItemStack(Items.COBWEB, 8));
                    row(12, 14, () -> new ItemStack(Items.WATER_BUCKET));
                    at(17, new ItemStack(Items.ARROW, 10));
                    at(22, new ItemStack(Items.LAVA_BUCKET));
                    at(26, it(Items.BOW, 1, Enchantments.POWER, 1));
                    at(27, new ItemStack(Items.COOKED_BEEF, 16));
                    at(31, it(Items.DIAMOND_PICKAXE, 1, Enchantments.EFFICIENCY, 3));
                    at(35, new ItemStack(Items.OAK_PLANKS, 64));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                }
                case "nethop" -> {
                    worn("netherite", PROT, 3, true, false);
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3));
                    row(1, 5, () -> pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    at(6, pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    at(7, pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                    row(9, 33, () -> pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    row(14, 17, () -> pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    row(23, 26, () -> pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    at(34, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
                    at(35, new ItemStack(Items.TOTEM_OF_UNDYING));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.GOLDEN_APPLE, 64));
                }
                case "nethpot" -> {
                    worn("netherite", PROT, 3, true, false);
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3,
                            Enchantments.MENDING, 1));
                    at(1, new ItemStack(Items.GOLDEN_APPLE, 64));
                    row(2, 4, () -> pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    at(5, pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    at(6, pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    at(7, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
                    at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                    row(9, 26, () -> pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    row(27, 28, () -> pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    row(29, 30, () -> pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    row(31, 33, () -> pot(Items.SPLASH_POTION, Potions.LONG_FIRE_RESISTANCE));
                    at(34, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
                    at(35, new ItemStack(Items.TOTEM_OF_UNDYING));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                }
                case "pot" -> {
                    worn("diamond", PROT, 3, false, false);
                    at(0, it(Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3));
                    row(1, 35, () -> pot(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    for (int r = 0; r < 3; r++) {
                        at(15 + r * 9, pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                        at(16 + r * 9, pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                        at(17 + r * 9, pot(Items.SPLASH_POTION, Potions.LONG_REGENERATION));
                    }
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.COOKED_BEEF, 5));
                }
                case "smp" -> {
                    set("netherite", 4, 3, true, true, true);
                    ItemStack second = it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.FIRE_ASPECT, 2,
                            Enchantments.UNBREAKING, 3);
                    ItemStack first = second.copy();
                    first.enchant(e(Enchantments.KNOCKBACK), 1);
                    at(0, first);
                    at(1, new ItemStack(Items.ENDER_PEARL, 16));
                    at(2, new ItemStack(Items.GOLDEN_APPLE, 64));
                    at(3, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3));
                    at(4, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
                    at(5, pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    at(6, pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    at(7, pot(Items.SPLASH_POTION, Potions.LONG_FIRE_RESISTANCE));
                    at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                    row(9, 17, () -> pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    row(18, 26, () -> pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    at(27, second);
                    at(28, new ItemStack(Items.ENDER_PEARL, 16));
                    at(29, new ItemStack(Items.GOLDEN_APPLE, 64));
                    row(30, 31, () -> pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    row(32, 33, () -> pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    row(34, 35, () -> pot(Items.SPLASH_POTION, Potions.LONG_FIRE_RESISTANCE));
                    sink.equip(EquipmentSlot.OFFHAND, it(Items.SHIELD, 1, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
                }
                case "crystal", "anchor" -> {
                    boolean anchors = name.equals("anchor");
                    // Here Blast Protection earns its place: legs and boots, Protection on the rest.
                    worn("netherite", new int[]{4, 4, -4, -4}, 3, true, true);
                    at(0, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.KNOCKBACK, 1, Enchantments.SWEEPING_EDGE, 3,
                            Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
                    at(1, new ItemStack(Items.RESPAWN_ANCHOR, 64));
                    at(2, new ItemStack(Items.GLOWSTONE, 64));
                    at(3, anchors ? new ItemStack(Items.RESPAWN_ANCHOR, 64) : new ItemStack(Items.END_CRYSTAL, 64));
                    at(4, anchors ? new ItemStack(Items.GLOWSTONE, 64) : new ItemStack(Items.OBSIDIAN, 64));
                    at(5, new ItemStack(Items.ENDER_PEARL, 16));
                    at(6, new ItemStack(Items.GOLDEN_APPLE, 64));
                    at(7, new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(8, it(Items.SHIELD, 1, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
                    row(9, 30, () -> new ItemStack(Items.TOTEM_OF_UNDYING));
                    at(14, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.EFFICIENCY, 5, Enchantments.SILK_TOUCH, 1,
                            Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
                    at(15, it(Items.CROSSBOW, 1, Enchantments.MULTISHOT, 1, Enchantments.QUICK_CHARGE, 3, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
                    row(16, 17, () -> new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
                    at(23, it(Items.ELYTRA, 1, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
                    at(24, rockets(64));
                    row(25, 26, () -> new ItemStack(Items.ENDER_PEARL, 16));
                    at(31, pot(Items.TIPPED_ARROW, Potions.LONG_SLOW_FALLING).copyWithCount(64));
                    at(32, it(Items.MACE, 1, Enchantments.DENSITY, 5, Enchantments.WIND_BURST, 3, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
                    at(33, it(Items.NETHERITE_PICKAXE, 1, Enchantments.EFFICIENCY, 5, Enchantments.SILK_TOUCH, 1, Enchantments.UNBREAKING, 3,
                            Enchantments.MENDING, 1));
                    at(34, new ItemStack(anchors ? Items.RESPAWN_ANCHOR : Items.END_CRYSTAL, 64));
                    at(35, new ItemStack(anchors ? Items.GLOWSTONE : Items.OBSIDIAN, 64));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                }
                // --- weapon kits without a ranked mode of their own ---
                case "spear" -> {
                    worn("netherite", PROT, 3, true, true);
                    at(0, it(Items.NETHERITE_SPEAR, 1, Enchantments.SHARPNESS, 5, Enchantments.LUNGE, 3, Enchantments.UNBREAKING, 3));
                    at(1, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(2, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(3, new ItemStack(Items.ENDER_PEARL, 16));
                    at(4, new ItemStack(Items.GOLDEN_APPLE, 64));
                    at(5, new ItemStack(Items.COOKED_BEEF, 64));        // lunging eats hunger
                    at(6, pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    at(7, pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    at(8, new ItemStack(Items.TOTEM_OF_UNDYING));
                    row(9, 12, () -> pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    row(13, 16, () -> pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    at(17, new ItemStack(Items.TOTEM_OF_UNDYING));
                    sink.equip(EquipmentSlot.OFFHAND, it(Items.SHIELD, 1, Enchantments.UNBREAKING, 3));
                }
                case "spear-mace" -> {
                    // Spear reach swaps into the mace, swap-jab spam off the sword, lunges and wind chains.
                    worn("netherite", PROT, 3, true, true);
                    at(0, it(Items.NETHERITE_SPEAR, 1, Enchantments.SHARPNESS, 5, Enchantments.LUNGE, 3, Enchantments.UNBREAKING, 3));
                    at(1, it(Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(2, new ItemStack(Items.ENDER_PEARL, 16));
                    at(3, new ItemStack(Items.GOLDEN_APPLE, 64));
                    at(4, new ItemStack(Items.WIND_CHARGE, 64));
                    at(5, it(Items.NETHERITE_AXE, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(6, it(Items.MACE, 1, Enchantments.BREACH, 4, Enchantments.UNBREAKING, 3));
                    at(7, it(Items.MACE, 1, Enchantments.DENSITY, 5, Enchantments.WIND_BURST, 3, Enchantments.UNBREAKING, 3));
                    at(8, it(Items.SHIELD, 1, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
                    at(9, new ItemStack(Items.WIND_CHARGE, 64));
                    row(10, 16, () -> pot(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
                    at(17, new ItemStack(Items.COOKED_BEEF, 64));
                    at(18, new ItemStack(Items.ENDER_PEARL, 16));
                    row(19, 25, () -> pot(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
                    row(26, 27, () -> new ItemStack(Items.TOTEM_OF_UNDYING));
                    sink.equip(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                }
                case "trident" -> {
                    worn("diamond", PROT, 3, false, true);
                    at(0, it(Items.TRIDENT, 1, Enchantments.LOYALTY, 3, Enchantments.IMPALING, 5, Enchantments.UNBREAKING, 3));
                    at(1, it(Items.TRIDENT, 1, Enchantments.RIPTIDE, 3, Enchantments.UNBREAKING, 3));
                    at(2, it(Items.DIAMOND_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
                    at(3, new ItemStack(Items.GOLDEN_APPLE, 32));
                    at(4, new ItemStack(Items.WATER_BUCKET));
                    at(5, new ItemStack(Items.ENDER_PEARL, 16));
                    at(6, new ItemStack(Items.COOKED_BEEF, 32));
                    sink.equip(EquipmentSlot.OFFHAND, it(Items.SHIELD, 1, Enchantments.UNBREAKING, 3));
                }
                case "archer" -> {
                    worn("diamond", new int[]{3, 3, 3, 3}, 3, false, true);
                    at(0, it(Items.BOW, 1, Enchantments.POWER, 5, Enchantments.PUNCH, 2, Enchantments.FLAME, 1, Enchantments.INFINITY, 1, Enchantments.UNBREAKING, 3));
                    at(1, it(Items.CROSSBOW, 1, Enchantments.QUICK_CHARGE, 3, Enchantments.MULTISHOT, 1, Enchantments.UNBREAKING, 3));
                    at(2, it(Items.IRON_SWORD, 1, Enchantments.SHARPNESS, 2));
                    at(3, new ItemStack(Items.GOLDEN_APPLE, 8));
                    at(4, new ItemStack(Items.ENDER_PEARL, 8));
                    at(5, new ItemStack(Items.SNOWBALL, 16));
                    at(6, new ItemStack(Items.COOKED_BEEF, 32));
                    row(9, 11, () -> new ItemStack(Items.ARROW, 64));
                    at(12, new ItemStack(Items.SPECTRAL_ARROW, 64));
                    at(13, pot(Items.TIPPED_ARROW, Potions.SLOWNESS).copyWithCount(16));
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
