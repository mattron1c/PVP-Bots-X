package org.altarsmp.pbx.cmd;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceArgument;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimPattern;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Bot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * /e (also /pbx easycommand): quick item edits for gearing up bot armies -
 * enchant, trim, rename, lore, dye, repair, unbreakable, and copying gear to bots.
 * OP only. Works on the item in your main hand unless a command says otherwise.
 */
public final class EasyCommands {
    private EasyCommands() {
    }

    /** Vanilla's saved enchantment level range is 1-255; anything higher makes the item unsaveable. */
    private static final int MAX_LEVEL = 255;

    private static final SuggestionProvider<CommandSourceStack> BOT_SEL = (ctx, b) -> {
        List<String> s = new ArrayList<>(List.of("all", "near", "look", "r.16", "r.32", "pct.50.r.32"));
        for (Bot bot : PbxMod.bots().all()) {
            s.add(bot.name);
            if (!bot.team.isEmpty() && !s.contains("team." + bot.team)) s.add("team." + bot.team);
        }
        return SharedSuggestionProvider.suggest(s, b);
    };
    private static final SuggestionProvider<CommandSourceStack> COLOURS = (ctx, b) -> {
        List<String> s = new ArrayList<>();
        for (DyeColor d : DyeColor.values()) s.add(d.getName());
        s.add("#ff0000");
        return SharedSuggestionProvider.suggest(s, b);
    };

