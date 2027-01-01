package dev.zombieworld.blocks;

import dev.zombieworld.ZombieWorld;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, ZombieWorld.ID);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, ZombieWorld.ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, ZombieWorld.ID);

    public static final RegistryObject<Block> AIRDROP_CRATE = BLOCKS.register("airdrop_crate",
            () -> new AirdropCrateBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GREEN)
                    .sound(SoundType.METAL)
                    .strength(4.0f, 3600000.0f)
                    .lightLevel(state -> state.getValue(AirdropCrateBlock.LOCKED) ? 7 : 10)));

    public static final RegistryObject<Item> AIRDROP_CRATE_ITEM = ITEMS.register("airdrop_crate",
            () -> new BlockItem(AIRDROP_CRATE.get(), new Item.Properties()));

    public static final RegistryObject<BlockEntityType<AirdropCrateBlockEntity>> AIRDROP_CRATE_BE =
            BLOCK_ENTITIES.register("airdrop_crate",
                    () -> BlockEntityType.Builder.of(AirdropCrateBlockEntity::new, AIRDROP_CRATE.get()).build(null));

    public static final RegistryObject<Block> CONVOY_CRATE = BLOCKS.register("convoy_crate",
            () -> new EventCrateBlock(EventCrateBlock.Kind.CONVOY, BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY)
                    .sound(SoundType.METAL)
                    .strength(3.5f, 3600000.0f)
                    .lightLevel(state -> 6)));

    public static final RegistryObject<Item> CONVOY_CRATE_ITEM = ITEMS.register("convoy_crate",
            () -> new BlockItem(CONVOY_CRATE.get(), new Item.Properties()));

    public static final RegistryObject<BlockEntityType<EventCrateBlockEntity>> CONVOY_CRATE_BE =
            BLOCK_ENTITIES.register("convoy_crate",
                    () -> BlockEntityType.Builder.of(EventCrateBlockEntity::convoy, CONVOY_CRATE.get()).build(null));

    public static final RegistryObject<Block> MEDICAL_CRATE = BLOCKS.register("medical_crate",
            () -> new EventCrateBlock(EventCrateBlock.Kind.MEDICAL, BlockBehaviour.Properties.of()
                    .mapColor(MapColor.SNOW)
                    .sound(SoundType.METAL)
                    .strength(3.0f, 3600000.0f)
                    .lightLevel(state -> 7)));

    public static final RegistryObject<Item> MEDICAL_CRATE_ITEM = ITEMS.register("medical_crate",
            () -> new BlockItem(MEDICAL_CRATE.get(), new Item.Properties()));

    public static final RegistryObject<BlockEntityType<EventCrateBlockEntity>> MEDICAL_CRATE_BE =
            BLOCK_ENTITIES.register("medical_crate",
                    () -> BlockEntityType.Builder.of(EventCrateBlockEntity::medical, MEDICAL_CRATE.get()).build(null));

    public static final RegistryObject<Block> SIREN_BOX = BLOCKS.register("siren_box",
            () -> new SirenBoxBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_RED)
                    .sound(SoundType.METAL)
                    .strength(4.0f, 3600000.0f)
                    .lightLevel(state -> state.getValue(SirenBoxBlock.ACTIVE) ? 14 : 2)));

    public static final RegistryObject<Item> SIREN_BOX_ITEM = ITEMS.register("siren_box",
            () -> new BlockItem(SIREN_BOX.get(), new Item.Properties()));

    public static final RegistryObject<Block> VAULT_CRATE = BLOCKS.register("vault_crate",
            () -> new VaultCrateBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY)
                    .sound(SoundType.METAL)
                    .strength(5.0f, 3600000.0f)
                    .pushReaction(PushReaction.BLOCK)));

    public static final RegistryObject<Item> VAULT_CRATE_ITEM = ITEMS.register("vault_crate",
            () -> new BlockItem(VAULT_CRATE.get(), new Item.Properties()));

    public static final RegistryObject<BlockEntityType<VaultCrateBlockEntity>> VAULT_CRATE_BE =
            BLOCK_ENTITIES.register("vault_crate",
                    () -> BlockEntityType.Builder.of(VaultCrateBlockEntity::new, VAULT_CRATE.get()).build(null));

    public static final RegistryObject<Block> RADIO_TOWER = BLOCKS.register("radio_tower",
            () -> new RadioTowerBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_GRAY)
                    .sound(SoundType.METAL).strength(5.0f, 3600000.0f).pushReaction(PushReaction.BLOCK)
                    .lightLevel(state -> state.getValue(RadioTowerBlock.ACTIVE) ? 10 : 0)));
    public static final RegistryObject<Item> RADIO_TOWER_ITEM = ITEMS.register("radio_tower",
            () -> new RadioTowerBlock.TowerItem(RADIO_TOWER.get(), new Item.Properties()));

    public static final RegistryObject<Block> GROUP_TERMINAL = BLOCKS.register("group_terminal",
            () -> new GroupTerminalBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_GRAY)
                    .sound(SoundType.METAL).strength(4.0F, 12.0F)
                    .pushReaction(PushReaction.BLOCK).lightLevel(state -> 4)));
    public static final RegistryObject<Item> GROUP_TERMINAL_ITEM = ITEMS.register("group_terminal",
            () -> new BlockItem(GROUP_TERMINAL.get(), new Item.Properties()));

    public static void addToCreative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(AIRDROP_CRATE_ITEM.get());
            event.accept(CONVOY_CRATE_ITEM.get());
            event.accept(MEDICAL_CRATE_ITEM.get());
            event.accept(SIREN_BOX_ITEM.get());
        }
    }

    private ModBlocks() {}
}
