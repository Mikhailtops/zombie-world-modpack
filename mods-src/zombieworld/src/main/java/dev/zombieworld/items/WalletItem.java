package dev.zombieworld.items;

import java.util.List;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

public class WalletItem extends Item {
    public static final int SLOTS = 27;
    private static final int[] DENOMS = {500, 100, 50, 10, 5, 1};

    public WalletItem(Properties properties) {
        super(properties);
    }

    public static int valueOf(ItemStack stack) {
        if (stack.isEmpty()) {
            return 0;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!"zombieworld".equals(id.getNamespace())) {
            return 0;
        }
        return switch (id.getPath()) {
            case "ruble_1" -> 1;
            case "ruble_5" -> 5;
            case "ruble_10" -> 10;
            case "ruble_50" -> 50;
            case "ruble_100" -> 100;
            case "ruble_500" -> 500;
            default -> 0;
        };
    }

    public static boolean isRuble(ItemStack stack) {
        return valueOf(stack) > 0;
    }

    public static long totalBalance(ItemStack wallet) {
        CompoundTag tag = wallet.getTag();
        if (tag == null || !tag.contains("Items")) {
            return 0L;
        }
        NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(tag, items);
        long sum = 0L;
        for (ItemStack s : items) {
            sum += (long) valueOf(s) * s.getCount();
        }
        return sum;
    }

