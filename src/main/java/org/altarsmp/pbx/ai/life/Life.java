package org.altarsmp.pbx.ai.life;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.Build;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Dig;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.util.Gear;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Everything a bot does when it is not fighting, like a player between
 * fights: picks up loot, wears better armour it finds, crafts what it ran out
 * of (a new sword, a shield, arrows, golden apples, building planks, bread),
 * cooks raw food in a furnace, and - starting with nothing - punches a tree,
 * makes a table and wooden tools, then mines stone for stone ones.
 *
 * Also the work loop the boat chase uses mid-fight: get the wood, place a
 * table, craft the boat.
 */
public final class Life {

    private static final int RADIUS = 24;

    private Crafting.Recipe goal;
    private String goalWhy = "";
    private int goalTimeout;
    private int craftTimer;
    private int thinkTimer = 20;
    private int armorTimer;
    private int failCooldown;
    private final Set<String> failed = new HashSet<>();
    private int failedClear;

    // gathering
    private Crafting.Kind gathering;
    private BlockPos gatherAt;
    private int gatherTicks;
    private int scanCursor;
    private final Set<BlockPos> unreachable = new HashSet<>();
    private int collectTicks;

    // pickup
    private ItemEntity pickup;
    private int pickupTicks;
    private final Set<Integer> skipItems = new HashSet<>();

    // placed blocks to take back
    private BlockPos ourTable;
    private BlockPos ourFurnace;
    private int recoverDelay;

    // hobby: chopping or mining for its own sake while roaming
    private Crafting.Kind hobby;
    private int hobbyTarget;
    private int hobbyTicks;

    // smelting
    private BlockPos smeltAt;
    private int smeltTicks;

    public void reset() {
        goal = null;
        gathering = null;
        gatherAt = null;
        pickup = null;
        smeltAt = null;
        collectTicks = 0;
        hobby = null;
    }

    /** No chore in progress (dormant bots only sleep when idle). */
    public boolean idle() {
        return goal == null && gathering == null && pickup == null && smeltAt == null && collectTicks == 0 && hobby == null;
    }

    public static boolean enabled(Ctx c) {
        return c.has(Style.LIFE_SKILLS) && PbxMod.config().botsLifeSkills && !c.self().isSpectator();
    }

    // --- the chore loop (no enemy around) ----------------------------------------------------

    private boolean roam = true;

    /**
     * @param roam false for a bot holding a position or guarding: chores that
     *             would walk it away (chopping, mining, far loot) are skipped
     * @return true if a chore used the body this tick
     */
    public boolean tick(Ctx c, boolean roam) {
        if (!enabled(c)) return false;
        this.roam = roam;
        if (failCooldown > 0) failCooldown--;
        if (++failedClear > 2400) {
            failedClear = 0;
            failed.clear();
            unreachable.clear();
            skipItems.clear();
        }
        if (--armorTimer <= 0) {
            armorTimer = 40;
            wearBest(c);
        }
        if (collectTicks > 0) {
            collectTicks--;
            if (collect(c, 6)) return true;
        }
        if (pickup != null || (c.tick % 10 == 0 && findPickup(c))) {
            if (doPickup(c)) return true;
        }
        if (smeltAt != null) return smelt(c);
        if (goal != null) return work(c);
        if (hobby != null) return doHobby(c);
        if (--thinkTimer <= 0) {
            thinkTimer = 40;
            if (chooseGoal(c)) return work(c);
            if (startSmelt(c)) return true;
            if (recover(c)) return true;
        }
        return false;
    }

    /** Sets a crafting goal (also used by the boat chase). */
    public void want(String recipe, String why) {
        Crafting.Recipe r = Crafting.get(recipe);
        if (r == null || (goal != null && goal.name().equals(recipe))) return;
        goal = r;
        goalWhy = why;
        goalTimeout = 20 * 90;
    }

    public boolean wants(String recipe) {
        return goal != null && goal.name().equals(recipe);
    }

    public void drop(String recipe) {
        if (wants(recipe)) {
            goal = null;
            gathering = null;
            gatherAt = null;
        }
    }

