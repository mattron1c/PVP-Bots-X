package org.altarsmp.pbx.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import org.altarsmp.pbx.net.PbxNet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** All kits as cards, and the editor behind them: pick items on the right, drop them into the kit on the left. */
public final class KitScreen extends PbxScreen {

    private static final int SIZE = 41;
    private static final EquipmentSlot[] WORN = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND};
    private static final String[] WORN_NAMES = {"Helmet", "Chestplate", "Leggings", "Boots", "Off hand"};
    private static final String[] CATEGORIES = {"PvP", "Weapons", "Armour", "Food", "Blocks", "All"};

    private static int tab, category;

    // --- the kit being edited (survives closing the menu by accident) ---
    private static boolean editing, dirty, waiting;
    private static String original = "";
    private static List<ItemStack> slots = empty();
    private static int picked = 0;
    private static ItemStack carried = ItemStack.EMPTY;

    private Field searchBox, nameBox, importName;
    private static String nameText = "";
    private boolean importing;

    KitScreen() {
        super(Component.literal("Kits"));
    }

    private static List<ItemStack> empty() {
        return new ArrayList<>(Collections.nCopies(SIZE, ItemStack.EMPTY));
    }

    /** The menu opened on one kit. */
    static KitScreen edit(String kit) {
        if (!(editing && dirty && original.equals(kit))) {
            editing = true;
            dirty = false;
            waiting = true;
            original = nameText = kit;
            slots = empty();
            carried = ItemStack.EMPTY;
            picked = 0;
            PbxClient.ask("kit:" + kit);
        }
        return new KitScreen();
    }

    private void fresh(boolean copy) {
        editing = true;
        dirty = copy;
        waiting = copy;
        original = "";
        nameText = "";
        nameBox.setValue("");
        slots = empty();
        carried = ItemStack.EMPTY;
        picked = 0;
        if (copy) PbxClient.ask("inventory");
        turned();
    }

    /** The server sent a kit's items (or, with no name, what we carry). */
    static void received(String name, List<ItemStack> items) {
        if (!editing || !(name.isEmpty() || name.equals(original))) return;
        slots = empty();
        for (int i = 0; i < Math.min(SIZE, items.size()); i++) slots.set(i, items.get(i).copy());
        waiting = false;
        if (name.isEmpty()) dirty = true;
    }

    @Override
    protected void init() {
        layout();
        searchBox = box(searchBox, 40, "Search...");
        importName = box(importName, 24, "name for the kit");
        nameBox = box(nameBox, 24, "kit name");
        nameBox.setValue(nameText);
        nameBox.changed = s -> {
            nameText = s;
            dirty = true;
        };
        PbxClient.request();
    }

    @Override
    protected String crumb() {
        return !editing ? "" : original.isEmpty() ? "New kit" : original;
    }

    @Override
    protected boolean stepBack() {
        if (!editing) return false;
        if (dirty && !armed("leave")) {
            arm("leave");
            toast("Not saved yet. Go back again to throw the changes away");
            return true;
        }
        editing = dirty = false;
        carried = ItemStack.EMPTY;
        return true;
    }

    @Override
    protected int headerTools(GuiGraphicsExtractor g, int right, int y) {
        if (editing) return 0;
        place(g, searchBox, right - 104, y + 1, 104);
        return 108;
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mx, int my, float pt) {
        frame(g, Page.KITS, editing ? (wasted() ? "Blast Protection weakens your own wind charge launches: Protection is better here" : dirty ? "Not saved" : org.altarsmp.pbx.kit.Kits.about(original)) : ClientState.kits.stream().filter(k -> !k.equals("random")).count() + " kits  •  default: "
                + ClientState.settings.getOrDefault("defaultKit", "-"));
        if (editing) editor(g);
        else list(g);
    }

    /** Wind charges next to Blast Protection: every launch loses 15% of its height per level. */
    private static boolean wasted() {
        boolean wind = false, blast = false;
        for (int i = 0; i < slots.size(); i++) {
            ItemStack s = slots.get(i);
            if (s.isEmpty()) continue;
            wind |= s.is(net.minecraft.world.item.Items.WIND_CHARGE);
            if (i >= 36 && i < 40) for (var e : s.getEnchantments().keySet()) blast |= e.is(net.minecraft.world.item.enchantment.Enchantments.BLAST_PROTECTION);
        }
        return wind && blast;
    }

    // ---------------------------------------------------------------- the list

    private void list(GuiGraphicsExtractor g) {
        List<String> all = new ArrayList<>(ClientState.kits);
        all.remove("random");
        var tier = org.altarsmp.pbx.kit.Kits.TIER;
        int[] n = {all.size(), 0, 0, 0, 0};
        for (String k : all) {
            n[ClientState.customKits.contains(k) ? 1 : tier.contains(k) ? 2 : 3]++;
            if (Prefs.get().favourites.contains("kit:" + k)) n[4]++;
        }
        int y = tabs(g, "kits", cx, cy, cw, new String[]{"All", "Mine", "Ranked", "More", "Favourites"}, n, tab, i -> {
            tab = i;
            scrollTop("kits");
        });
        int bw = (cw - 9) / 4;
        button(g, cx, y, bw, 18, "plus", "New kit", false, true, () -> fresh(false));
        button(g, cx + bw + 3, y, bw, 18, "copy", "Copy my inventory", true, true, () -> fresh(true));
        tip(cx + bw + 3, y, bw, 18, "Everything you carry and wear, exactly as it is, as a new kit");
        button(g, cx + 2 * (bw + 3), y, bw, 18, "import", "Import a code", importing, true, () -> importing = !importing);
        button(g, cx + 3 * (bw + 3), y, bw, 18, "practice", "Practise with one", false, true, () -> go(Page.PRACTICE));
        y += 24;
        if (importing) {
            panel(g, cx, y, cw, 26);
            place(g, importName, cx + 6, y + 5, 130);
            String name = importName.getValue().trim().toLowerCase(Locale.ROOT);
            button(g, cx + 142, y + 5, 130, 16, "copy", "Read code from clipboard", false, !name.isEmpty(), () -> {
                String code = minecraft.keyboardHandler.getClipboard().trim();
                if (!code.startsWith("PBX1:")) toast("There is no kit code on your clipboard");
                else {
                    PbxClient.ask("import:" + name + ":" + code);
                    importing = false;
                    importName.setValue("");
                }
            });
            Ui.text(g, fit("Codes start with PBX1: and come from Share in the editor", cw - 290), cx + 280, y + 9, MUTED);
            y += 32;
        }
        String find = searchBox.getValue().trim().toLowerCase(Locale.ROOT);
        List<String> show = new ArrayList<>();
        for (String k : all) {
            boolean own = ClientState.customKits.contains(k);
            if (tab == 1 && !own || tab == 2 && (own || !tier.contains(k)) || tab == 3 && (own || tier.contains(k)) || tab == 4 && !Prefs.get().favourites.contains("kit:" + k)) continue;
            if (find.isEmpty() || k.contains(find)) show.add(k);
        }
        int h = cy + ch - y, cols = columns(cw - 6, 98), w = (cw - 6 - (cols - 1) * 6) / cols, kh = 68, off = scrollStart(g, "kits", cx, y, cw, h);
        String def = ClientState.settings.getOrDefault("defaultKit", "");
        for (int i = 0; i < show.size(); i++) {
            String k = show.get(i);
            int ky = y + off + 2 + i / cols * (kh + 6);
            if (ky > y + h || ky + kh < y) continue;
            boolean own = ClientState.customKits.contains(k);
            card(g, "kit" + k, cx + i % cols * (w + 6), ky, w, kh, k, "", k.equals(def), own ? Ui.ACCENT : tier.contains(k) ? 0xFFF2C45A : 0,
                    (mx, my, lit) -> item(g, kitIcon(k), mx, my, 26 + 3 * lit), () -> {
                        edit(k);
                        nameBox.setValue(k);
                        dirty = false;
                        turned();
                    }, () -> give(k), "kit:" + k, (own ? "Your kit. " : tier.contains(k) ? "Ranked kit: " + org.altarsmp.pbx.kit.Kits.about(k) + ". " : org.altarsmp.pbx.kit.Kits.about(k) + ". ") + "Click to edit, right click to get it yourself");
        }
        if (show.isEmpty()) centered(g, tab == 1 ? "No kits of your own yet" : "Nothing matches", cx + cw / 2, y + h / 2 - 4, MUTED);
        scrollEnd(g, (show.size() + cols - 1) / cols * (kh + 6) + 4);
    }

    private void give(String kit) {
        cmd("pbx kit give @s " + kit);
        toast("Kit " + kit + " is in your inventory");
    }

    // ---------------------------------------------------------------- the editor

    private static List<ItemStack> palette = List.of();
    private static List<ItemStack> filtered = List.of();
    private static String filteredFor = "";

    private static final String PVP = " netherite_sword diamond_sword netherite_axe diamond_axe mace netherite_spear diamond_spear trident bow crossbow shield "
            + "netherite_helmet netherite_chestplate netherite_leggings netherite_boots diamond_helmet diamond_chestplate diamond_leggings diamond_boots elytra "
            + "totem_of_undying golden_apple enchanted_golden_apple ender_pearl wind_charge end_crystal obsidian respawn_anchor glowstone experience_bottle "
            + "arrow spectral_arrow firework_rocket cobweb water_bucket lava_bucket bucket powder_snow_bucket milk_bucket cooked_beef golden_carrot chorus_fruit "
            + "flint_and_steel fire_charge netherite_pickaxe diamond_pickaxe netherite_shovel oak_planks cobblestone tnt tnt_minecart rail fishing_rod snowball egg "
            + "ender_chest shulker_box white_bed ladder scaffolding slime_block honey_block sponge ";

    private static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
    }

    private static boolean in(int cat, ItemStack s) {
        String id = id(s);
        boolean potion = id.endsWith("potion") || id.equals("tipped_arrow"), throwIt = id.equals("potion") || id.equals("splash_potion");
        return switch (cat) {
            case 0 -> PVP.contains(" " + id + " ") || throwIt && s.getHoverName().getString().matches(".*(Strength|Swiftness|Healing|Fire Resistance|Regeneration|Turtle|Slow Falling|Slowness|Harming|Weakness|Wind|Weaving|Infest).*");
            case 1 -> id.matches(".*(sword|_axe|mace|bow|trident|spear|arrow|shield|pickaxe|rod|charge|crystal|firework_rocket).*");
            case 2 -> s.get(DataComponents.EQUIPPABLE) != null || id.equals("totem_of_undying");
            case 3 -> s.get(DataComponents.FOOD) != null || potion || id.equals("milk_bucket") || id.equals("experience_bottle");
            case 4 -> s.getItem() instanceof BlockItem;
            default -> true;
        };
    }

    private void refilter() {
        String find = searchBox.getValue().trim().toLowerCase(Locale.ROOT), key = category + "|" + find + "|" + palette.size();
        if (palette.isEmpty() && minecraft.level != null) {
            CreativeModeTabs.tryRebuildTabContents(minecraft.level.enabledFeatures(), true, minecraft.level.registryAccess());
            palette = new ArrayList<>(CreativeModeTabs.searchTab().getDisplayItems());
            key = category + "|" + find + "|" + palette.size();
        }
        if (key.equals(filteredFor)) return;
        filteredFor = key;
        List<ItemStack> out = new ArrayList<>();
        // Searching looks through everything, whatever tab is open.
        for (ItemStack s : palette) {
            if (find.isEmpty() ? in(category, s) : (s.getHoverName().getString() + " " + id(s)).toLowerCase(Locale.ROOT).contains(find)) out.add(s);
        }
        if (category == 0 && find.isEmpty()) out.sort(java.util.Comparator.comparingInt(s -> {
            int i = PVP.indexOf(" " + id(s) + " ");
            return i < 0 ? 300 : i;
        }));
        filtered = out;
        scrollTop("palette");
    }

    private void slot(GuiGraphicsExtractor g, int i, int x, int y, String empty) {
        boolean hov = hovered(x, y, 20, 20);
        float lit = glow("slot" + i, hov);
        int r = Math.min(Ui.R, 4);
        Ui.pane(g, x, y, 20, 20, r, Theme.mix(Ui.FIELD, Ui.HOVER, lit), i == picked ? Ui.ACCENT : Theme.mix(Ui.LINE, Ui.ACCENT, lit * 0.5f));
        ItemStack s = slots.get(i);
        if (!s.isEmpty() && Ui.alpha > 0.5f) {
            g.item(s, x + 2, y + 2);
            g.itemDecorations(font, s, x + 2, y + 2);
        }
        if (s.isEmpty()) tip(x, y, 20, 20, empty);
        else if (carried.isEmpty()) tip(x, y, 20, 20, s);
        if (hov) over = i;
        region(x, y, 20, 20, () -> press(i, false), () -> press(i, true));
    }

    private int over = -1, overPalette = -1;

    private void press(int i, boolean right) {
        ItemStack in = slots.get(i);
        if (shift() && carried.isEmpty()) {
            slots.set(i, ItemStack.EMPTY);
            dirty |= !in.isEmpty();
            return;
        }
        picked = i;
        if (carried.isEmpty()) {
            if (right && !in.isEmpty()) {
                // Right click takes half, as in any inventory.
                int half = (in.getCount() + 1) / 2;
                carried = in.copyWithCount(half);
                slots.set(i, in.getCount() == half ? ItemStack.EMPTY : in.copyWithCount(in.getCount() - half));
                dirty = true;
            } else if (!in.isEmpty() && System.currentTimeMillis() - tookAt < 100000 && i == took) {
                carried = in;
                slots.set(i, ItemStack.EMPTY);
                dirty = true;
                took = -1;
            } else {
                // The first click only selects (for the enchantments), the second picks the item up.
                took = i;
                tookAt = System.currentTimeMillis();
            }
            return;
        }
        took = -1;
        dirty = true;
        if (right) {
            if (in.isEmpty()) slots.set(i, carried.copyWithCount(1));
            else if (ItemStack.isSameItemSameComponents(in, carried) && in.getCount() < in.getMaxStackSize()) slots.set(i, in.copyWithCount(in.getCount() + 1));
            else return;
            carried = carried.getCount() <= 1 ? ItemStack.EMPTY : carried.copyWithCount(carried.getCount() - 1);
        } else if (ItemStack.isSameItemSameComponents(in, carried) && in.getMaxStackSize() > 1) {
            int sum = in.getCount() + carried.getCount(), max = in.getMaxStackSize();
            slots.set(i, in.copyWithCount(Math.min(sum, max)));
            carried = sum > max ? carried.copyWithCount(sum - max) : ItemStack.EMPTY;
        } else {
            slots.set(i, carried);
            carried = in;
        }
    }

    private int took = -1;
    private long tookAt;

    /** A new item from the list goes where it belongs: armour on, everything else in the first free slot. */
    private void add(ItemStack s) {
        ItemStack full = s.copyWithCount(s.getMaxStackSize());
        var eq = full.get(DataComponents.EQUIPPABLE);
        if (eq != null) for (int i = 0; i < WORN.length; i++) if (WORN[i] == eq.slot() && slots.get(36 + i).isEmpty()) {
            put(36 + i, full);
            return;
        }
        if (id(s).matches("shield|totem_of_undying") && slots.get(40).isEmpty()) {
            put(40, full);
            return;
        }
        for (int i = 0; i < 36; i++) if (slots.get(i).isEmpty()) {
            put(i, full);
            return;
        }
        toast("The kit is full");
    }

    private void put(int i, ItemStack s) {
        slots.set(i, s);
        picked = i;
        took = -1;
        dirty = true;
    }

    private void editor(GuiGraphicsExtractor g) {
        over = overPalette = -1;
        int x = cx, y = cy;
        // name and what to do with the kit
        place(g, nameBox, x, y, 112);
        String name = nameText.trim().toLowerCase(Locale.ROOT).replace(' ', '-');
        boolean valid = org.altarsmp.pbx.kit.Kits.validName(name), saved = !original.isEmpty() && !dirty;
        int bx = x + 116;
        button(g, bx, y, 62, 16, "save", "Save", dirty && valid, valid && !waiting, () -> save(name));
        bx += 65;
        button(g, bx, y, 62, 16, "copy", "Mine", false, true, () -> {
            waiting = true;
            PbxClient.ask("inventory");
        });
        tip(bx, y, 62, 16, "Replace this kit with what you carry and wear");
        bx += 65;
        iconButton(g, bx, y, 16, "import", saved ? "Give it to me" : "Save first", saved, () -> give(original));
        iconButton(g, bx + 18, y, 16, "share", saved ? "Copy a code others can import" : "Save first", saved, () -> PbxClient.ask("code:" + original));
        iconButton(g, bx + 36, y, 16, "star", saved ? "New bots spawn with this kit" : "Save first", saved, () -> {
            cmd("pbx kit default " + original);
            toast(original + " is the default kit now");
        });
        iconButton(g, bx + 54, y, 16, "sword", saved ? "Duel a bot with it" : "Save first", saved, () -> {
            Prefs.get().practiceKit = original;
            Prefs.get().save();
            go(Page.PRACTICE);
        });
        iconButton(g, bx + 72, y, 16, "refresh", "Empty the kit", true, () -> {
            slots = empty();
            dirty = true;
        });
        boolean own = ClientState.customKits.contains(original), arm = armed("delkit");
        if (own) iconButton(g, bx + 90, y, 16, "trash", arm ? "Click again to delete it for good" : "Delete this kit", true, () -> {
            if (!arm) {
                arm("delkit");
                return;
            }
            cmd("pbx kit delete " + original);
            toast("Kit " + original + " deleted");
            editing = dirty = false;
        });
        y += 23;

        // the kit
        int gw = 9 * 21 - 1;
        for (int i = 0; i < 5; i++) slot(g, 36 + i, x + (i == 4 ? gw - 20 : i * 21), y, WORN_NAMES[i]);
        if (Ui.width("Worn") + Ui.width("Off hand") < gw - 4 * 21 - 40) Ui.text(g, "Worn", x + 4 * 21 + 5, y + 7, MUTED);
        Ui.text(g, "Off hand", x + gw - 24 - Ui.width("Off hand"), y + 7, MUTED);
        y += 25;
        for (int i = 9; i < 36; i++) slot(g, i, x + i % 9 * 21, y + (i / 9 - 1) * 21, "");
        y += 3 * 21 + 4;
        for (int i = 0; i < 9; i++) slot(g, i, x + i * 21, y, "Hotbar " + (i + 1));
        y += 26;
        if (waiting) centered(g, "Loading...", x + gw / 2, y - 66, TEXT);
        enchants(g, x, y, gw, cy + ch - y);

        // everything there is
        int px = x + gw + 12, pw = cx + cw - px;
        int sx = Math.max(px, bx + 110);
        place(g, searchBox, sx, cy, cx + cw - sx);
        refilter();
        int py = tabs(g, "cat", px, cy + 20, pw, CATEGORIES, null, searchBox.getValue().isBlank() ? category : -1, i -> {
            category = i;
            searchBox.setValue("");
        });
        int cols = Math.max(4, (pw - 6) / 21), h = cy + ch - py - 13, off = scrollStart(g, "palette", px, py, pw, h);
        for (int i = 0; i < filtered.size(); i++) {
            int iy = py + off + i / cols * 21;
            if (iy > py + h || iy + 20 < py) continue;
            int ix = px + i % cols * 21;
            ItemStack s = filtered.get(i);
            if (hovered(ix, iy, 20, 20)) {
                overPalette = i;
                Ui.pane(g, ix, iy, 20, 20, Math.min(Ui.R, 4), Ui.HOVER, Ui.ACCENT);
            }
            if (Ui.alpha > 0.5f) g.item(s, ix + 2, iy + 2);
            if (carried.isEmpty()) tip(ix, iy, 20, 20, s);
            region(ix, iy, 20, 20, () -> {
                if (!carried.isEmpty()) carried = ItemStack.EMPTY;
                else if (shift()) carried = s.copyWithCount(s.getMaxStackSize());
                else add(s);
            }, () -> carried = s.copyWithCount(1));
        }
        scrollEnd(g, (filtered.size() + cols - 1) / cols * 21);
        Ui.text(g, fit("Click adds, Shift + click picks up, 1-9 hotbar, Q clears", pw), px, cy + ch - 9, MUTED);
        if (!carried.isEmpty()) {
            g.nextStratum();
            g.item(carried, mouseX - 8, mouseY - 8);
            g.itemDecorations(font, carried, mouseX - 8, mouseY - 8);
        }
    }

    private void save(String name) {
        if (!carried.isEmpty()) {
            for (int i = 0; i < 36 && !carried.isEmpty(); i++) if (slots.get(i).isEmpty()) {
                slots.set(i, carried);
                carried = ItemStack.EMPTY;
            }
        }
        ClientPlayNetworking.send(new PbxNet.KitItems(name, new ArrayList<>(slots)));
        original = name;
        nameText = name;
        nameBox.setValue(name);
        dirty = false;
    }

    // --- enchantments of the selected slot ---

    private static ItemStack listedFor = ItemStack.EMPTY;
    private static List<Holder.Reference<Enchantment>> usable = List.of();

    private static final List<String> BEST = List.of("sharpness", "density", "wind_burst", "power", "protection", "sweeping_edge", "fire_aspect", "looting", "flame",
            "punch", "infinity", "quick_charge", "multishot", "impaling", "loyalty", "channeling", "feather_falling", "depth_strider", "soul_speed", "swift_sneak",
            "respiration", "aqua_affinity", "efficiency", "lunge", "unbreaking", "mending");

    private List<Holder.Reference<Enchantment>> usable(ItemStack s) {
        if (!ItemStack.isSameItem(s, listedFor) || usable.isEmpty()) {
            listedFor = s;
            List<Holder.Reference<Enchantment>> l = new ArrayList<>();
            minecraft.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).listElements().forEach(e -> {
                if (e.value().canEnchant(s)) l.add(e);
            });
            l.sort(java.util.Comparator.comparingInt(e -> {
                int i = BEST.indexOf(e.key().identifier().getPath());
                return i < 0 ? 99 : i;
            }));
            usable = l;
        }
        return usable;
    }

    private void enchants(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        ItemStack s = slots.get(picked);
        if (h < 30) return;
        if (s.isEmpty()) {
            section(g, "Selected item", x, y, w);
            wrapped(g, "Click a slot to change its amount and enchantments. Click it again to pick the item up.", x, y + 13, w, MUTED);
            return;
        }
        section(g, fit(s.getHoverName().getString(), w - 20), x, y, w);
        y += 12;
        h -= 12;
        int bx = x;
        if (s.getMaxStackSize() > 1) {
            iconButton(g, x, y, 14, "minus", "Shift: down to 1", true, () -> count(s.getCount() - (shift() ? 64 : 1)));
            centered(g, String.valueOf(s.getCount()), x + 25, y + 3, Ui.ACCENT);
            iconButton(g, x + 36, y, 14, "plus", "Shift: a full stack", true, () -> count(s.getCount() + (shift() ? 64 : 1)));
            bx += 56;
        }
        List<Holder.Reference<Enchantment>> list = usable(s);
        if (list.isEmpty()) {
            Ui.text(g, "Nothing to enchant", bx, y + 3, MUTED);
            return;
        }
        int bw = (w - (bx - x) - 6) / 4;
        button(g, bx, y, bw, 14, "Best", () -> change(st -> best(st, usable(st))));
        tip(bx, y, bw, 14, "The strongest set of enchantments that go together");
        button(g, bx + bw + 3, y, bw, 14, "None", () -> change(st -> EnchantmentHelper.setEnchantments(st, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY)));
        boolean hard = s.has(DataComponents.UNBREAKABLE);
        button(g, bx + 2 * (bw + 3), y, bw * 2, 14, "Unbreakable", hard, s.isDamageableItem() || hard, () -> change(st -> {
            if (hard) st.remove(DataComponents.UNBREAKABLE);
            else st.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
        }));
        y += 18;
        h -= 18;
        int off = scrollStart(g, "enchants", x, y, w, h);
        for (int i = 0; i < list.size(); i++) {
            var e = list.get(i);
            int ey = y + off + i * 14, level = EnchantmentHelper.getItemEnchantmentLevel(e, s), max = e.value().getMaxLevel();
            if (ey > y + h || ey + 14 < y) continue;
            Ui.text(g, fit(e.value().description().getString(), w - 70), x + 2, ey + 3, level > 0 ? TEXT : MUTED);
            iconButton(g, x + w - 62, ey, 13, "minus", "", level > 0, () -> enchant(e, level - 1));
            centered(g, level == 0 ? "-" : String.valueOf(level), x + w - 40, ey + 3, level > 0 ? Ui.ACCENT : MUTED);
            // Shift goes past what the enchanting table allows.
            iconButton(g, x + w - 30, ey, 13, "plus", level >= max ? "Shift + click: past the normal limit" : "", level < max || shift() && level < 10, () -> enchant(e, level + 1));
        }
        scrollEnd(g, list.size() * 14);
    }

    private void count(int n) {
        change(s -> s.setCount(Math.max(1, Math.min(s.getMaxStackSize(), n))));
    }

    private void change(java.util.function.Consumer<ItemStack> how) {
        ItemStack s = slots.get(picked).copy();
        how.accept(s);
        slots.set(picked, s);
        dirty = true;
    }

    private void enchant(Holder.Reference<Enchantment> e, int level) {
        change(s -> EnchantmentHelper.updateEnchantments(s, m -> m.set(e, level)));
    }

    private static void best(ItemStack s, List<Holder.Reference<Enchantment>> list) {
        EnchantmentHelper.updateEnchantments(s, m -> {
            m.removeIf(x -> true);
            for (var e : list) {
                if (!BEST.contains(e.key().identifier().getPath())) continue;
                boolean fits = true;
                for (var o : m.keySet()) if (!Enchantment.areCompatible(e, o)) fits = false;
                if (fits) m.set(e, e.value().getMaxLevel());
            }
        });
    }

    // --- keys ---

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
        if (editing && !typing()) {
            int n = e.key() - 49;
            if (n >= 0 && n < 9 && !e.hasControlDown()) {
                if (overPalette >= 0 && overPalette < filtered.size()) {
                    ItemStack s = filtered.get(overPalette);
                    put(n, s.copyWithCount(s.getMaxStackSize()));
                    return true;
                }
                if (over >= 0 && over != n) {
                    ItemStack a = slots.get(over);
                    slots.set(over, slots.get(n));
                    slots.set(n, a);
                    dirty = true;
                    return true;
                }
            }
            if (e.key() == 81 && over >= 0) {
                slots.set(over, ItemStack.EMPTY);
                dirty = true;
                return true;
            }
            if (e.hasControlDown() && e.key() == 83) {
                String name = nameText.trim().toLowerCase(Locale.ROOT).replace(' ', '-');
                if (org.altarsmp.pbx.kit.Kits.validName(name)) save(name);
                else toast("Give the kit a name first");
                return true;
            }
        }
        return super.keyPressed(e);
    }

    @Override
    protected boolean pressed(int x, int y, int button) {
        // Dropping an item outside the kit throws it away.
        if (editing && !carried.isEmpty()) {
            carried = ItemStack.EMPTY;
            return true;
        }
        return false;
    }
}
