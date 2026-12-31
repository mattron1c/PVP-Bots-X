package org.altarsmp.pbx.item;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import org.altarsmp.pbx.PbxMod;

import java.util.function.Function;

/** The mod's two items and their creative tab. */
public final class PbxItems {
    private PbxItems() {
    }

    public static final Item BATON = item("commander_baton", p -> new CommanderBatonItem(p.stacksTo(1).rarity(Rarity.EPIC)));
    public static final Item TOTEM = item("bot_summoner", p -> new BotSummonerItem(p.stacksTo(16).rarity(Rarity.RARE)));

    private static Item item(String name, Function<Item.Properties, Item> make) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(PbxMod.ID, name));
        return Registry.register(BuiltInRegistries.ITEM, key, make.apply(new Item.Properties().setId(key)));
    }

    public static void init() {
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, Identifier.fromNamespaceAndPath(PbxMod.ID, "pbx"),
                net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab.builder().title(Component.literal("PVPBOTSX"))
                        .icon(() -> new ItemStack(BATON))
                        .displayItems((params, out) -> {
                            out.accept(BATON);
                            out.accept(TOTEM);
                        }).build());
    }
}
