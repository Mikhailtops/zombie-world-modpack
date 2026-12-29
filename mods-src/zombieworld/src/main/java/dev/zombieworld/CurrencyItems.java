package dev.zombieworld;

import java.util.List;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

final class CurrencyItems {
    static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ZombieWorld.ID);
    private static final List<RegistryObject<Item>> RUBLES = List.of(coin(1), coin(5), coin(10), coin(50), coin(100), coin(500));

    private CurrencyItems() {}

    private static RegistryObject<Item> coin(int rubles) {
        return ITEMS.register("ruble_" + rubles, () -> new Item(new Item.Properties()));
    }

    static void addToIngredients(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.INGREDIENTS) {
            for (RegistryObject<Item> coin : RUBLES) {
                event.accept(coin.get());
            }
        }
    }
}