    /**
     * One tick of working on the current goal: craft it, craft or place what it
     * needs, or gather the raw material. @return true while it owns the body
     */
    public boolean work(Ctx c) {
        if (goal == null) return false;
        if (--goalTimeout <= 0) {
            giveUp(c, "took too long");
            return false;
        }
        if (collectTicks > 0) {
            collectTicks--;
            if (collect(c, 6)) return true;
        }
        Crafting.Step step = Crafting.next(c, goal);
        switch (step) {
            case Crafting.Impossible im -> {
                giveUp(c, im.why());
                return false;
            }
            case Crafting.Gather g -> {
                return gather(c, g.kind());
            }
            case Crafting.PlaceTable pt -> {
                c.body.stop();
                BlockPos at = Crafting.placeBeside(c, s -> s.is(Items.CRAFTING_TABLE));
                if (at != null) {
                    ourTable = at;
                    c.brain.note("placed a crafting table");
                } else {
                    // Nowhere to put it here: wander a step and try again.
                    c.nav.moveTo(c.body, c.self().position().add(c.self().getLookAngle().scale(3)), false, true);
                }
                return true;
            }
            case Crafting.Craft cr -> {
                gathering = null;
                gatherAt = null;
                c.body.stop();
                Crafting.Recipe r = cr.recipe();
                if (r.needsTable()) {
                    BlockPos t = Crafting.tableNear(c);
                    if (t != null) c.aim.snap(c.body, Vec3.atCenterOf(t));
                }
                // A moment per craft, like clicking through the grid.
                if (++craftTimer < 6) return true;
                craftTimer = 0;
                ItemStack made = Crafting.craft(c, r);
                if (made.isEmpty()) {
                    giveUp(c, "the grid didn't make anything");
                    return false;
                }
                c.body.swing();
                if (r == goal) {
                    c.brain.note("crafted " + made.getCount() + " " + made.getHoverName().getString().toLowerCase()
                            + (goalWhy.isEmpty() ? "" : " (" + goalWhy + ")"));
                    goal = null;
                    recoverDelay = 40;
                }
                return true;
            }
        }
    }

    private void giveUp(Ctx c, String why) {
        if (goal != null) {
            failed.add(goal.name());
            c.brain.note("can't make " + goal.name().replace('_', ' ') + ": " + why);
        }
        goal = null;
        gathering = null;
        gatherAt = null;
        hobby = null;
        failCooldown = 200;
    }

    // --- hobbies ------------------------------------------------------------------------------

    /**
     * Roaming with nothing to do: chop a tree or mine some stone, like a player
     * stocking up. @return true if a hobby started
     */
    public boolean startHobby(Ctx c) {
        if (!enabled(c) || hobby != null || goal != null || failCooldown > 0) return false;
        var b = c.body;
        if (c.self().getInventory().getFreeSlot() < 0) return false;
        int logs = Crafting.count(b, Crafting.Kind.LOG) + Crafting.count(b, Crafting.Kind.PLANKS) / 4;
        int stone = Crafting.count(b, Crafting.Kind.COBBLE);
        boolean pick = b.has(s -> s.is(net.minecraft.tags.ItemTags.PICKAXES));
        boolean chop = logs < 24 && !failed.contains("hobby_log");
        boolean mine = pick && stone < 48 && !failed.contains("hobby_stone");
        if (chop && mine) {
            if (c.chance(0.5f)) chop = false;
            else mine = false;
        }
        if (chop) {
            hobby = Crafting.Kind.LOG;
            hobbyTarget = Math.min(32, logs + 6 + c.self().getRandom().nextInt(6));
        } else if (mine) {
            hobby = Crafting.Kind.COBBLE;
            hobbyTarget = Math.min(64, stone + 10 + c.self().getRandom().nextInt(10));
        } else {
            return false;
        }
        hobbyTicks = 0;
        c.brain.note(hobby == Crafting.Kind.LOG ? "chopping some wood" : "mining some stone");
        return true;
    }

    public void stopHobby(Ctx c) {
        if (hobby == null) return;
        hobby = null;
        gathering = null;
        gatherAt = null;
        if (c != null) c.build.stopMining(c.self());
    }

    public boolean hobby() {
        return hobby != null;
    }