    public static long totalPlayerBalance(Player player) {
        long sum = 0L;
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.getItem() instanceof WalletItem) {
                sum += totalBalance(s);
            } else {
                sum += (long) valueOf(s) * s.getCount();
            }
        }
        return sum;
    }

    public static boolean chargePlayer(Player player, long amount) {
        if (amount <= 0) {
            return true;
        }
        if (totalPlayerBalance(player) < amount) {
            return false;
        }
        Inventory inv = player.getInventory();
        long remaining = amount;
        long walletChange = 0;
        // 1) Drain from wallets first (packs clean change back inside)
        for (int i = 0; i < inv.getContainerSize() && remaining > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (!(s.getItem() instanceof WalletItem)) {
                continue;
            }
            long wBal = totalBalance(s);
            if (wBal <= 0) {
                continue;
            }
            long take = Math.min(wBal, remaining);
            SimpleContainer c = loadContainer(s);
            walletChange += packExact(c, wBal - take);
            saveContainer(s, c);
            remaining -= take;
        }
        // 2) If still needed, consolidate loose bills in inventory and return exact change
        if (remaining > 0) {
            long looseTotal = 0L;
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack s = inv.getItem(i);
                int val = valueOf(s);
                if (val > 0) {
                    looseTotal += (long) val * s.getCount();
                    inv.setItem(i, ItemStack.EMPTY);
                }
            }
            walletChange += looseTotal - remaining;
        }
        issueBills(walletChange, stack -> inv.placeItemBackInInventory(stack, false));
        inv.setChanged();
        return true;
    }

    public static void creditPlayer(Player player, long amount) {
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize() && amount > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.getItem() instanceof WalletItem) {
                long oldBalance = totalBalance(stack);
                SimpleContainer wallet = loadContainer(stack);
                amount = packExact(wallet, oldBalance + amount);
                saveContainer(stack, wallet);
            }
        }
        issueBills(amount, stack -> inventory.placeItemBackInInventory(stack, false));
        inventory.setChanged();
    }

    public static void issueBills(long amount, Consumer<ItemStack> output) {
        for (int denomination : DENOMS) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(
                    "zombieworld", "ruble_" + denomination));
            while (amount >= denomination) {
                int count = (int) Math.min(item.getMaxStackSize(), amount / denomination);
                output.accept(new ItemStack(item, count));
                amount -= (long) count * denomination;
            }
        }
    }

    private static SimpleContainer loadContainer(ItemStack wallet) {
        SimpleContainer container = new SimpleContainer(SLOTS) {
            @Override
            public boolean canPlaceItem(int slot, ItemStack stack) {
                return isRuble(stack);
            }

            @Override
            public void setChanged() {
                super.setChanged();
                saveContainer(wallet, this);
            }
        };
        CompoundTag tag = wallet.getTag();
        if (tag != null && tag.contains("Items")) {
            NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
            ContainerHelper.loadAllItems(tag, items);
            for (int i = 0; i < SLOTS; i++) {
                container.setItem(i, items.get(i));
            }
        }
        return container;
    }

    private static void saveContainer(ItemStack wallet, SimpleContainer container) {
        NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
        for (int i = 0; i < SLOTS; i++) {
            items.set(i, container.getItem(i));
        }
        CompoundTag tag = wallet.getOrCreateTag();
        ContainerHelper.saveAllItems(tag, items, false);
        if (items.stream().allMatch(ItemStack::isEmpty)) {
            tag.remove("Items");
        }
    }

    private static long packExact(SimpleContainer container, long total) {
        for (int i = 0; i < SLOTS; i++) {
            container.setItem(i, ItemStack.EMPTY);
        }
        long remaining = total;
        int slot = 0;
        for (int denom : DENOMS) {
            if (remaining < denom) {
                continue;
            }
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("zombieworld", "ruble_" + denom));
            long count = remaining / denom;
            while (count > 0 && slot < SLOTS) {
                int stackSize = (int) Math.min(item.getMaxStackSize(), count);
                container.setItem(slot++, new ItemStack(item, stackSize));
                count -= stackSize;
                remaining -= (long) stackSize * denom;
            }
        }
        return remaining;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack wallet = player.getItemInHand(hand);
        if (level.isClientSide) {
            return InteractionResultHolder.success(wallet);
        }
        if (player.isShiftKeyDown()) {
            long before = totalBalance(wallet);
            long collected = 0L;
            Inventory inv = player.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack s = inv.getItem(i);
                int val = valueOf(s);
                if (val > 0) {
                    collected += (long) val * s.getCount();
                    inv.setItem(i, ItemStack.EMPTY);
                }
            }
            SimpleContainer container = loadContainer(wallet);
            long total = before + collected;
            long leftover = packExact(container, total);
            saveContainer(wallet, container);
            // If overflowed 27 stacks of 500s (practically impossible), refund to player
            if (leftover > 0) {
                for (int denom : DENOMS) {
                    Item item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("zombieworld", "ruble_" + denom));
                    while (leftover >= denom) {
                        int give = (int) Math.min(item.getMaxStackSize(), leftover / denom);
                        ItemStack refund = new ItemStack(item, give);
                        if (!inv.add(refund)) {
                            player.drop(refund, false);
                        }
                        leftover -= (long) give * denom;
                    }
                }
            }
            level.playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_LEATHER, SoundSource.PLAYERS, 0.9f, 1.15f);
            if (collected > 0) {
                level.playSound(null, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.6f, 1.3f);
                player.displayClientMessage(Component.literal("§aСобрано: §e+$" + collected + " §7| §fБаланс: §6$"
                        + totalBalance(wallet)), true);
            } else {
                player.displayClientMessage(Component.literal("§fБаланс кошелька: §6$" + totalBalance(wallet)), true);
            }
            return InteractionResultHolder.consume(wallet);
        }

        int lockedInvSlot = hand == InteractionHand.MAIN_HAND ? player.getInventory().selected : -1;
        SimpleContainer container = loadContainer(wallet);
        long balance = totalBalance(wallet);
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new WalletMenu(id, inv, container, wallet, lockedInvSlot),
                Component.literal("Кошелёк • $" + balance)));
        level.playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_LEATHER, SoundSource.PLAYERS, 0.8f, 1.0f);
        return InteractionResultHolder.consume(wallet);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        long balance = totalBalance(stack);
        tooltip.add(Component.literal("Баланс: $" + balance).withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.literal("ПКМ — открыть | Shift+ПКМ — собрать").withStyle(ChatFormatting.GRAY));
    }

    private static final class WalletMenu extends ChestMenu {
        private final SimpleContainer walletContainer;
        private final ItemStack walletStack;
        private final int lockedInvSlot;

        WalletMenu(int id, Inventory playerInv, SimpleContainer container, ItemStack walletStack, int lockedInvSlot) {
            super(MenuType.GENERIC_9x3, id, playerInv, container, 3);
            this.walletContainer = container;
            this.walletStack = walletStack;
            this.lockedInvSlot = lockedInvSlot;

            // Enforce ruble-only slots inside wallet + prevent moving the held wallet itself
            for (int i = 0; i < this.slots.size(); i++) {
                Slot old = this.slots.get(i);
                Slot replacement = null;
                if (old.container == container) {
                    replacement = new RubleSlot(container, old.getContainerSlot(), old.x, old.y);
                } else if (old.container == playerInv && lockedInvSlot >= 0 && old.getContainerSlot() == lockedInvSlot) {
                    replacement = new LockedSlot(playerInv, old.getContainerSlot(), old.x, old.y);
                }
                if (replacement != null) {
                    replacement.index = old.index;
                    this.slots.set(i, replacement);
                }
            }
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            Slot slot = this.slots.get(index);
            if (!slot.hasItem()) {
                return ItemStack.EMPTY;
            }
            ItemStack stack = slot.getItem();
            if (index >= SLOTS && !isRuble(stack)) {
                return ItemStack.EMPTY;
            }
            if (slot instanceof LockedSlot) {
                return ItemStack.EMPTY;
            }
            ItemStack copy = stack.copy();
            if (index < SLOTS) {
                if (!this.moveItemStackTo(stack, SLOTS, this.slots.size(), true)) {
                    return ItemStack.EMPTY;
                }
            } else {
                if (!this.moveItemStackTo(stack, 0, SLOTS, false)) {
                    return ItemStack.EMPTY;
                }
            }
            if (stack.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
            saveContainer(walletStack, walletContainer);
            return copy;
        }

        @Override
        public boolean stillValid(Player player) {
            return player.getMainHandItem() == walletStack || player.getOffhandItem() == walletStack;
        }

        @Override
        public void removed(Player player) {
            super.removed(player);
            saveContainer(walletStack, walletContainer);
        }
    }

    private static final class RubleSlot extends Slot {
        RubleSlot(SimpleContainer container, int slot, int x, int y) {
            super(container, slot, x, y);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return isRuble(stack);
        }
    }

    private static final class LockedSlot extends Slot {
        LockedSlot(Inventory inv, int slot, int x, int y) {
            super(inv, slot, x, y);
        }

        @Override
        public boolean mayPickup(Player player) {
            return false;
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return false;
        }
    }
}
