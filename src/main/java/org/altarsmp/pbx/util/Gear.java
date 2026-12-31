package org.altarsmp.pbx.util;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;

import java.util.function.Predicate;

/** Item predicates and small gear queries shared by every combat module. */
public final class Gear {
    private Gear() {
    }

    public static final Predicate<ItemStack> SWORD = s -> s.is(ItemTags.SWORDS);
    public static final Predicate<ItemStack> AXE = s -> s.is(ItemTags.AXES);
    public static final Predicate<ItemStack> SPEAR = s -> s.is(ItemTags.SPEARS);
    public static final Predicate<ItemStack> MACE = s -> s.is(Items.MACE);
    public static final Predicate<ItemStack> TRIDENT = s -> s.is(Items.TRIDENT);
    public static final Predicate<ItemStack> BOW = s -> s.is(Items.BOW);
    public static final Predicate<ItemStack> CROSSBOW = s -> s.is(Items.CROSSBOW);
    public static final Predicate<ItemStack> SHIELD = s -> s.is(Items.SHIELD);
    public static final Predicate<ItemStack> TOTEM = s -> s.is(Items.TOTEM_OF_UNDYING);
    public static final Predicate<ItemStack> GAPPLE = s -> s.is(Items.GOLDEN_APPLE) || s.is(Items.ENCHANTED_GOLDEN_APPLE);
    public static final Predicate<ItemStack> PEARL = s -> s.is(Items.ENDER_PEARL);
    public static final Predicate<ItemStack> WIND_CHARGE = s -> s.is(Items.WIND_CHARGE);
    public static final Predicate<ItemStack> COBWEB = s -> s.is(Items.COBWEB);
    public static final Predicate<ItemStack> WATER_BUCKET = s -> s.is(Items.WATER_BUCKET);
    public static final Predicate<ItemStack> EMPTY_BUCKET = s -> s.is(Items.BUCKET);
    public static final Predicate<ItemStack> LAVA_BUCKET = s -> s.is(Items.LAVA_BUCKET);
    public static final Predicate<ItemStack> OBSIDIAN = s -> s.is(Items.OBSIDIAN);
    public static final Predicate<ItemStack> CRYSTAL = s -> s.is(Items.END_CRYSTAL);
    public static final Predicate<ItemStack> ANCHOR = s -> s.is(Items.RESPAWN_ANCHOR);
    public static final Predicate<ItemStack> GLOWSTONE = s -> s.is(Items.GLOWSTONE);
    public static final Predicate<ItemStack> ROCKET = s -> s.is(Items.FIREWORK_ROCKET);
    public static final Predicate<ItemStack> ELYTRA = s -> s.is(Items.ELYTRA);
    public static final Predicate<ItemStack> ARROW = s -> s.is(ItemTags.ARROWS);
    public static final Predicate<ItemStack> CHESTPLATE = s -> s.is(ItemTags.CHEST_ARMOR);
    public static final Predicate<ItemStack> FOOD = s -> s.has(DataComponents.FOOD) && !GAPPLE.test(s)
            && !s.is(Items.CHORUS_FRUIT) && !s.is(Items.ROTTEN_FLESH) && !s.is(Items.SPIDER_EYE)
            && !s.is(Items.PUFFERFISH) && !s.is(Items.POISONOUS_POTATO) && !s.is(Items.SUSPICIOUS_STEW);
    public static final Predicate<ItemStack> SHEARS = s -> s.is(Items.SHEARS);
    /** Pressure plates and buttons - no collision, so they fit inside a player's feet block (head-webbing). */
    public static final Predicate<ItemStack> PLATE = s -> s.getItem() instanceof net.minecraft.world.item.BlockItem bi
            && (bi.getBlock() instanceof net.minecraft.world.level.block.BasePressurePlateBlock
            || bi.getBlock() instanceof net.minecraft.world.level.block.ButtonBlock);

    /** Blast Protection cuts the launch of our own wind charges by 15% a level: with much of it, going up is a waste. */
    public static boolean launchesWell(LivingEntity e) {
        return e.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.EXPLOSION_KNOCKBACK_RESISTANCE) < 0.4;
    }

    /** Attack damage a player gets from holding this item (base 1 + the item's modifiers). */
    public static double attackDamage(ItemStack s) {
        return s.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY)
                .compute(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE, 1.0, net.minecraft.world.entity.EquipmentSlot.MAINHAND);
    }

    public static final Predicate<ItemStack> MELEE = s -> SWORD.test(s) || AXE.test(s) || MACE.test(s) || SPEAR.test(s) || TRIDENT.test(s);

    public static boolean hasEffect(ItemStack s, Holder<MobEffect> effect) {
        PotionContents c = s.get(DataComponents.POTION_CONTENTS);
        if (c == null) return false;
        for (MobEffectInstance i : c.getAllEffects()) if (i.getEffect().equals(effect)) return true;
        return false;
    }

    public static Predicate<ItemStack> splash(Holder<MobEffect> effect) {
        return s -> (s.is(Items.SPLASH_POTION) || s.is(Items.LINGERING_POTION)) && hasEffect(s, effect);
    }

    public static Predicate<ItemStack> drink(Holder<MobEffect> effect) {
        return s -> s.is(Items.POTION) && hasEffect(s, effect);
    }

    public static final Predicate<ItemStack> SPLASH_HEAL = splash(MobEffects.INSTANT_HEALTH);
    public static final Predicate<ItemStack> DRINK_HEAL = drink(MobEffects.INSTANT_HEALTH);

    public static int level(Level world, ItemStack stack, ResourceKey<Enchantment> key) {
        try {
            Holder<Enchantment> h = world.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
            return EnchantmentHelper.getItemEnchantmentLevel(h, stack);
        } catch (Throwable t) {
            return 0;
        }
    }

    public static int density(Level w, ItemStack s) { return level(w, s, Enchantments.DENSITY); }
    public static int breach(Level w, ItemStack s) { return level(w, s, Enchantments.BREACH); }
    public static int windBurst(Level w, ItemStack s) { return level(w, s, Enchantments.WIND_BURST); }
    public static int lunge(Level w, ItemStack s) { return level(w, s, Enchantments.LUNGE); }

    /** Main-hand attack speed of an item (a bare hand or plain item is 4.0: a 5-tick cooldown). */
    public static double attackSpeed(ItemStack s) {
        return s.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY)
                .compute(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_SPEED, 4.0, net.minecraft.world.entity.EquipmentSlot.MAINHAND);
    }

    /** Crude material tier from the item id: netherite 6 ... wooden 1. */
    public static int tier(ItemStack s) {
        String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        if (id.startsWith("netherite")) return 6;
        if (id.startsWith("diamond")) return 5;
        if (id.startsWith("iron")) return 4;
        if (id.startsWith("copper")) return 3;
        if (id.startsWith("stone")) return 2;
        if (id.startsWith("golden")) return 2;
        return 1;
    }

    /** Best matching weapon by tier, searching the main inventory. Returns -1 if none. */
    public static int best(org.altarsmp.pbx.ai.Body body, Predicate<ItemStack> kind) {
        int bestSlot = -1, bestTier = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack s = body.inv().getItem(i);
            if (!s.isEmpty() && kind.test(s)) {
                int t = tier(s) * 10 + (i < 9 ? 1 : 0);
                if (t > bestTier) {
                    bestTier = t;
                    bestSlot = i;
                }
            }
        }
        return bestSlot;
    }

    public static boolean isBlocking(LivingEntity e) {
        return e.isBlocking();
    }

    public static float armor(LivingEntity e) {
        return e.getArmorValue();
    }
}