    private boolean doHobby(Ctx c) {
        int have = hobby == Crafting.Kind.LOG ? Crafting.count(c.body, Crafting.Kind.LOG) : Crafting.count(c.body, Crafting.Kind.COBBLE);
        if (have >= hobbyTarget || ++hobbyTicks > 20 * 150 || !roam) {
            if (collectTicks > 0 && collect(c, 6)) {
                collectTicks--;
                return true;
            }
            c.brain.note(hobby == Crafting.Kind.LOG ? "done chopping" : "done mining");
            hobby = null;
            gathering = null;
            gatherAt = null;
            thinkTimer = 1;           // maybe craft something with it now
            return false;
        }
        Crafting.Kind k = hobby;
        boolean busy = gather(c, k);
        if (hobby == null) failed.add(k == Crafting.Kind.LOG ? "hobby_log" : "hobby_stone");
        return busy;
    }

    // --- what to make -----------------------------------------------------------------------

    /** Resupply: what a player would craft after running out. */
    private boolean chooseGoal(Ctx c) {
        if (failCooldown > 0) return false;
        var b = c.body;
        int iron = Crafting.count(b, Crafting.Kind.IRON) + 9 * Crafting.count(b, Crafting.Kind.IRON_BLOCK);
        int gold = Crafting.count(b, Crafting.Kind.GOLD) + 9 * Crafting.count(b, Crafting.Kind.GOLD_BLOCK);
        boolean wood = b.has(s -> s.is(net.minecraft.tags.ItemTags.LOGS)) || b.has(s -> s.is(net.minecraft.tags.ItemTags.PLANKS));
        int stone = Crafting.count(b, Crafting.Kind.COBBLE);
        boolean pick = b.has(s -> s.is(net.minecraft.tags.ItemTags.PICKAXES));
        // A weapon first - from the best material we have.
        if (!b.has(Gear.MELEE)) {
            if (iron >= 2 && tryGoal("iron_sword", "no weapon")) return true;
            if ((stone >= 2 || pick) && tryGoal("stone_sword", "no weapon")) return true;
            if (tryGoal("wooden_sword", "no weapon")) return true;
        }
        // Tools: a pickaxe opens up stone (and digging through walls), an axe chops faster.
        if (!pick) {
            if (iron >= 3 && tryGoal("iron_pickaxe", "no pickaxe")) return true;
            if (stone >= 3 && tryGoal("stone_pickaxe", "no pickaxe")) return true;
            if (!b.has(Gear.MELEE) || wood) {
                if (tryGoal("wooden_pickaxe", "no pickaxe")) return true;
            }
        } else if (!b.has(Gear.MELEE) || b.has(s -> s.is(Items.WOODEN_SWORD))) {
            // Upgrade a wooden sword once stone is around.
            if (stone >= 2 && !b.has(s -> s.is(Items.STONE_SWORD)) && !b.has(s -> s.is(Items.IRON_SWORD))
                    && tryGoal("stone_sword", "upgrading")) return true;
        }
        if (c.has(Style.USE_SHIELD) && !b.has(Gear.SHIELD) && iron >= 1 && wood && tryGoal("shield", "lost the shield")) return true;
        if (c.has(Style.GAPPLE) && !b.has(Gear.GAPPLE) && gold >= 8 && b.has(Items.APPLE) && tryGoal("golden_apple", "out of gapples")) return true;
        if ((b.has(Gear.BOW) || b.has(Gear.CROSSBOW)) && !b.has(Gear.ARROW) && b.has(Items.FLINT) && b.has(Items.FEATHER)
                && tryGoal("arrows", "out of arrows")) return true;
        if (c.has(Style.WATER_CLUTCH) && !b.has(Gear.WATER_BUCKET) && !b.has(Gear.EMPTY_BUCKET) && iron >= 3 && tryGoal("bucket", "no bucket")) return true;
        if (c.self().getFoodData().getFoodLevel() < 16 && !b.has(Gear.FOOD) && Crafting.count(b, Crafting.Kind.WHEAT) >= 3
                && tryGoal("bread", "hungry")) return true;
        if (c.has(Style.PLACE_BLOCKS) && !b.has(Nav.BUILDING_BLOCK) && b.has(s -> s.is(net.minecraft.tags.ItemTags.LOGS))
                && tryGoal("planks", "building blocks")) return true;
        return false;
    }

    private boolean tryGoal(String name, String why) {
        if (failed.contains(name)) return false;
        want(name, why);
        return goal != null;
    }

