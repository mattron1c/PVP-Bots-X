package org.altarsmp.pbx.menu;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.cmd.PbxCommands;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The OP kit menu: a plain chest GUI (works for vanilla clients too).
 * List of kits -> per-kit options (preview, edit, give to you / bots / a team /
 * a percentage of nearby bots) -> preview and editor screens.
 */
public final class KitMenu {
    private KitMenu() {
    }

    /** Per-player menu settings, remembered while the server runs. */
    private static final class Prefs {
        int radius = 16;
        int percent = 50;
        int team;
        String confirm = "";
        long confirmAt;
    }

    private static final int[] RADII = {8, 16, 32, 64, 128};
    private static final Map<UUID, Prefs> PREFS = new HashMap<>();
    private static final Map<UUID, Consumer<String>> PROMPTS = new HashMap<>();
    private static final List<Runnable> LATER = new ArrayList<>();

    /** Run queued menu switches outside the click handler. Called every server tick. */
    public static void flush() {
        if (LATER.isEmpty()) return;
        List<Runnable> run = new ArrayList<>(LATER);
        LATER.clear();
        run.forEach(Runnable::run);
    }

    private static void later(Runnable r) {
        LATER.add(r);
    }

    private static Prefs prefs(ServerPlayer p) {
        return PREFS.computeIfAbsent(p.getUUID(), k -> new Prefs());
    }

    /** Captures the player's next chat line (returns true to swallow the message). */
    public static boolean onChat(ServerPlayer p, String text) {
        Consumer<String> prompt = PROMPTS.remove(p.getUUID());
        if (prompt == null) return false;
        p.level().getServer().execute(() -> prompt.accept(text.trim()));
        return true;
    }

    private static void ask(ServerPlayer p, String question, Consumer<String> answer) {
        p.closeContainer();
        PROMPTS.put(p.getUUID(), s -> {
            if (s.equalsIgnoreCase("cancel")) {
                msg(p, "Cancelled.", ChatFormatting.GRAY);
                return;
            }
            answer.accept(s);
        });
        msg(p, question + " (type it in chat, or 'cancel')", ChatFormatting.YELLOW);
    }

