package dev.zombieworld;

import dev.zombieworld.blocks.ModBlocks;
import dev.zombieworld.items.ModItems;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

final class ModCreativeTab {
    static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ZombieWorld.ID);

    static final RegistryObject<CreativeModeTab> ZOMBIE_WORLD = TABS.register("main",
            () -> CreativeModeTab.builder()
                    .title(Component.literal("Zombie World"))
                    .icon(() -> new ItemStack(ModItems.PDA.get()))
                    .displayItems((params, out) -> {
                        for (var coin : CurrencyItems.RUBLES) {
                            out.accept(coin.get());
                        }
                        out.accept(ModItems.WALLET.get());
                        out.accept(ModItems.PDA.get());
                        out.accept(ModItems.AIRSTRIKE_BEACON.get());
                        out.accept(ModItems.SPEC_RESET_TOKEN.get());
                        out.accept(ModItems.EVAC_FLARE_OVERWORLD.get());
                        out.accept(ModItems.EVAC_FLARE_CITY.get());
                        out.accept(ModItems.FLARE_GREEN.get());
                        out.accept(ModItems.FLARE_RED.get());
                        out.accept(ModItems.KEYCARD_GREEN.get());
                        out.accept(ModItems.KEYCARD_BLUE.get());
                        out.accept(ModItems.KEYCARD_RED.get());
                        out.accept(ModBlocks.AIRDROP_CRATE_ITEM.get());
                        out.accept(ModBlocks.CONVOY_CRATE_ITEM.get());
                        out.accept(ModBlocks.MEDICAL_CRATE_ITEM.get());
                        out.accept(ModBlocks.SIREN_BOX_ITEM.get());
                        out.accept(ModBlocks.VAULT_CRATE_ITEM.get());
                        out.accept(ModBlocks.RADIO_TOWER_ITEM.get());
                        out.accept(ModBlocks.GROUP_TERMINAL_ITEM.get());
                        out.accept(ModItems.HAND_DRILL.get());
                        out.accept(ModItems.GROUP_DOGTAG.get());
                    })
                    .build());

    private ModCreativeTab() {}
}