    // --- gathering -----------------------------------------------------------------------------

    private static boolean isSource(Crafting.Kind kind, BlockState s) {
        return switch (kind) {
            case LOG -> s.is(BlockTags.LOGS);
            case COBBLE, STONE_BLOCK -> s.is(Blocks.STONE) || s.is(Blocks.COBBLESTONE) || s.is(Blocks.DEEPSLATE)
                    || s.is(Blocks.COBBLED_DEEPSLATE) || s.is(Blocks.BLACKSTONE);
            default -> false;
        };
    }

    /**
     * Gather one block of a raw material: find the nearest exposed one, walk to
     * it, break it with the right tool, pick up the drop.
     */
    private boolean gather(Ctx c, Crafting.Kind kind) {
        if (!roam && goal != null && !goal.name().equals("boat")) {
            giveUp(c, "holding position");
            return false;
        }
        if ((kind == Crafting.Kind.COBBLE || kind == Crafting.Kind.STONE_BLOCK) && !c.body.has(s -> s.is(net.minecraft.tags.ItemTags.PICKAXES))) {
            // Stone needs a pickaxe: make one first, then come back to this.
            Crafting.Recipe after = goal;
            if (!failed.contains("wooden_pickaxe") && (goal == null || !goal.name().equals("wooden_pickaxe"))) {
                goal = Crafting.get("wooden_pickaxe");
                goalWhy = "to mine stone for " + (after == null ? "tools" : after.name().replace('_', ' '));
                return work(c);
            }
            giveUp(c, "no pickaxe for stone");
            return false;
        }
        if (gathering != kind) {
            gathering = kind;
            gatherAt = null;
            scanCursor = 0;
        }
        var lvl = c.level();
        if (gatherAt != null && !isSource(kind, lvl.getBlockState(gatherAt))) {
            // Broke it: the next log up the trunk first, the way you chop a tree.
            BlockPos up = gatherAt.above();
            collectTicks = 30;
            gatherAt = isSource(kind, lvl.getBlockState(up)) && !unreachable.contains(up) ? up : null;
            scanCursor = 0;
            if (gatherAt == null) return collect(c, 6);
        }
        if (gatherAt == null) {
            gatherAt = scan(c, kind);
            gatherTicks = 0;
            if (gatherAt == null) {
                if (scanCursor >= OFFSETS.length) {
                    giveUp(c, "no " + (kind == Crafting.Kind.LOG ? "trees" : "stone") + " nearby");
                    return false;
                }
                c.body.stop();
                return true;          // still scanning
            }
            c.brain.note(kind == Crafting.Kind.LOG ? "going for wood" : "going for stone");
        }
        if (++gatherTicks > 300) {
            unreachable.add(gatherAt);
            gatherAt = null;
            return true;
        }
        Vec3 centre = Vec3.atCenterOf(gatherAt);
        Vec3 eye = c.self().getEyePosition();
        if (eye.distanceTo(centre) <= 4.2 && visible(c, gatherAt)) {
            c.body.stop();
            c.build.mine(c.body, gatherAt);
            return true;
        }
        c.nav.moveTo(c.body, centre, false, true);
        return true;
    }

    /** First block face between our eye and the block is that block. */
    private static boolean visible(Ctx c, BlockPos pos) {
        BlockHitResult hit = c.level().clip(new ClipContext(c.self().getEyePosition(), Vec3.atCenterOf(pos),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, c.self()));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(pos);
    }

    /** Offsets around the bot, nearest first - scanned a slice per tick so a search never stalls the server. */
    private static final int[][] OFFSETS;

    static {
        java.util.List<int[]> l = new java.util.ArrayList<>();
        for (int x = -RADIUS; x <= RADIUS; x++)
            for (int z = -RADIUS; z <= RADIUS; z++)
                for (int y = -4; y <= 8; y++) l.add(new int[]{x, y, z});
        l.sort((a, b) -> Integer.compare(a[0] * a[0] + a[2] * a[2] + a[1] * a[1] * 2, b[0] * b[0] + b[2] * b[2] + b[1] * b[1] * 2));
        OFFSETS = l.toArray(new int[0][]);
    }

