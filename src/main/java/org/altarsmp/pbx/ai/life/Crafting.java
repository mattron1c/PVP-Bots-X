package org.altarsmp.pbx.ai.life;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Body;
import org.altarsmp.pbx.ai.Build;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Nav;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The bot's recipe book. Each entry is a crafting-grid layout of ingredient
 * kinds; at craft time the bot lays real items from its inventory into that
 * grid and asks the server's own recipe manager what it makes - so wood types
 * (oak planks, a birch boat), datapack recipes and every vanilla rule apply.
 * Grids bigger than 2x2 need a crafting table within reach, exactly as for a
 * player; the bot places its own when there is none.
 */
public final class Crafting {
    private Crafting() {
    }

    /** What an ingredient slot accepts, and how the bot can get more of it when short. */
    public enum Kind {
        LOG(s -> s.is(ItemTags.LOGS), null),
        PLANKS(s -> s.is(ItemTags.PLANKS), "planks"),
        STICK(s -> s.is(Items.STICK), "sticks"),
        COBBLE(s -> s.is(ItemTags.STONE_TOOL_MATERIALS), null),
        STONE_BLOCK(s -> s.is(ItemTags.STONE_CRAFTING_MATERIALS), null),
        IRON(s -> s.is(Items.IRON_INGOT), "iron_from_block"),
        GOLD(s -> s.is(Items.GOLD_INGOT), "gold_from_block"),
        IRON_BLOCK(s -> s.is(Items.IRON_BLOCK), null),
        GOLD_BLOCK(s -> s.is(Items.GOLD_BLOCK), null),
        APPLE(s -> s.is(Items.APPLE), null),
        FLINT(s -> s.is(Items.FLINT), null),
        FEATHER(s -> s.is(Items.FEATHER), null),
        WHEAT(s -> s.is(Items.WHEAT), null),
        COAL(s -> s.is(ItemTags.COALS), null);

        public final Predicate<ItemStack> test;
        /** Recipe that makes more of this, or null (gather it, or go without). */
        public final String madeBy;

        Kind(Predicate<ItemStack> test, String madeBy) {
            this.test = test;
            this.madeBy = madeBy;
        }
    }

    public record Recipe(String name, String[] rows, Map<Character, Kind> keys, Item icon) {
        public int width() {
            int w = 0;
            for (String r : rows) w = Math.max(w, r.length());
            return w;
        }

        public int height() {
            return rows.length;
        }

        public boolean needsTable() {
            return width() > 2 || height() > 2;
        }

        /** How many of each ingredient kind one craft uses. */
        public Map<Kind, Integer> counts() {
            Map<Kind, Integer> m = new LinkedHashMap<>();
            for (String r : rows) for (char ch : r.toCharArray()) if (ch != ' ') m.merge(keys.get(ch), 1, Integer::sum);
            return m;
        }
    }

    private static final Map<String, Recipe> BOOK = new LinkedHashMap<>();

    private static void add(String name, Item icon, String keys, String... rows) {
        Map<Character, Kind> m = new HashMap<>();
        for (String k : keys.split(",")) m.put(k.charAt(0), Kind.valueOf(k.substring(2)));
        BOOK.put(name, new Recipe(name, rows, m, icon));
    }