    public static void register(CommandDispatcher<CommandSourceStack> d, CommandBuildContext reg) {
        var root = literal("e").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
        root.executes(EasyCommands::help);
        root.then(literal("help").executes(EasyCommands::help));

        // --- enchanting ---
        root.then(literal("enchant").then(argument("enchantment", ResourceArgument.resource(reg, Registries.ENCHANTMENT))
                .executes(c -> enchant(c, -1))
                .then(argument("level", IntegerArgumentType.integer(0, 3247))
                        .executes(c -> enchant(c, IntegerArgumentType.getInteger(c, "level"))))));
        root.then(literal("unenchant")
                .executes(c -> held(c, s -> EnchantmentHelper.setEnchantments(s, ItemEnchantments.EMPTY), "Removed all enchantments."))
                .then(argument("enchantment", ResourceArgument.resource(reg, Registries.ENCHANTMENT)).executes(c -> {
                    Holder<Enchantment> e = ResourceArgument.getEnchantment(c, "enchantment");
                    return held(c, s -> EnchantmentHelper.updateEnchantments(s, m -> m.removeIf(h -> h.equals(e))),
                            "Removed " + name(e) + ".");
                })));
        root.then(literal("maxenchant").executes(c -> allEnchants(c, false, 0)));
        root.then(literal("godenchant")
                .executes(c -> allEnchants(c, true, 0))
                .then(argument("level", IntegerArgumentType.integer(1, 3247))
                        .executes(c -> allEnchants(c, true, IntegerArgumentType.getInteger(c, "level")))));

        // --- trims ---
        root.then(literal("trim")
                .then(literal("remove")
                        .executes(c -> held(c, s -> s.remove(DataComponents.TRIM), "Trim removed."))
                        .then(literal("all").executes(c -> armour(c, s -> s.remove(DataComponents.TRIM), "Trims removed from your armour."))))
                .then(argument("pattern", ResourceArgument.resource(reg, Registries.TRIM_PATTERN))
                        .then(argument("material", ResourceArgument.resource(reg, Registries.TRIM_MATERIAL))
                                .executes(c -> trim(c, false))
                                .then(literal("all").executes(c -> trim(c, true))))));

        // --- looks ---
        root.then(literal("rename").then(argument("name", StringArgumentType.greedyString()).executes(c -> {
            Component n = colour(StringArgumentType.getString(c, "name"));
            return held(c, s -> s.set(DataComponents.CUSTOM_NAME, n), "Renamed.");
        })));
        root.then(literal("lore")
                .then(literal("add").then(argument("text", StringArgumentType.greedyString()).executes(c -> {
                    Component line = colour(StringArgumentType.getString(c, "text"));
                    return held(c, s -> s.set(DataComponents.LORE, s.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).withLineAdded(line)),
                            "Lore line added.");
                })))
                .then(literal("clear").executes(c -> held(c, s -> s.remove(DataComponents.LORE), "Lore cleared."))));
        root.then(literal("dye").then(argument("colour", StringArgumentType.word()).suggests(COLOURS).executes(c -> {
            Integer rgb = parseColour(StringArgumentType.getString(c, "colour"));
            if (rgb == null) return fail(c, "Use a dye colour name or #RRGGBB.");
            return held(c, s -> s.set(DataComponents.DYED_COLOR, new DyedItemColor(rgb)), "Dyed (shows on leather armour, wolf armour and similar).");
        })));
        root.then(literal("glow")
                .executes(c -> held(c, s -> s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, !s.hasFoil()), "Glint toggled."))
                .then(argument("on", BoolArgumentType.bool()).executes(c -> {
                    boolean on = BoolArgumentType.getBool(c, "on");
                    return held(c, s -> s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, on), "Glint " + (on ? "on." : "off."));
                })));

        // --- durability & stacks ---
        root.then(literal("unbreakable")
                .executes(c -> held(c, s -> s.set(DataComponents.UNBREAKABLE, Unit.INSTANCE), "Now unbreakable."))
                .then(argument("on", BoolArgumentType.bool()).executes(c -> {
                    boolean on = BoolArgumentType.getBool(c, "on");
                    return held(c, s -> {
                        if (on) s.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
                        else s.remove(DataComponents.UNBREAKABLE);
                    }, on ? "Now unbreakable." : "Breakable again.");
                }))
                .then(literal("all").executes(c -> everything(c, s -> {
                    if (s.isDamageableItem()) s.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
                }, "Everything you carry is now unbreakable."))));
        root.then(literal("repair")
                .executes(c -> held(c, s -> s.setDamageValue(0), "Repaired."))
                .then(literal("all").executes(c -> everything(c, s -> s.setDamageValue(0), "Repaired everything you carry."))));
        root.then(literal("amount").then(argument("count", IntegerArgumentType.integer(1, 99)).executes(c -> {
            int n = IntegerArgumentType.getInteger(c, "count");
            return held(c, s -> {
                if (s.getMaxStackSize() < n) s.set(DataComponents.MAX_STACK_SIZE, n);
                s.setCount(n);
            }, "Stack set to " + n + ".");
        })));
        root.then(literal("dupe")
                .executes(c -> dupe(c, 1))
                .then(argument("copies", IntegerArgumentType.integer(1, 36)).executes(c -> dupe(c, IntegerArgumentType.getInteger(c, "copies")))));
        root.then(literal("hat").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            ItemStack hand = p.getMainHandItem();
            if (hand.isEmpty()) return fail(c, "Hold something first.");
            ItemStack head = p.getItemBySlot(EquipmentSlot.HEAD);
            p.setItemSlot(EquipmentSlot.HEAD, hand.copy());
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, head);
            return ok(c, "Nice hat.");
        }));

        // --- arming bots ---
        root.then(literal("tobots").then(argument("bots", StringArgumentType.word()).suggests(BOT_SEL).executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            ItemStack hand = p.getMainHandItem();
            if (hand.isEmpty()) return fail(c, "Hold the item to hand out.");
            List<Bot> bots = PbxCommands.resolve(c.getSource(), StringArgumentType.getString(c, "bots"));
            int n = 0;
            for (Bot b : bots) {
                if (!b.alive()) continue;
                giveToBot(b, hand.copy());
                n++;
            }
            return n == 0 ? fail(c, "No spawned bots matched.") : ok(c, "Gave a copy of " + hand.getHoverName().getString() + " to " + n + " bot(s).");
        })));
        root.then(literal("armortobots").then(argument("bots", StringArgumentType.word()).suggests(BOT_SEL).executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            List<Bot> bots = PbxCommands.resolve(c.getSource(), StringArgumentType.getString(c, "bots"));
            int n = 0;
            for (Bot b : bots) {
                if (!b.alive()) continue;
                for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                    ItemStack worn = p.getItemBySlot(s);
                    if (!worn.isEmpty()) b.entity().setItemSlot(s, worn.copy());
                }
                n++;
            }
            return n == 0 ? fail(c, "No spawned bots matched.") : ok(c, "Copied your armour onto " + n + " bot(s).");
        })));

        LiteralCommandNode<CommandSourceStack> node = d.register(root);
        d.register(literal("pbx").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(literal("easycommand").redirect(node)));
    }

    // --- implementations ------------------------------------------------------------------

    private static int help(CommandContext<CommandSourceStack> c) {
        String[] lines = {
                "/e enchant <enchantment> [level]  (0 removes, max saved level is 255)",
                "/e unenchant [enchantment]   /e maxenchant   /e godenchant [level]",
                "/e trim <pattern> <material> [all]   /e trim remove [all]",
                "/e rename <text>   /e lore add <text> | clear   (& colour codes work)",
                "/e dye <colour|#hex>   /e glow [true|false]   /e hat",
                "/e unbreakable [true|false|all]   /e repair [all]",
                "/e amount <1-99>   /e dupe [copies]",
                "/e tobots <bots>  - copy your held item to bots",
                "/e armortobots <bots>  - copy your worn armour to bots",
                "Bot selectors: all, near, look, r.<radius>, team.<name>, pct.<percent>.r.<radius>, or names a+b",
        };
        c.getSource().sendSuccess(() -> Component.literal("[E] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal("Quick item commands").withStyle(ChatFormatting.YELLOW)), false);
        for (String l : lines) c.getSource().sendSuccess(() -> Component.literal(" " + l).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int ok(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal("[E] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(msg).withStyle(ChatFormatting.GREEN)), false);
        return 1;
    }

    private static int fail(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendFailure(Component.literal("[E] " + msg));
        return 0;
    }

    private static String name(Holder<Enchantment> e) {
        return e.value().description().getString();
    }

    /** Applies a change to the main-hand item. */
    private static int held(CommandContext<CommandSourceStack> c, Consumer<ItemStack> change, String done) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        ItemStack s = p.getMainHandItem();
        if (s.isEmpty()) return fail(c, "Hold an item in your main hand.");
        change.accept(s);
        p.inventoryMenu.broadcastChanges();
        return ok(c, done);
    }

    private static int armour(CommandContext<CommandSourceStack> c, Consumer<ItemStack> change, String done) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        int n = 0;
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack worn = p.getItemBySlot(s);
            if (worn.isEmpty()) continue;
            change.accept(worn);
            n++;
        }
        if (n == 0) return fail(c, "You aren't wearing any armour.");
        p.inventoryMenu.broadcastChanges();
        return ok(c, done);
    }

    private static int everything(CommandContext<CommandSourceStack> c, Consumer<ItemStack> change, String done) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty()) change.accept(s);
        }
        for (EquipmentSlot s : EquipmentSlot.values()) {
            ItemStack worn = p.getItemBySlot(s);
            if (!worn.isEmpty()) change.accept(worn);
        }
        p.inventoryMenu.broadcastChanges();
        return ok(c, done);
    }

    private static int enchant(CommandContext<CommandSourceStack> c, int level) throws CommandSyntaxException {
        Holder<Enchantment> e = ResourceArgument.getEnchantment(c, "enchantment");
        int lvl = level < 0 ? e.value().getMaxLevel() : level;
        boolean clamped = lvl > MAX_LEVEL;
        int finalLvl = Math.min(lvl, MAX_LEVEL);
        if (finalLvl == 0) {
            return held(c, s -> EnchantmentHelper.updateEnchantments(s, m -> m.removeIf(h -> h.equals(e))), "Removed " + name(e) + ".");
        }
        return held(c, s -> EnchantmentHelper.updateEnchantments(s, m -> m.set(e, finalLvl)),
                "Added " + name(e) + " " + finalLvl + (clamped ? " (Minecraft can't save levels above 255, so it was capped)" : "") + ".");
    }

    /**
     * maxenchant: every enchantment the item supports at its max level, skipping
     * curses and anything that conflicts with what is already on it.
     * godenchant: every supported enchantment, conflicts ignored, at the given level.
     */
    private static int allEnchants(CommandContext<CommandSourceStack> c, boolean god, int level) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        ItemStack s = p.getMainHandItem();
        if (s.isEmpty()) return fail(c, "Hold an item in your main hand.");
        var lookup = p.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        int lvlCap = Math.min(MAX_LEVEL, level);
        int[] added = {0};
        EnchantmentHelper.updateEnchantments(s, m -> {
            lookup.listElements().forEach(h -> {
                if (h.is(EnchantmentTags.CURSE)) return;
                if (!h.value().canEnchant(s) && !h.value().isSupportedItem(s)) return;
                if (!god) {
                    for (Holder<Enchantment> existing : m.keySet()) {
                        if (!existing.equals(h) && !Enchantment.areCompatible(existing, h)) return;
                    }
                }
                m.set(h, lvlCap > 0 ? lvlCap : h.value().getMaxLevel());
                added[0]++;
            });
        });
        p.inventoryMenu.broadcastChanges();
        if (added[0] == 0) return fail(c, "No enchantments apply to that item.");
        return ok(c, "Applied " + added[0] + " enchantment(s)" + (level > MAX_LEVEL ? " (capped at level 255)" : "") + ".");
    }

    private static int trim(CommandContext<CommandSourceStack> c, boolean all) throws CommandSyntaxException {
        Holder<TrimPattern> pattern = ResourceArgument.getResource(c, "pattern", Registries.TRIM_PATTERN);
        Holder<TrimMaterial> material = ResourceArgument.getResource(c, "material", Registries.TRIM_MATERIAL);
        ArmorTrim trim = new ArmorTrim(material, pattern);
        String what = pattern.unwrapKey().map(k -> k.identifier().getPath()).orElse("trim") + " / "
                + material.unwrapKey().map(k -> k.identifier().getPath()).orElse("material");
        if (all) return armour(c, s -> s.set(DataComponents.TRIM, trim), "Trimmed your armour: " + what + ".");
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (!p.getMainHandItem().has(DataComponents.EQUIPPABLE)) return fail(c, "Hold a piece of armour (or use '... all' for what you wear).");
        return held(c, s -> s.set(DataComponents.TRIM, trim), "Trimmed: " + what + ".");
    }

    private static int dupe(CommandContext<CommandSourceStack> c, int copies) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        ItemStack s = p.getMainHandItem();
        if (s.isEmpty()) return fail(c, "Hold an item first.");
        for (int i = 0; i < copies; i++) {
            ItemStack copy = s.copy();
            if (!p.getInventory().add(copy)) p.drop(copy, false);
        }
        return ok(c, "Made " + copies + " cop" + (copies == 1 ? "y." : "ies."));
    }

    /** Armour goes on, everything else into the bot's inventory (replacing the held slot if full). */
    private static void giveToBot(Bot b, ItemStack stack) {
        var e = b.entity();
        var equippable = stack.get(DataComponents.EQUIPPABLE);
        if (equippable != null && equippable.slot().isArmor()) {
            e.setItemSlot(equippable.slot(), stack);
            return;
        }
        if (!e.getInventory().add(stack)) e.getInventory().setItem(e.getInventory().getSelectedSlot(), stack);
    }

    /** "&6Gold &lbold" style codes. */
    private static Component colour(String raw) {
        return Component.literal(raw.replaceAll("&([0-9a-fk-orA-FK-OR])", "§$1")).withStyle(s -> s.withItalic(false));
    }

    private static Integer parseColour(String raw) {
        String s = raw.toLowerCase(Locale.ROOT);
        if (s.startsWith("#")) s = s.substring(1);
        if (s.matches("[0-9a-f]{6}")) return Integer.parseInt(s, 16);
        DyeColor d = DyeColor.byName(raw.toLowerCase(Locale.ROOT), null);
        return d == null ? null : d.getTextureDiffuseColor() & 0xFFFFFF;
    }
}