    private BlockPos scan(Ctx c, Crafting.Kind kind) {
        var lvl = c.level();
        BlockPos o = c.self().blockPosition();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int end = Math.min(OFFSETS.length, scanCursor + 2500);
        for (; scanCursor < end; scanCursor++) {
            int[] d = OFFSETS[scanCursor];
            m.set(o.getX() + d[0], o.getY() + d[1], o.getZ() + d[2]);
            if (!lvl.isLoaded(m) || !isSource(kind, lvl.getBlockState(m))) continue;
            BlockPos at = m.immutable();
            if (unreachable.contains(at) || !exposed(c, at) || Dig.breakTicks(c, at) < 0 && kind != Crafting.Kind.LOG) continue;
            if (!lvl.mayInteract(c.self(), at)) continue;
            scanCursor++;
            return at;
        }
        return null;
    }

    private static boolean exposed(Ctx c, BlockPos pos) {
        for (var d : net.minecraft.core.Direction.values()) {
            if (Nav.passable(c.level(), pos.relative(d))) return true;
        }
        return false;
    }

    /** Walk over the drops nearby. @return true while there is something to pick up */
    private boolean collect(Ctx c, double radius) {
        ItemEntity best = null;
        double bd = Double.MAX_VALUE;
        for (ItemEntity e : c.level().getEntitiesOfClass(ItemEntity.class, c.self().getBoundingBox().inflate(radius, 3, radius))) {
            if (!e.isAlive() || e.hasPickUpDelay() && e.tickCount > 60) continue;
            double d = e.distanceToSqr(c.self());
            if (d < bd) {
                bd = d;
                best = e;
            }
        }
        if (best == null) {
            collectTicks = 0;
            return false;
        }
        c.nav.moveTo(c.body, best.position(), false, true);
        return true;
    }

    // --- picking things up -----------------------------------------------------------------------

    private boolean findPickup(Ctx c) {
        if (c.self().getInventory().getFreeSlot() < 0) return false;
        ItemEntity best = null;
        double bd = Double.MAX_VALUE;
        double r = roam ? 10 : 3;
        for (ItemEntity e : c.level().getEntitiesOfClass(ItemEntity.class, c.self().getBoundingBox().inflate(r, 3, r))) {
            if (!e.isAlive() || e.hasPickUpDelay() || skipItems.contains(e.getId()) || !useful(e.getItem())) continue;
            // A teammate tossed it to someone: not ours.
            java.util.UUID gift = org.altarsmp.pbx.ai.team.Teamwork.giftFor(e);
            if (gift != null && !gift.equals(c.self().getUUID())) continue;
            if (gift == null && e.getOwner() instanceof org.altarsmp.pbx.core.BotPlayer ob && ob != c.self() && e.distanceToSqr(c.self()) > 4) continue;
            double d = e.distanceToSqr(c.self());
            if (d < bd && c.self().hasLineOfSight(e)) {
                bd = d;
                best = e;
            }
        }
        pickup = best;
        pickupTicks = 0;
        return best != null;
    }

    /** Players grab loot, not junk. */
    private static boolean useful(ItemStack s) {
        return !(s.is(Items.ROTTEN_FLESH) || s.is(Items.POISONOUS_POTATO) || s.is(Items.SPIDER_EYE) || s.is(Items.WHEAT_SEEDS)
                || s.is(Items.BONE));
    }

    private boolean doPickup(Ctx c) {
        if (pickup == null) return false;
        if (!pickup.isAlive() || ++pickupTicks > 120) {
            if (pickup.isAlive()) skipItems.add(pickup.getId());
            pickup = null;
            return false;
        }
        c.nav.moveTo(c.body, pickup.position(), false, true);
        return true;
    }

    // --- armour ----------------------------------------------------------------------------

    private static double armorValue(ItemStack s, EquipmentSlot slot) {
        if (s.isEmpty()) return 0;
        var m = s.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        double v = m.compute(Attributes.ARMOR, 0, slot) + m.compute(Attributes.ARMOR_TOUGHNESS, 0, slot) * 0.5;
        if (s.isDamageableItem() && s.getMaxDamage() > 0) {
            double left = 1.0 - s.getDamageValue() / (double) s.getMaxDamage();
            // About to break: worth much less than a fresh lower tier piece.
            v *= left < 0.08 ? 0.3 : left < 0.2 ? 0.8 : 1.0;
            v -= 0.001 * s.getDamageValue();
        }
        return v;
    }

