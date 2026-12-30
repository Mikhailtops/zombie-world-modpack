package dev.zombieworld.events;

import dev.zombieworld.blocks.VaultTier;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

record EventRewards(int dollars, List<ItemStack> stacks) {
    private static final int[] DENOMINATIONS = {500, 100, 50, 10};

    static EventRewards roll(EventData.ActiveEvent event) {
        var random = new Random(event.guardSeed ^ 0x53E9B44A9DL);
        int dollars = event.eventClass.reward(random);
        int left = dollars;
        List<ItemStack> stacks = new ArrayList<>(5);
        for (int denomination : DENOMINATIONS) {
            int count = left / denomination;
            if (count > 0) {
                var coin = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(
                        "zombieworld", "ruble_" + denomination));
                stacks.add(new ItemStack(coin, count));
                left %= denomination;
            }
        }
        int roll = random.nextInt(100);
        VaultTier card = switch (event.eventClass) {
            case C1 -> null;
            case C2 -> roll < 10 ? VaultTier.GREEN : null;
            case C3 -> roll < 20 ? VaultTier.BLUE : roll < 55 ? VaultTier.GREEN : null;
            case C4 -> roll < 25 ? VaultTier.RED : roll < 60 ? VaultTier.BLUE : null;
        };
        if (card != null) {
            stacks.add(new ItemStack(card.keycard()));
        }
        return new EventRewards(dollars, stacks);
    }

    static void fill(ServerLevel level, BlockPos pos, RandomizableContainerBlockEntity crate,
                     ResourceLocation pool, List<ItemStack> guaranteed, long seed) {
        var loot = new SimpleContainer(crate.getContainerSize());
        for (int i = 0; i < guaranteed.size(); i++) {
            loot.setItem(i, guaranteed.get(i));
        }
        var params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                .create(LootContextParamSets.CHEST);
        level.getServer().getLootData().getLootTable(pool).fill(loot, params, seed);
        crate.setLootTable(null, 0);
        for (int i = 0; i < loot.getContainerSize(); i++) {
            crate.setItem(i, loot.getItem(i));
        }
        crate.setChanged();
    }
}