    private static void msg(ServerPlayer p, String text, ChatFormatting colour) {
        p.sendSystemMessage(Component.literal("[Kits] ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(colour)));
    }

    // --- item helpers -----------------------------------------------------------------

    static ItemStack button(Item item, String name, ChatFormatting colour, String... lore) {
        return label(new ItemStack(item), name, colour, lore);
    }

    static ItemStack label(ItemStack stack, String name, ChatFormatting colour, String... lore) {
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(s -> s.withItalic(false).withColor(colour)));
        List<Component> lines = new ArrayList<>();
        for (String l : lore) lines.add(Component.literal(l).withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY)));
        if (!lines.isEmpty()) stack.set(DataComponents.LORE, new ItemLore(lines));
        return stack;
    }

    private static ItemStack filler() {
        return button(Items.STAINED_GLASS_PANE.pick(net.minecraft.world.item.DyeColor.BLACK), " ", ChatFormatting.DARK_GRAY);
    }

    private static boolean valid(String name) {
        return name.matches("[a-z0-9_\\-]{1,24}");
    }

    // --- base menu -------------------------------------------------------------------

    interface Action {
        void run(int button, ContainerInput type);
    }

    /** A locked 6-row chest whose slots are buttons. */
    static class ButtonMenu extends ChestMenu {
        final Map<Integer, Action> actions = new HashMap<>();

        ButtonMenu(int id, Inventory inv, Container c) {
            super(MenuType.GENERIC_9x6, id, inv, c, 6);
        }

        @Override
        public void clicked(int slot, int button, ContainerInput type, Player player) {
            if (slot >= 0 && slot < 54 && type != ContainerInput.QUICK_CRAFT) {
                Action a = actions.get(slot);
                if (a != null) a.run(button, type);
            }
            sendAllDataToRemote();
        }

        @Override
        public ItemStack quickMoveStack(Player player, int slot) {
            return ItemStack.EMPTY;
        }
    }

    private interface Filler {
        void fill(SimpleContainer c, ButtonMenu menu);
    }

    private static void open(ServerPlayer p, String title, Filler filler) {
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> {
            SimpleContainer c = new SimpleContainer(54);
            ButtonMenu m = new ButtonMenu(id, inv, c);
            filler.fill(c, m);
            return m;
        }, Component.literal(title)));
    }

    // --- kit list --------------------------------------------------------------------

    public static void openList(ServerPlayer p, int page) {
        List<String> kits = new ArrayList<>(new TreeSet<>(PbxMod.kits().names()));
        int pages = Math.max(1, (kits.size() + 44) / 45);
        int pg = Math.max(0, Math.min(page, pages - 1));
        open(p, "Kits (" + (pg + 1) + "/" + pages + ")", (c, m) -> {
            for (int i = 0; i < 45; i++) {
                int idx = pg * 45 + i;
                if (idx >= kits.size()) break;
                String kit = kits.get(idx);
                int count = PbxMod.kits().contents(kit, p.registryAccess()).size();
                String type = kit.equals("random") ? "Random built-in kit each time"
                        : PbxMod.kits().isCustom(kit) ? (PbxMod.kits().isBuiltIn(kit) ? "Custom (overrides built-in)" : "Custom kit")
                        : "Built-in kit";
                c.setItem(i, label(PbxMod.kits().icon(kit, p.registryAccess()), kit, ChatFormatting.GOLD,
                        type + (kit.equals("random") ? "" : " - " + count + " stacks"),
                        kit.equals(PbxMod.config().defaultKit) ? "Default kit for new bots" : "",
                        "Left-click: give to yourself", "Right-click: options", "Shift-click: preview"));
                m.actions.put(i, (b, t) -> {
                    if (t == ContainerInput.QUICK_MOVE) later(() -> openPreview(p, kit));
                    else if (b == 1) later(() -> openOptions(p, kit));
                    else if (!kit.equals("random")) {
                        PbxMod.kits().give(p, kit);
                        msg(p, "Gave you kit " + kit + ".", ChatFormatting.GREEN);
                    }
                });
            }
            for (int i = 45; i < 54; i++) c.setItem(i, filler());
            if (pg > 0) {
                c.setItem(45, button(Items.ARROW, "Previous page", ChatFormatting.YELLOW));
                m.actions.put(45, (b, t) -> later(() -> openList(p, pg - 1)));
            }
            if (pg < pages - 1) {
                c.setItem(53, button(Items.ARROW, "Next page", ChatFormatting.YELLOW));
                m.actions.put(53, (b, t) -> later(() -> openList(p, pg + 1)));
            }
            c.setItem(48, button(Items.WRITABLE_BOOK, "Save my inventory as a new kit", ChatFormatting.GREEN,
                    "Saves hotbar, inventory, armour and off hand.", "You'll be asked for a name in chat."));
            m.actions.put(48, (b, t) -> ask(p, "Name for the new kit?", name -> saveNew(p, name)));
            c.setItem(49, button(Items.BOOK, "Kits", ChatFormatting.GOLD, "Kits are shared by players and bots.",
                    "Commands: /pbx kit give|near|team|spread|preview|edit", "Selector pct.50.r.32 = half the bots within 32."));
            c.setItem(50, button(Items.BARRIER, "Close", ChatFormatting.RED));
            m.actions.put(50, (b, t) -> later(p::closeContainer));
        });
    }

    private static void saveNew(ServerPlayer p, String raw) {
        String name = raw.toLowerCase(Locale.ROOT).replace(' ', '-');
        if (!valid(name) || name.equals("random")) {
            msg(p, "Use 1-24 letters, numbers, - or _.", ChatFormatting.RED);
            return;
        }
        try {
            PbxMod.kits().save(name, p);
            msg(p, "Saved kit " + name + ".", ChatFormatting.GREEN);
            openOptions(p, name);
        } catch (Exception e) {
            msg(p, "Could not save: " + e.getMessage(), ChatFormatting.RED);
        }
    }

    // --- kit options -------------------------------------------------------------------

    private static boolean confirm(ServerPlayer p, String what) {
        Prefs pr = prefs(p);
        if (pr.confirm.equals(what) && System.currentTimeMillis() - pr.confirmAt < 4000) {
            pr.confirm = "";
            return true;
        }
        pr.confirm = what;
        pr.confirmAt = System.currentTimeMillis();
        msg(p, "Click again to confirm.", ChatFormatting.YELLOW);
        return false;
    }

    private static List<String> teams() {
        TreeSet<String> t = new TreeSet<>();
        for (Bot b : PbxMod.bots().all()) if (!b.team.isEmpty()) t.add(b.team);
        return new ArrayList<>(t);
    }

    private static void toBots(ServerPlayer p, String kit, String selector, String what) {
        List<Bot> bots = PbxCommands.resolve(p.createCommandSourceStack(), selector);
        if (bots.isEmpty()) {
            msg(p, "No bots matched " + what + ".", ChatFormatting.RED);
            return;
        }
        PbxCommands.giveKit(bots, kit);
        msg(p, "Kit " + kit + " given to " + bots.size() + " bot(s) - " + what + ".", ChatFormatting.GREEN);
    }

    public static void openOptions(ServerPlayer p, String kit) {
        Prefs pr = prefs(p);
        boolean custom = PbxMod.kits().isCustom(kit);
        boolean random = kit.equals("random");
        List<String> teams = teams();
        if (pr.team >= teams.size()) pr.team = 0;
        String team = teams.isEmpty() ? null : teams.get(pr.team);
        open(p, "Kit: " + kit, (c, m) -> {
            for (int i = 0; i < 54; i++) c.setItem(i, filler());
            c.setItem(4, label(PbxMod.kits().icon(kit, p.registryAccess()), kit, ChatFormatting.GOLD,
                    custom ? "Custom kit" : random ? "A random built-in kit per bot" : "Built-in kit"));

            c.setItem(10, button(Items.ENDER_EYE, "Preview", ChatFormatting.AQUA, "See every item in the kit."));
            m.actions.put(10, (b, t) -> later(() -> openPreview(p, kit)));
            if (!random) {
                c.setItem(11, button(Items.WRITABLE_BOOK, "Edit contents", ChatFormatting.AQUA,
                        "Drag items in and out, then close or press Save.",
                        custom ? "" : "Saving makes a custom copy that overrides the built-in."));
                m.actions.put(11, (b, t) -> later(() -> openEditor(p, kit)));
                c.setItem(12, button(Items.CHEST, "Overwrite with my inventory", ChatFormatting.YELLOW, "Click twice to confirm."));
                m.actions.put(12, (b, t) -> {
                    if (!confirm(p, "overwrite:" + kit)) return;
                    try {
                        PbxMod.kits().save(kit, p);
                        msg(p, "Kit " + kit + " now matches your inventory.", ChatFormatting.GREEN);
                    } catch (Exception e) {
                        msg(p, "Could not save: " + e.getMessage(), ChatFormatting.RED);
                    }
                });
                c.setItem(13, button(Items.EMERALD, "Give to me", ChatFormatting.GREEN, "Adds the items without clearing your inventory."));
                m.actions.put(13, (b, t) -> {
                    PbxMod.kits().give(p, kit);
                    msg(p, "Gave you kit " + kit + ".", ChatFormatting.GREEN);
                });
            }
            boolean isDefault = kit.equals(PbxMod.config().defaultKit);
            c.setItem(14, button(isDefault ? Items.NETHER_STAR : Items.GOLD_NUGGET, isDefault ? "Default bot kit" : "Make default bot kit",
                    ChatFormatting.LIGHT_PURPLE, "New bots spawn with this kit."));
            m.actions.put(14, (b, t) -> {
                PbxMod.config().defaultKit = kit;
                PbxMod.saveConfig();
                msg(p, "New bots now spawn with " + kit + ".", ChatFormatting.GREEN);
                later(() -> openOptions(p, kit));
            });
            if (custom) {
                c.setItem(15, button(Items.NAME_TAG, "Rename", ChatFormatting.AQUA));
                m.actions.put(15, (b, t) -> ask(p, "New name for " + kit + "?", name -> {
                    String n = name.toLowerCase(Locale.ROOT).replace(' ', '-');
                    try {
                        if (valid(n) && PbxMod.kits().rename(kit, n)) {
                            msg(p, "Renamed to " + n + ".", ChatFormatting.GREEN);
                            openOptions(p, n);
                        } else msg(p, "That name is taken or invalid.", ChatFormatting.RED);
                    } catch (Exception e) {
                        msg(p, "Could not rename: " + e.getMessage(), ChatFormatting.RED);
                    }
                }));
                c.setItem(16, button(Items.LAVA_BUCKET, PbxMod.kits().isBuiltIn(kit) ? "Reset to built-in" : "Delete", ChatFormatting.RED,
                        "Click twice to confirm."));
                m.actions.put(16, (b, t) -> {
                    if (!confirm(p, "delete:" + kit)) return;
                    PbxMod.kits().delete(kit);
                    msg(p, "Deleted " + kit + ".", ChatFormatting.GREEN);
                    later(() -> openList(p, 0));
                });
            }

            // Bot targets.
            c.setItem(28, button(Items.SPYGLASS, "Give to the bot I'm looking at", ChatFormatting.GREEN));
            m.actions.put(28, (b, t) -> toBots(p, kit, "look", "the bot you're looking at"));
            c.setItem(29, button(Items.COMPASS, "Give to bots near me (" + pr.radius + " blocks)", ChatFormatting.GREEN,
                    "Left-click: give", "Right-click: change radius"));
            m.actions.put(29, (b, t) -> {
                if (b == 1) {
                    pr.radius = next(RADII, pr.radius);
                    later(() -> openOptions(p, kit));
                } else toBots(p, kit, "r." + pr.radius, "within " + pr.radius + " blocks");
            });
            c.setItem(30, button(Items.BANNER.white(), team == null ? "Give to a team (no teams yet)" : "Give to team " + team,
                    ChatFormatting.GREEN, "Left-click: give", "Right-click: next team", "Teams: " + (teams.isEmpty() ? "none" : String.join(", ", teams))));
            m.actions.put(30, (b, t) -> {
                if (team == null) return;
                if (b == 1) {
                    pr.team = (pr.team + 1) % teams.size();
                    later(() -> openOptions(p, kit));
                } else toBots(p, kit, "team." + team, "team " + team);
            });
            c.setItem(31, button(Items.HOPPER, "Give to " + pr.percent + "% of bots near me (" + pr.radius + " blocks)",
                    ChatFormatting.GREEN, "Picks bots at random.", "Left-click: give", "Right-click: +10%   Shift-click: -10%",
                    "Radius is shared with the button on the left."));
            m.actions.put(31, (b, t) -> {
                if (t == ContainerInput.QUICK_MOVE) {
                    pr.percent = Math.max(10, pr.percent - 10);
                    later(() -> openOptions(p, kit));
                } else if (b == 1) {
                    pr.percent = pr.percent >= 100 ? 10 : pr.percent + 10;
                    later(() -> openOptions(p, kit));
                } else toBots(p, kit, "pct." + pr.percent + ".r." + pr.radius, pr.percent + "% within " + pr.radius + " blocks");
            });
            c.setItem(32, button(Items.BEACON, "Give to ALL bots", ChatFormatting.GOLD, "Click twice to confirm."));
            m.actions.put(32, (b, t) -> {
                if (confirm(p, "all:" + kit)) toBots(p, kit, "all", "every bot");
            });
            c.setItem(34, button(Items.PLAYER_HEAD, "Give to players...", ChatFormatting.AQUA, "Type a player name in chat."));
            m.actions.put(34, (b, t) -> ask(p, "Which player gets " + kit + "?", name -> {
                ServerPlayer target = p.level().getServer().getPlayerList().getPlayerByName(name);
                if (target == null) msg(p, "No online player called " + name + ".", ChatFormatting.RED);
                else {
                    PbxMod.kits().give(target, kit);
                    msg(p, "Gave " + kit + " to " + target.getGameProfile().name() + ".", ChatFormatting.GREEN);
                }
            }));

            c.setItem(49, button(Items.ARROW, "Back", ChatFormatting.YELLOW));
            m.actions.put(49, (b, t) -> later(() -> openList(p, 0)));
        });
    }

    private static int next(int[] values, int current) {
        for (int i = 0; i < values.length; i++) if (values[i] == current) return values[(i + 1) % values.length];
        return values[0];
    }

    // --- preview & editor ------------------------------------------------------------------

    /** Menu slot for each kit slot: rows 1-3 storage, row 4 hotbar, row 5 armour + off hand. */
    static int menuSlot(String key) {
        if (key.startsWith("slot:")) {
            int i = Integer.parseInt(key.substring(5));
            return i < 9 ? 27 + i : i - 9;
        }
        EquipmentSlot es = EquipmentSlot.byName(key);
        for (int i = 0; i < 5; i++) if (org.altarsmp.pbx.kit.Kits.EQUIPMENT[i] == es) return 36 + i;
        return -1;
    }

    static String kitKey(int menuSlot) {
        if (menuSlot < 27) return "slot:" + (menuSlot + 9);
        if (menuSlot < 36) return "slot:" + (menuSlot - 27);
        if (menuSlot < 41) return org.altarsmp.pbx.kit.Kits.EQUIPMENT[menuSlot - 36].getName();
        return null;
    }

    private static final String[] EQUIP_LABELS = {"Helmet", "Chestplate", "Leggings", "Boots", "Off hand"};

    private static void fillLayout(SimpleContainer c, Map<String, ItemStack> items, boolean placeholders) {
        for (var en : items.entrySet()) {
            int s = menuSlot(en.getKey());
            if (s >= 0) c.setItem(s, en.getValue().copy());
        }
        if (placeholders) {
            for (int i = 0; i < 5; i++) {
                if (c.getItem(36 + i).isEmpty()) c.setItem(36 + i, button(Items.STAINED_GLASS_PANE.pick(net.minecraft.world.item.DyeColor.LIGHT_GRAY), EQUIP_LABELS[i] + " (empty)", ChatFormatting.GRAY));
            }
        }
        for (int i = 41; i < 54; i++) c.setItem(i, filler());
    }

    public static void openPreview(ServerPlayer p, String kit) {
        Map<String, ItemStack> items = PbxMod.kits().contents(kit, p.registryAccess());
        open(p, "Preview: " + kit, (c, m) -> {
            fillLayout(c, items, true);
            c.setItem(45, button(Items.ARROW, "Back", ChatFormatting.YELLOW));
            m.actions.put(45, (b, t) -> later(() -> openOptions(p, kit)));
            if (!kit.equals("random")) {
                c.setItem(49, button(Items.EMERALD, "Give to me", ChatFormatting.GREEN));
                m.actions.put(49, (b, t) -> {
                    PbxMod.kits().give(p, kit);
                    msg(p, "Gave you kit " + kit + ".", ChatFormatting.GREEN);
                });
                c.setItem(53, button(Items.WRITABLE_BOOK, "Edit", ChatFormatting.AQUA));
                m.actions.put(53, (b, t) -> later(() -> openEditor(p, kit)));
            }
        });
    }

    /** Editable chest: slots 0-40 are the kit, 41-53 are locked controls. Saves on close. */
    static final class EditorMenu extends ChestMenu {
        private final SimpleContainer box;
        private final String kit;
        private final ServerPlayer owner;
        private boolean cancelled;
        private boolean saved;

        EditorMenu(int id, Inventory inv, SimpleContainer box, String kit, ServerPlayer owner) {
            super(MenuType.GENERIC_9x6, id, inv, box, 6);
            this.box = box;
            this.kit = kit;
            this.owner = owner;
        }

        @Override
        public void clicked(int slot, int button, ContainerInput type, Player player) {
            if (slot >= 41 && slot < 54) {
                if (slot == 45) {
                    cancelled = true;
                    later(owner::closeContainer);
                } else if (slot == 49) {
                    save();
                    later(() -> openOptions(owner, kit));
                }
                sendAllDataToRemote();
                return;
            }
            if (slot >= 36 && slot < 41 && box.getItem(slot).is(Items.STAINED_GLASS_PANE.pick(net.minecraft.world.item.DyeColor.LIGHT_GRAY))
                    && box.getItem(slot).has(DataComponents.CUSTOM_NAME)) {
                box.setItem(slot, ItemStack.EMPTY);       // clear the placeholder before the drop lands
            }
            super.clicked(slot, button, type, player);
        }

        private void save() {
            if (saved || cancelled) return;
            saved = true;
            Map<String, ItemStack> items = new LinkedHashMap<>();
            for (int i = 0; i < 41; i++) {
                ItemStack s = box.getItem(i);
                if (s.isEmpty() || (s.is(Items.STAINED_GLASS_PANE.pick(net.minecraft.world.item.DyeColor.LIGHT_GRAY)) && s.has(DataComponents.CUSTOM_NAME))) continue;
                items.put(kitKey(i), s.copy());
            }
            try {
                PbxMod.kits().saveContents(kit, items, owner.registryAccess());
                msg(owner, "Saved kit " + kit + " (" + items.size() + " stacks).", ChatFormatting.GREEN);
            } catch (Exception e) {
                msg(owner, "Could not save: " + e.getMessage(), ChatFormatting.RED);
            }
        }

        @Override
        public void removed(Player player) {
            save();
            // Editing is creative-style: nothing taken out of the editor is lost, nothing put in is duplicated.
            super.removed(player);
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }

    public static void openEditor(ServerPlayer p, String kit) {
        String name = kit.toLowerCase(Locale.ROOT);
        if (!valid(name) || name.equals("random")) {
            msg(p, "Invalid kit name.", ChatFormatting.RED);
            return;
        }
        Map<String, ItemStack> items = PbxMod.kits().exists(name) ? PbxMod.kits().contents(name, p.registryAccess()) : Map.of();
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> {
            SimpleContainer box = new SimpleContainer(54);
            fillLayout(box, items, true);
            box.setItem(45, button(Items.CONCRETE.pick(net.minecraft.world.item.DyeColor.RED), "Cancel", ChatFormatting.RED, "Close without saving."));
            box.setItem(49, button(Items.CONCRETE.pick(net.minecraft.world.item.DyeColor.LIME), "Save", ChatFormatting.GREEN, "Closing the menu also saves."));
            box.setItem(47, button(Items.PAPER, "Layout", ChatFormatting.GOLD, "Rows 1-3: inventory", "Row 4: hotbar",
                    "Row 5: helmet, chestplate, leggings, boots, off hand"));
            return new EditorMenu(id, inv, box, name, p);
        }, Component.literal("Editing kit: " + name)));
    }
}
