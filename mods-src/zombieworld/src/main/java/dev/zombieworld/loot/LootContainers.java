package dev.zombieworld.loot;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.Nameable;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;

final class LootContainers {
    record Target(BlockEntity blockEntity, Container inventory) {
        BlockPos pos() {
            return blockEntity.getBlockPos();
        }

        String customName() {
            return blockEntity instanceof Nameable named && named.getCustomName() != null
                    ? named.getCustomName().getString() : "";
        }

        ResourceLocation pendingTable() {
            String table = blockEntity.saveWithoutMetadata().getString("LootTable");
            return table.isEmpty() ? null : ResourceLocation.tryParse(table);
        }

        boolean isLootr() {
            return BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()).getNamespace().equals("lootr");
        }

        boolean isEventCrate() {
            // All Zombie World containers, including vault_crate, manage their own inventory.
            return BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()).getNamespace().equals("zombieworld");
        }
    }

    private LootContainers() {}

    static Target at(ServerLevel level, BlockPos pos) {
        if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof Container inventory) {
            return target(inventory);
        }
        return null;
    }

    static BlockPos otherChestHalf(Target target) {
        var state = target.blockEntity().getBlockState();
        return state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                ? target.pos().relative(ChestBlock.getConnectedDirection(state)) : null;
    }

    static List<List<Target>> menuInventories(AbstractContainerMenu menu, ServerLevel level) {
        var groups = new ArrayList<List<Target>>();
        var seen = Collections.newSetFromMap(new IdentityHashMap<Container, Boolean>());
        for (var slot : menu.slots) {
            if (!seen.add(slot.container)) {
                continue;
            }
            if (slot.container instanceof CompoundContainer compound) {
                Target first = target(CompoundAccess.get(CompoundAccess.FIRST, compound));
                Target second = target(CompoundAccess.get(CompoundAccess.SECOND, compound));
                if (loadedHere(first, level) && loadedHere(second, level)) {
                    groups.add(List.of(first, second));
                }
            } else {
                Target target = target(slot.container);
                if (loadedHere(target, level)) {
                    groups.add(List.of(target));
                }
            }
        }
        return groups;
    }

    private static Target target(Container inventory) {
        return inventory instanceof BlockEntity block && inventory.getContainerSize() > 0
                ? new Target(block, inventory) : null;
    }

    private static boolean loadedHere(Target target, ServerLevel level) {
        return target != null && target.blockEntity().getLevel() == level && level.hasChunkAt(target.pos())
                && level.getBlockEntity(target.pos()) == target.blockEntity();
    }

    private static final class CompoundAccess {
        // The vanilla double-container exposes contains() but has no component getters.
        private static final Field FIRST = ObfuscationReflectionHelper.findField(CompoundContainer.class, "f_18910_");
        private static final Field SECOND = ObfuscationReflectionHelper.findField(CompoundContainer.class, "f_18911_");

        private static Container get(Field field, CompoundContainer compound) {
            try {
                return (Container) field.get(compound);
            } catch (IllegalAccessException inaccessible) {
                return null;
            }
        }
    }
}
