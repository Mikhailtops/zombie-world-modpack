package dev.zombieworld.blocks;

import dev.zombieworld.events.EventManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public class AirdropCrateBlockEntity extends RandomizableContainerBlockEntity {
    public static final int SLOTS = 27;
    private NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);

    public AirdropCrateBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.AIRDROP_CRATE_BE.get(), pos, state);
    }

    @Override
    protected Component getDefaultName() {
        return Component.literal("Военный аирдроп");
    }

    @Override
    protected AbstractContainerMenu createMenu(int containerId, Inventory inventory) {
        return new ChestMenu(MenuType.GENERIC_9x3, containerId, inventory, this, 3) {
            @Override
            public void clicked(int slot, int button, ClickType type, Player player) {
                var before = items.stream().map(ItemStack::copy).toList();
                super.clicked(slot, button, type, player);
                if (player instanceof ServerPlayer serverPlayer && stillValid(player)) {
                    for (int i = 0; i < before.size(); i++) {
                        ItemStack previous = before.get(i);
                        ItemStack current = items.get(i);
                        if (!previous.isEmpty() && (!ItemStack.isSameItemSameTags(previous, current)
                                || current.getCount() < previous.getCount())) {
                            EventManager.lootedAirdrop(serverPlayer, getBlockPos());
                            break;
                        }
                    }
                }
            }
        };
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
        if (!trySaveLootTable(tag)) {
            ContainerHelper.saveAllItems(tag, items);
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
        if (!tryLoadLootTable(tag)) {
            ContainerHelper.loadAllItems(tag, items);
        }
    }
}
