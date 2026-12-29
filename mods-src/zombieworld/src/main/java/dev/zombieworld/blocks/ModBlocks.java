package dev.zombieworld.blocks;

import dev.zombieworld.ZombieWorld;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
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

    private ModBlocks() {}
}