    private int urgentTimer;

    /**
     * In a fight: a piece just broke or is about to - swap in a spare straight away, like a player
     * hotkeying a new chestplate mid-fight. Cheap check every second; only acts on a missing or
     * nearly broken piece. @return true if it changed armour this tick
     */
    public boolean urgentArmor(Ctx c) {
        if (--urgentTimer > 0) return false;
        urgentTimer = 20;
        var b = c.body;
        boolean need = false;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack cur = b.armor(slot);
            if (Gear.ELYTRA.test(cur)) continue;
            if (cur.isEmpty() || (cur.isDamageableItem() && cur.getMaxDamage() > 0
                    && cur.getMaxDamage() - cur.getDamageValue() < cur.getMaxDamage() * 0.08)) need = true;
        }
        if (!need) return false;
        String before = c.brain.activity();
        wearBest(c);
        return !before.equals(c.brain.activity());
    }

    /** Puts on any better armour from the inventory (loot from a kill, say). */
    private void wearBest(Ctx c) {
        var b = c.body;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack cur = b.armor(slot);
            if (Gear.ELYTRA.test(cur)) continue;                  // the elytra kit wears that on purpose
            if (net.minecraft.world.item.enchantment.EnchantmentHelper.has(cur,
                    net.minecraft.world.item.enchantment.EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE)) continue;
            double have = armorValue(cur, slot);
            int bestSlot = -1;
            double best = have + 0.01;
            for (int i = 0; i < 36; i++) {
                ItemStack s = b.inv().getItem(i);
                var eq = s.get(DataComponents.EQUIPPABLE);
                if (eq == null || eq.slot() != slot || Gear.ELYTRA.test(s)) continue;
                double v = armorValue(s, slot);
                if (v > best) {
                    best = v;
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) continue;
            ItemStack wear = b.inv().getItem(bestSlot);
            b.inv().setItem(bestSlot, cur.copy());
            b.wear(slot, wear);
            c.brain.note("put on " + wear.getHoverName().getString().toLowerCase());
            return;      // one piece at a time, like a person in their inventory
        }
    }

    // --- cooking ------------------------------------------------------------------------------

    private static final Predicate<ItemStack> RAW = s -> s.is(Items.BEEF) || s.is(Items.PORKCHOP) || s.is(Items.CHICKEN)
            || s.is(Items.MUTTON) || s.is(Items.RABBIT) || s.is(Items.COD) || s.is(Items.SALMON) || s.is(Items.POTATO)
            || s.is(Items.RAW_IRON) || s.is(Items.RAW_GOLD);

    private boolean startSmelt(Ctx c) {
        var b = c.body;
        if (!b.has(RAW)) return false;
        var fuel = c.level().fuelValues();
        if (!b.has(s -> fuel.isFuel(s) && !s.is(Items.LAVA_BUCKET) && !Gear.MELEE.test(s) && !s.is(Items.BOW) && !s.is(Items.CROSSBOW))) return false;
        BlockPos f = furnaceNear(c);
        if (f == null) {
            if (b.has(Items.FURNACE)) {
                f = Crafting.placeBeside(c, s -> s.is(Items.FURNACE));
                if (f == null) return false;
                ourFurnace = f;
            } else {
                if (Crafting.count(b, Crafting.Kind.STONE_BLOCK) >= 8 && !failed.contains("furnace")) {
                    want("furnace", "to cook");
                    return work(c);
                }
                return false;
            }
        }
        smeltAt = f;
        smeltTicks = 0;
        c.brain.note("cooking");
        return true;
    }

    private BlockPos furnaceNear(Ctx c) {
        BlockPos at = c.self().blockPosition();
        for (BlockPos pos : BlockPos.betweenClosed(at.offset(-4, -2, -4), at.offset(4, 3, 4))) {
            BlockState s = c.level().getBlockState(pos);
            if (s.is(Blocks.FURNACE)) return pos.immutable();
        }
        return null;
    }

    /** Load the furnace, wait by it, take the result - the whole batch is capped at 8 items. */
    private boolean smelt(Ctx c) {
        if (!(c.level().getBlockEntity(smeltAt) instanceof AbstractFurnaceBlockEntity f)
                || ++smeltTicks > 20 * 100 || c.self().position().distanceTo(Vec3.atCenterOf(smeltAt)) > 8) {
            smeltAt = null;
            return false;
        }
        Vec3 centre = Vec3.atCenterOf(smeltAt);
        if (c.self().getEyePosition().distanceTo(centre) > 4) {
            c.nav.moveTo(c.body, centre, false, true);
            return true;
        }
        c.body.stop();
        if (smeltTicks % 20 == 0) c.aim.snap(c.body, centre);
        var b = c.body;
        ItemStack in = f.getItem(0), fuelSlot = f.getItem(1), out = f.getItem(2);
        // Take what is done.
        if (!out.isEmpty() && (in.isEmpty() || out.getCount() >= 8)) {
            ItemStack got = out.copy();
            f.setItem(2, ItemStack.EMPTY);
            if (!b.inv().add(got) && !got.isEmpty()) c.self().drop(got, false);
            c.body.swing();
            if (in.isEmpty()) {
                c.brain.note("cooked " + got.getHoverName().getString().toLowerCase());
                smeltAt = null;
                recoverDelay = 20;
            }
            return true;
        }
        if (in.isEmpty() && out.isEmpty()) {
            int slot = b.anywhere(RAW);
            if (slot < 0) {
                smeltAt = null;
                return false;
            }
            ItemStack raw = b.inv().getItem(slot);
            f.setItem(0, raw.split(Math.min(8, raw.getCount())));
            c.body.swing();
        }
        if (fuelSlot.isEmpty() && !f.getItem(0).isEmpty()) {
            var fuel = c.level().fuelValues();
            int slot = b.anywhere(s -> fuel.isFuel(s) && !s.is(Items.LAVA_BUCKET) && !Gear.MELEE.test(s) && !s.is(Items.BOW)
                    && !s.is(Items.CROSSBOW) && !Gear.SHIELD.test(s));
            if (slot >= 0) {
                ItemStack fs = b.inv().getItem(slot);
                int per = Math.max(1, fuel.burnDuration(fs) / 200);
                int need = (int) Math.ceil(f.getItem(0).getCount() / (double) per);
                f.setItem(1, fs.split(Math.max(1, Math.min(need, fs.getCount()))));
            }
        }
        return true;
    }

    // --- tidy up -----------------------------------------------------------------------------------

    /** Take back a table or furnace we put down, as players do (a pickaxe for the furnace). */
    private boolean recover(Ctx c) {
        if (recoverDelay > 0) {
            recoverDelay--;
            return false;
        }
        for (BlockPos[] ref : new BlockPos[][]{{ourTable}, {ourFurnace}}) {
            BlockPos at = ref[0];
            if (at == null) continue;
            BlockState s = c.level().getBlockState(at);
            boolean table = at.equals(ourTable);
            if (!(table ? s.is(Blocks.CRAFTING_TABLE) : s.is(Blocks.FURNACE))
                    || c.self().position().distanceTo(Vec3.atCenterOf(at)) > 12
                    || (!table && !c.body.has(s2 -> s2.is(net.minecraft.tags.ItemTags.PICKAXES)))) {
                if (table) ourTable = null;
                else ourFurnace = null;
                continue;
            }
            if (!table && c.level().getBlockEntity(at) instanceof AbstractFurnaceBlockEntity f
                    && (!f.getItem(0).isEmpty() || !f.getItem(2).isEmpty())) continue;
            gatherAt = null;
            gathering = null;
            goal = null;
            // Mine it and grab the drop.
            if (c.self().getEyePosition().distanceTo(Vec3.atCenterOf(at)) > 4.2) {
                c.nav.moveTo(c.body, Vec3.atCenterOf(at), false, true);
                thinkTimer = 1;
                return true;
            }
            c.body.stop();
            if (c.build.mine(c.body, at)) {
                if (table) ourTable = null;
                else ourFurnace = null;
                collectTicks = 30;
            }
            thinkTimer = 1;
            return true;
        }
        return false;
    }

    public String describe() {
        if (goal != null) return "crafting " + goal.name().replace('_', ' ');
        if (hobby != null) return hobby == Crafting.Kind.LOG ? "chopping wood" : "mining stone";
        if (smeltAt != null) return "cooking";
        if (pickup != null) return "picking up loot";
        return "";
    }
}
