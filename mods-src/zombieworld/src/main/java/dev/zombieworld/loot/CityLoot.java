package dev.zombieworld.loot;

import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.storage.loot.LootTable;

final class CityLoot {
    static final ResourceLocation CITY = ResourceLocation.fromNamespaceAndPath("zombieworld", "city");
    private static final BlockPos SPAWN = new BlockPos(117, 81, 237);
    private static final ResourceLocation COMMON = pool("city_common");
    private static final ResourceLocation MEDICAL = pool("city_medical");
    private static final ResourceLocation MILITARY = pool("city_military");
    private static final ResourceLocation RARE = pool("city_rare");
    private static final ResourceLocation DUNGEON = ResourceLocation.withDefaultNamespace("chests/simple_dungeon");
    private static final ResourceLocation CARGO = ResourceLocation.fromNamespaceAndPath("owza_loot", "chests/cargocrate");

    private CityLoot() {}

    static LootTable table(ServerLevel level, ResourceLocation pool) {
        return level.getServer().getLootData().getLootTable(pool);
    }

    static LootMark choose(ServerLevel level, LootContainers.Target target, ResourceLocation original, long cooldown) {
        BlockPos pos = target.pos();
        String name = target.customName();
        double distance = Math.hypot(pos.getX() - SPAWN.getX(), pos.getZ() - SPAWN.getZ());
        if (DUNGEON.equals(original)) {
            return mark(distance >= 1200 ? RARE : COMMON, cooldown, name);
        }
        if (original != null && table(level, original) != LootTable.EMPTY) {
            return mark(original, cooldown, name);
        }

        String hint = name.toLowerCase(Locale.ROOT);
        if (contains(hint, "refrigerator", "fridge", "kitchen")) {
            return mark(COMMON, cooldown, name);
        }
        if (contains(hint, "chemical", "centrifuge", "wet racks", "pharmacy") || hint.matches(".*\\bmed\\w*.*")) {
            return mark(MEDICAL, cooldown, name);
        }
        if (contains(hint, "security", "ammo", "armory", "turret")) {
            return mark(MILITARY, cooldown, name);
        }
        if (contains(hint, "storage shelf", "locker") || distance < 512) {
            return mark(COMMON, cooldown, name);
        }

        int roll = RandomSource.create(level.getSeed() ^ pos.asLong()).nextInt(100);
        int militaryChance = distance >= 1500 ? 20 : 5;
        int medicalChance = distance >= 1500 ? 35 : 20;
        return mark(roll < militaryChance ? MILITARY : roll < militaryChance + medicalChance ? MEDICAL : COMMON,
                cooldown, name);
    }

    private static boolean contains(String text, String... hints) {
        for (String hint : hints) {
            if (text.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    private static LootMark mark(ResourceLocation pool, long cooldown, String name) {
        LootMark.Rarity rarity = LootMark.Rarity.COMMON;
        if (MILITARY.equals(pool)) {
            rarity = LootMark.Rarity.MILITARY;
        } else if (RARE.equals(pool) || MEDICAL.equals(pool) || CARGO.equals(pool)) {
            rarity = LootMark.Rarity.RARE;
        }
        return new LootMark(pool, cooldown, LootMark.NEVER_FILLED, rarity, name, false);
    }

    private static ResourceLocation pool(String name) {
        return ResourceLocation.fromNamespaceAndPath("zombieworld", "chests/" + name);
    }
}