    static {
        add("planks", Items.OAK_PLANKS, "L=LOG", "L");
        add("sticks", Items.STICK, "P=PLANKS", "P", "P");
        add("crafting_table", Items.CRAFTING_TABLE, "P=PLANKS", "PP", "PP");
        add("boat", Items.OAK_BOAT, "P=PLANKS", "P P", "PPP");
        add("wooden_sword", Items.WOODEN_SWORD, "M=PLANKS,S=STICK", "M", "M", "S");
        add("wooden_pickaxe", Items.WOODEN_PICKAXE, "M=PLANKS,S=STICK", "MMM", " S ", " S ");
        add("wooden_axe", Items.WOODEN_AXE, "M=PLANKS,S=STICK", "MM", "MS", " S");
        add("stone_sword", Items.STONE_SWORD, "M=COBBLE,S=STICK", "M", "M", "S");
        add("stone_pickaxe", Items.STONE_PICKAXE, "M=COBBLE,S=STICK", "MMM", " S ", " S ");
        add("stone_axe", Items.STONE_AXE, "M=COBBLE,S=STICK", "MM", "MS", " S");
        add("stone_shovel", Items.STONE_SHOVEL, "M=COBBLE,S=STICK", "M", "S", "S");
        add("iron_sword", Items.IRON_SWORD, "M=IRON,S=STICK", "M", "M", "S");
        add("iron_pickaxe", Items.IRON_PICKAXE, "M=IRON,S=STICK", "MMM", " S ", " S ");
        add("iron_axe", Items.IRON_AXE, "M=IRON,S=STICK", "MM", "MS", " S");
        add("shield", Items.SHIELD, "W=PLANKS,I=IRON", "WIW", "WWW", " W ");
        add("bucket", Items.BUCKET, "I=IRON", "I I", " I ");
        add("shears", Items.SHEARS, "I=IRON", " I", "I ");
        add("golden_apple", Items.GOLDEN_APPLE, "G=GOLD,A=APPLE", "GGG", "GAG", "GGG");
        add("arrows", Items.ARROW, "F=FLINT,S=STICK,E=FEATHER", "F", "S", "E");
        add("bread", Items.BREAD, "W=WHEAT", "WWW");
        add("furnace", Items.FURNACE, "C=STONE_BLOCK", "CCC", "C C", "CCC");
        add("torches", Items.TORCH, "C=COAL,S=STICK", "C", "S");
        add("iron_from_block", Items.IRON_INGOT, "B=IRON_BLOCK", "B");
        add("gold_from_block", Items.GOLD_INGOT, "B=GOLD_BLOCK", "B");
    }

    public static Recipe get(String name) {
        return BOOK.get(name);
    }

    // --- inventory views ------------------------------------------------------------------

