package dev.zombieworld.items;

import dev.zombieworld.ZombieWorld;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, ZombieWorld.ID);

    public static final RegistryObject<Item> FLARE_GREEN = ITEMS.register("flare_green",
            () -> new FlareItem(FlareItem.Kind.GREEN, new Item.Properties().stacksTo(4)));

    public static final RegistryObject<Item> FLARE_RED = ITEMS.register("flare_red",
            () -> new FlareItem(FlareItem.Kind.RED, new Item.Properties().stacksTo(8)));

    public static final RegistryObject<Item> WALLET = ITEMS.register("wallet",
            () -> new WalletItem(new Item.Properties().stacksTo(1)));

    public static final RegistryObject<Item> PDA = ITEMS.register("pda",
            () -> new PdaItem(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> AIRSTRIKE_BEACON = ITEMS.register("airstrike_beacon",
            () -> new AirstrikeBeaconItem(new Item.Properties().stacksTo(8)));
    public static final RegistryObject<Item> SPEC_RESET_TOKEN = ITEMS.register("spec_reset_token",
            () -> new SpecResetTokenItem(new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> EVAC_FLARE_OVERWORLD = ITEMS.register("evac_flare_overworld",
            () -> new EvacFlareItem(EvacFlareItem.Target.OVERWORLD, new Item.Properties().stacksTo(4)));
    public static final RegistryObject<Item> EVAC_FLARE_CITY = ITEMS.register("evac_flare_city",
            () -> new EvacFlareItem(EvacFlareItem.Target.CITY, new Item.Properties().stacksTo(4)));

    public static final RegistryObject<Item> KEYCARD_GREEN = ITEMS.register("keycard_green",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> KEYCARD_BLUE = ITEMS.register("keycard_blue",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> KEYCARD_RED = ITEMS.register("keycard_red",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> GROUP_DOGTAG = ITEMS.register("group_dogtag", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> HAND_DRILL = ITEMS.register("hand_drill",
            () -> new HandDrillItem(new Item.Properties().durability(480)));

    public static void addToCreative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(FLARE_GREEN.get());
            event.accept(FLARE_RED.get());
            event.accept(WALLET.get());
            event.accept(PDA.get());
        }
    }

    private ModItems() {}
}
