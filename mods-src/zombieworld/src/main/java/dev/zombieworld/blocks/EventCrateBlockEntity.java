package dev.zombieworld.blocks;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public class EventCrateBlockEntity extends RandomizableContainerBlockEntity {
    public static final int SLOTS = 27;
    private final EventCrateBlock.Kind kind;
    private boolean eventLocked;
    private NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);

    public EventCrateBlockEntity(EventCrateBlock.Kind kind, BlockPos pos, BlockState state) {
        super(typeFor(kind), pos, state);
        this.kind = kind;
    }

    public static EventCrateBlockEntity convoy(BlockPos pos, BlockState state) {
        return new EventCrateBlockEntity(EventCrateBlock.Kind.CONVOY, pos, state);
    }

    public static EventCrateBlockEntity medical(BlockPos pos, BlockState state) {
        return new EventCrateBlockEntity(EventCrateBlock.Kind.MEDICAL, pos, state);
    }

    public boolean isEventLocked() {
        return eventLocked;
    }

    public void setEventLocked(boolean locked) {
        eventLocked = locked;
        setChanged();
    }

    private static BlockEntityType<EventCrateBlockEntity> typeFor(EventCrateBlock.Kind kind) {
        return kind == EventCrateBlock.Kind.MEDICAL
                ? ModBlocks.MEDICAL_CRATE_BE.get()
                : ModBlocks.CONVOY_CRATE_BE.get();
    }

    @Override
    protected Component getDefaultName() {
        return Component.literal(kind == EventCrateBlock.Kind.MEDICAL
                ? "Медицинский кейс"
                : "Контейнер конвоя");
    }

    @Override
    protected AbstractContainerMenu createMenu(int containerId, Inventory inventory) {
        return ChestMenu.threeRows(containerId, inventory, this);
    }

    @Override
    protected NonNullList<ItemStack> getItems() {
        return items;
    }

    @Override
    protected void setItems(NonNullList<ItemStack> items) {
        this.items = items;
    }

    @Override
    public int getContainerSize() {
        return SLOTS;
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("eventLocked", eventLocked);
        if (!trySaveLootTable(tag)) {
            ContainerHelper.saveAllItems(tag, items);
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        eventLocked = tag.getBoolean("eventLocked");
        items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
        if (!tryLoadLootTable(tag)) {
            ContainerHelper.loadAllItems(tag, items);
        }
    }
}