    /** The single item type of a kind the bot holds most of, and how many (a boat wants 5 planks of ONE wood). */
    static Item bestOf(Body body, Kind kind, int[] countOut) {
        Map<Item, Integer> per = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack s = body.inv().getItem(i);
            if (!s.isEmpty() && kind.test.test(s)) per.merge(s.getItem(), s.getCount(), Integer::sum);
        }
        Item best = null;
        int n = 0;
        for (var e : per.entrySet()) {
            if (e.getValue() > n) {
                n = e.getValue();
                best = e.getKey();
            }
        }
        countOut[0] = n;
        return best;
    }

    public static int count(Body body, Kind kind) {
        int[] n = new int[1];
        bestOf(body, kind, n);
        return n[0];
    }

    // --- planning -----------------------------------------------------------------------

    /** The next action towards crafting a recipe. */
    public sealed interface Step permits Craft, PlaceTable, Gather, Impossible {
    }

    public record Craft(Recipe recipe) implements Step {
    }

    public record PlaceTable() implements Step {
    }

    public record Gather(Kind kind) implements Step {
    }

    public record Impossible(String why) implements Step {
    }

    /**
     * Works out what to do next to end up with {@code goal}: craft a missing
     * ingredient first (sticks from planks, planks from logs), make and place a
     * table, gather logs or stone, or give up.
     */
    public static Step next(Ctx c, Recipe goal) {
        return next(c, goal, 0);
    }

    private static Step next(Ctx c, Recipe goal, int depth) {
        if (depth > 5) return new Impossible("recipe chain too deep");
        for (var e : goal.counts().entrySet()) {
            Kind kind = e.getKey();
            if (count(c.body, kind) >= e.getValue()) continue;
            if (kind.madeBy != null) {
                Recipe sub = BOOK.get(kind.madeBy);
                Step s = next(c, sub, depth + 1);
                if (!(s instanceof Impossible)) return s;
            }
            if (kind == Kind.LOG || kind == Kind.COBBLE || kind == Kind.STONE_BLOCK) return new Gather(kind);
            return new Impossible("no " + kind.name().toLowerCase());
        }
        if (goal.needsTable() && tableNear(c) == null) {
            if (c.body.has(Items.CRAFTING_TABLE)) return new PlaceTable();
            return next(c, BOOK.get("crafting_table"), depth + 1);
        }
        return new Craft(goal);
    }

    // --- tables ----------------------------------------------------------------------------

    /** A crafting table close enough to use (players reach about 4.5 blocks). */
    public static BlockPos tableNear(Ctx c) {
        BlockPos at = c.self().blockPosition();
        Vec3 eye = c.self().getEyePosition();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(at.offset(-4, -2, -4), at.offset(4, 3, 4))) {
            if (!c.level().getBlockState(pos).is(Blocks.CRAFTING_TABLE)) continue;
            double d = eye.distanceToSqr(Vec3.atCenterOf(pos));
            if (d <= Build.REACH * Build.REACH && d < bd) {
                bd = d;
                best = pos.immutable();
            }
        }
        return best;
    }

    /** Puts a block item down beside us, the way a player drops a table or furnace next to them. */
    public static BlockPos placeBeside(Ctx c, Predicate<ItemStack> item) {
        var self = c.self();
        BlockPos feet = self.blockPosition();
        for (BlockPos cell : new BlockPos[]{feet.north(), feet.south(), feet.east(), feet.west(),
                feet.north().east(), feet.south().west(), feet.north().west(), feet.south().east()}) {
            var lvl = c.level();
            if (!lvl.getBlockState(cell).canBeReplaced() || !Nav.solid(lvl, cell.below())) continue;
            if (!lvl.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, new net.minecraft.world.phys.AABB(cell)).isEmpty()) continue;
            if (Build.place(c.body, cell, item)) return cell;
        }
        return null;
    }

    // --- crafting ---------------------------------------------------------------------------

    /**
     * Lays the recipe's grid out of real inventory items and crafts it through
     * the server's recipe manager. @return the result, or EMPTY if it didn't match
     */
    public static ItemStack craft(Ctx c, Recipe r) {
        Body body = c.body;
        int w = r.width(), h = r.height();
        Map<Character, Item> pick = new HashMap<>();
        Map<Kind, Integer> counts = r.counts();
        for (var e : r.keys().entrySet()) {
            int[] n = new int[1];
            Item item = bestOf(body, e.getValue(), n);
            if (item == null || n[0] < counts.get(e.getValue())) return ItemStack.EMPTY;
            pick.put(e.getKey(), item);
        }
        List<ItemStack> grid = new ArrayList<>(w * h);
        for (String row : r.rows()) {
            for (int x = 0; x < w; x++) {
                char ch = x < row.length() ? row.charAt(x) : ' ';
                grid.add(ch == ' ' ? ItemStack.EMPTY : new ItemStack(pick.get(ch)));
            }
        }
        CraftingInput input = CraftingInput.of(w, h, grid);
        var server = c.level().getServer();
        var match = server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, c.level());
        if (match.isEmpty()) return ItemStack.EMPTY;
        ItemStack out = match.get().value().assemble(input, c.level().registryAccess());
        if (out.isEmpty()) return ItemStack.EMPTY;
        // Take the ingredients.
        for (ItemStack g : grid) {
            if (g.isEmpty()) continue;
            for (int i = 0; i < 36; i++) {
                ItemStack s = body.inv().getItem(i);
                if (s.is(g.getItem())) {
                    s.shrink(1);
                    break;
                }
            }
        }
        ItemStack give = out.copy();
        if (!body.inv().add(give) && !give.isEmpty()) c.self().drop(give, false);
        return out;
    }
}
