package org.altarsmp.pbx.item;

import dev.architectury.registry.CreativeTabRegistry;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import org.altarsmp.pbx.PbxMod;

/** Items, registered through Architectury. Both are GeckoLib-animated. */
public final class PbxItems {
    private PbxItems() {
    }

    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(PbxMod.ID, Registries.ITEM);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(PbxMod.ID, Registries.CREATIVE_MODE_TAB);

    private static Item.Properties props(String name) {
        return new Item.Properties().setId(ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(PbxMod.ID, name)));
    }

    public static final RegistrySupplier<Item> BATON = ITEMS.register("commander_baton",
            () -> new CommanderBatonItem(props("commander_baton").stacksTo(1).rarity(Rarity.EPIC)));
    public static final RegistrySupplier<Item> TOTEM = ITEMS.register("bot_summoner",
            () -> new BotSummonerItem(props("bot_summoner").stacksTo(16).rarity(Rarity.RARE)));

    public static final RegistrySupplier<CreativeModeTab> TAB = TABS.register("pbx", () ->
            CreativeTabRegistry.create(b -> b.title(Component.literal("PVPBOTSX"))
                    .icon(() -> new ItemStack(BATON.get()))
                    .displayItems((params, out) -> {
                        out.accept(BATON.get());
                        out.accept(TOTEM.get());
                    })));

    public static void init() {
        ITEMS.register();
        TABS.register();
    }
}
