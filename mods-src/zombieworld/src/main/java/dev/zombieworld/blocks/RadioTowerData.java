package dev.zombieworld.blocks;

import com.google.gson.Gson;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.skills.Skills;
import java.nio.file.Files;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.fml.loading.FMLPaths;

public final class RadioTowerData extends SavedData {
    private static final long MINUTE = 1200;
    private static Settings settings = new Settings();
    private static Map<Item, Integer> repairCost = Map.of();
    private static Map<Item, Integer> fuels = Map.of();

    private record Ingredient(String item, int count) {}
    private record Fuel(String item, int minutes) {}

    private static final class Settings {
        Height radiusByHeight = new Height();
        int defaultRadiusBlocks = 100;
        int maxFuelMinutes = 1440;
        int startingFuelMinutes;
        boolean requireRepairOnce = true;
        List<Ingredient> repairCost = List.of(new Ingredient("mcore:steel_ingot", 2),
                new Ingredient("kubejs:circuit_board", 1), new Ingredient("minecraft:copper_ingot", 2));
        List<Fuel> fuelItems = List.of(new Fuel("minecraft:coal", 30), new Fuel("minecraft:charcoal", 30),
                new Fuel("minecraft:coal_block", 270), new Fuel("create:brass_ingot", 60),
                new Fuel("mcore:titanium_ingot", 180));
        boolean protectNonCreativeBreak = true;
    }

    private static final class Height {
        boolean enabled = true;
        int baseY = 80;
        int baseRadius = 100;
        double blocksPerYAbove = 4;
        double penaltyPerYBelow = 4;
        int minRadius = 64;
        int maxRadius = 320;
    }

    private record Tower(boolean repaired, boolean enabled, long fuel, long since, UUID owner) {
        long remaining(long now) {
            return Math.max(0, fuel - (repaired && enabled ? Math.max(0, now - since) : 0));
        }

        boolean active(long now) {
            return repaired && enabled && remaining(now) > 0;
        }
    }

    private final Map<BlockPos, Tower> towers = new HashMap<>();

    private static RadioTowerData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(RadioTowerData::load, RadioTowerData::new, "zombieworld_towers");
    }

    public static void start(ServerStartedEvent event) {
        var path = FMLPaths.CONFIGDIR.get().resolve("zombieworld-towers.json");
        settings = new Settings();
        try (var reader = Files.newBufferedReader(path)) {
            Settings loaded = new Gson().fromJson(reader, Settings.class);
            if (loaded != null) {
                settings = loaded;
            }
            LogUtils.getLogger().info("Loaded zombieworld-towers.json.");
        } catch (Exception invalid) {
            LogUtils.getLogger().warn("Using default tower settings: {}", invalid.toString());
        }
        var required = new HashMap<Item, Integer>();
        var fuelValues = new HashMap<Item, Integer>();
        if (settings.repairCost != null) {
            for (Ingredient ingredient : settings.repairCost) {
                Item item = resolve(ingredient.item());
                if (item != null && ingredient.count() > 0) {
                    required.merge(item, Mth.clamp(ingredient.count(), 1, 4096), Integer::sum);
                } else {
                    LogUtils.getLogger().warn("Invalid radio tower repair ingredient {}.", ingredient.item());
                }
            }
        }
        if (settings.fuelItems != null) {
            for (Fuel fuel : settings.fuelItems) {
                Item item = resolve(fuel.item());
                if (item != null && fuel.minutes() > 0) {
                    fuelValues.put(item, Mth.clamp(fuel.minutes(), 1, maxFuel()));
                } else {
                    LogUtils.getLogger().warn("Invalid radio tower fuel {}.", fuel.item());
                }
            }
        }
        repairCost = Map.copyOf(required);
        fuels = Map.copyOf(fuelValues);
    }

    private static Item resolve(String id) {
        var key = id == null ? null : ResourceLocation.tryParse(id);
        return key == null ? null : BuiltInRegistries.ITEM.getOptional(key).filter(item -> item != Items.AIR).orElse(null);
    }

    private static int maxFuel() {
        return Mth.clamp(settings.maxFuelMinutes, 1, 525_600);
    }

    private static int maxRadius() {
        return settings.radiusByHeight == null || !settings.radiusByHeight.enabled
                ? Mth.clamp(settings.defaultRadiusBlocks, 1, 8192)
                : Mth.clamp(settings.radiusByHeight.maxRadius, 1, 8192);
    }

    public static int radius(int y) {
        var height = settings.radiusByHeight;
        if (height == null || !height.enabled) {
            return maxRadius();
        }
        double change = (y - (double) height.baseY) * (y >= height.baseY ? height.blocksPerYAbove : height.penaltyPerYBelow);
        return (int) Math.round(Mth.clamp(height.baseRadius + change, Mth.clamp(height.minRadius, 1, maxRadius()), maxRadius()));
    }

    public static boolean covers(ServerLevel level, BlockPos pos) {
        return covers(level, pos, null);
    }

    public static boolean covers(ServerLevel level, BlockPos pos, ServerPlayer viewer) {
        long now = level.getGameTime();
        for (var entry : get(level).towers.entrySet()) {
            if (!entry.getValue().active(now)) {
                continue;
            }
            BlockPos tower = entry.getKey();
            double x = (double) tower.getX() - pos.getX();
            double z = (double) tower.getZ() - pos.getZ();
            int radius = radius(tower.getY());
            double squared = x * x + z * z;
            if (squared <= (double) radius * radius) {
                return true;
            }
            if (squared > radius * radius * 1.44) {
                continue;
            }
            int engineer = viewer != null && viewer.getUUID().equals(entry.getValue().owner())
                    ? Skills.level(viewer, SkillBranch.ENGINEER) : 0;
            for (ServerPlayer player : level.players()) {
                if (Skills.playable(player) && player.blockPosition().distSqr(tower) <= 16 * 16) {
                    engineer = Math.max(engineer, Skills.level(player, SkillBranch.ENGINEER));
                }
            }
            double extended = radius * (1 + engineer * 0.025);
            if (squared <= extended * extended) {
                return true;
            }
        }
        return false;
    }

    public static boolean protectsBreak() {
        return settings.protectNonCreativeBreak;
    }

    static void placed(ServerLevel level, BlockPos pos) {
        var data = get(level);
        if (!data.towers.containsKey(pos)) {
            data.put(pos, new Tower(!settings.requireRepairOnce, true,
                    MINUTE * Mth.clamp(settings.startingFuelMinutes, 0, maxFuel()), level.getGameTime(), null));
        }
    }

    static void claimedBy(ServerLevel level, BlockPos pos, UUID owner) {
        placed(level, pos);
        var data = get(level);
        Tower tower = data.towers.get(pos);
        if (tower.owner == null) {
            data.put(pos, new Tower(tower.repaired, tower.enabled, tower.fuel, tower.since, owner));
        }
    }

    static void removed(ServerLevel level, BlockPos pos) {
        var data = get(level);
        if (data.towers.remove(pos) != null) {
            data.setDirty();
        }
    }

    private void put(BlockPos pos, Tower tower) {
        towers.put(pos.immutable(), tower);
        setDirty();
    }

    private static void updateBlock(ServerLevel level, BlockPos pos, Tower tower) {
        var state = level.getBlockState(pos);
        boolean active = tower.active(level.getGameTime());
        if (state.is(ModBlocks.RADIO_TOWER.get()) && state.getValue(RadioTowerBlock.ACTIVE) != active) {
            level.setBlock(pos, state.setValue(RadioTowerBlock.ACTIVE, active), 3);
        }
    }

    static void interact(ServerLevel level, BlockPos pos, Player player, ItemStack held) {
        placed(level, pos);
        var data = get(level);
        var tower = data.towers.get(pos);
        long now = level.getGameTime();
        if (held.isEmpty()) {
            player.displayClientMessage(status(pos, tower, now), true);
            player.sendSystemMessage(Component.translatable(tower.repaired()
                    ? "tooltip.zombieworld.radio_tower.fuel" : "tooltip.zombieworld.radio_tower.repair"));
            return;
        }
        if (!tower.repaired()) {
            if (!repairCost.isEmpty() && !repairCost.containsKey(held.getItem())) {
                player.displayClientMessage(Component.literal("Для ремонта возьмите в руку один из требуемых материалов."), true);
                return;
            }
            var inventory = player.getInventory();
            for (var part : repairCost.entrySet()) {
                int count = inventory.items.stream().filter(stack -> stack.is(part.getKey())).mapToInt(ItemStack::getCount).sum();
                if (!player.isCreative() && count < part.getValue()) {
                    player.displayClientMessage(Component.literal("Для ремонта нужно: ").append(part.getKey().getDescription())
                            .append(" ×" + part.getValue()), true);
                    return;
                }
            }
            if (!player.isCreative()) {
                for (var part : repairCost.entrySet()) {
                    int left = part.getValue();
                    for (var stack : inventory.items) {
                        if (stack.is(part.getKey())) {
                            int take = Math.min(left, stack.getCount());
                            stack.shrink(take);
                            left -= take;
                            if (left == 0) {
                                break;
                            }
                        }
                    }
                }
                inventory.setChanged();
            }
            tower = new Tower(true, tower.enabled(), tower.remaining(now), now,
                    tower.owner() == null ? player.getUUID() : tower.owner());
            data.put(pos, tower);
            updateBlock(level, pos, tower);
            if (player instanceof ServerPlayer engineer) {
                Skills.award(engineer, SkillBranch.ENGINEER, 25);
            }
            player.displayClientMessage(Component.literal("Радиовышка отремонтирована."), true);
            return;
        }
        Integer minutes = fuels.get(held.getItem());
        if (minutes == null) {
            player.displayClientMessage(Component.literal("Этот предмет не подходит для заправки радиовышки."), true);
            return;
        }
        long ticks = minutes * MINUTE;
        ServerPlayer engineer = player instanceof ServerPlayer serverPlayer ? serverPlayer : null;
        long fuel = engineer == null ? ticks : Skills.fuelTicks(engineer, (int) ticks);
        if (!addFuel(level, pos, tower, fuel, player.getUUID())) {
            player.displayClientMessage(Component.literal("Радиовышка уже полностью заправлена."), true);
            return;
        }
        if (!player.isCreative()) {
            held.shrink(1);
            if (engineer != null && data.towers.get(pos).remaining(now) - tower.remaining(now) >= Math.min(fuel, MINUTE)) {
                Skills.award(engineer, SkillBranch.ENGINEER, 25);
            }
        }
        player.displayClientMessage(status(pos, data.towers.get(pos), now), true);
    }

    private static boolean addFuel(ServerLevel level, BlockPos pos, Tower tower, long ticks, UUID owner) {
        long now = level.getGameTime();
        long remaining = tower.remaining(now);
        long next = Math.min(maxFuel() * MINUTE, remaining + ticks);
        if (next <= remaining) {
            return false;
        }
        Tower filled = new Tower(tower.repaired(), tower.enabled(), next, now, tower.owner() == null ? owner : tower.owner());
        get(level).put(pos, filled);
        updateBlock(level, pos, filled);
        return true;
    }

    private static Component status(BlockPos pos, Tower tower, long now) {
        return Component.literal("Вышка " + (tower.active(now) ? "вкл" : "выкл")
                + " • " + (tower.repaired() ? "исправна" : "нужен ремонт")
                + " • заряд " + (tower.remaining(now) + MINUTE - 1) / MINUTE
                + " мин • радиус " + radius(pos.getY()) + "/" + maxRadius());
    }

    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % 20 != 0) {
            return;
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            var data = get(level);
            long now = level.getGameTime();
            var iterator = data.towers.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                BlockPos pos = entry.getKey();
                if (!level.hasChunkAt(pos)) {
                    continue;
                }
                if (!level.getBlockState(pos).is(ModBlocks.RADIO_TOWER.get())) {
                    iterator.remove();
                    data.setDirty();
                } else {
                    updateBlock(level, pos, entry.getValue());
                }
            }
        }
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zwtower").requires(source -> source.hasPermission(2))
                .then(Commands.literal("list").executes(ctx -> {
                    var source = ctx.getSource();
                    var entries = get(source.getLevel()).towers.entrySet();
                    source.sendSuccess(() -> Component.literal("Вышек в этом измерении — " + entries.size()), false);
                    entries.stream().sorted(Comparator.comparingLong(entry -> entry.getKey().asLong()))
                            .forEach(entry -> source.sendSuccess(() -> Component.literal(entry.getKey().toShortString() + " • ")
                                    .append(status(entry.getKey(), entry.getValue(), source.getLevel().getGameTime())), false));
                    return entries.size();
                }))
                .then(Commands.literal("toggle").executes(ctx -> control(ctx.getSource(), 0)))
                .then(Commands.literal("fuel").then(Commands.argument("min", IntegerArgumentType.integer(1, 525_600))
                        .executes(ctx -> control(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "min"))))));
    }

    private static int control(CommandSourceStack source, int minutes) throws CommandSyntaxException {
        Player player = source.getPlayerOrException();
        ServerLevel level = source.getLevel();
        if (!(player.pick(8, 1, false) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
                || !level.getBlockState(hit.getBlockPos()).is(ModBlocks.RADIO_TOWER.get())) {
            source.sendFailure(Component.literal("Посмотрите на радиовышку в пределах 8 блоков."));
            return 0;
        }
        BlockPos pos = hit.getBlockPos();
        placed(level, pos);
        var data = get(level);
        var tower = data.towers.get(pos);
        long now = level.getGameTime();
        if (minutes > 0) {
            if (!addFuel(level, pos, tower, minutes * MINUTE, null)) {
                source.sendFailure(Component.literal("Радиовышка уже полностью заправлена."));
                return 0;
            }
        } else {
            tower = new Tower(tower.repaired(), !tower.enabled(), tower.remaining(now), now, tower.owner());
            data.put(pos, tower);
            updateBlock(level, pos, tower);
        }
        source.sendSuccess(() -> status(pos, data.towers.get(pos), now), false);
        return 1;
    }

    private static RadioTowerData load(CompoundTag root) {
        var data = new RadioTowerData();
        for (Tag tag : root.getList("towers", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) tag;
            long fuel = Math.max(0L, Math.min(row.getLong("fuel"), maxFuel() * MINUTE));
            data.towers.put(BlockPos.of(row.getLong("pos")), new Tower(row.getBoolean("repaired"),
                    row.getBoolean("enabled"), fuel, row.getLong("since"), row.hasUUID("owner") ? row.getUUID("owner") : null));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        var entries = new ListTag();
        towers.forEach((pos, tower) -> {
            var row = new CompoundTag();
            row.putLong("pos", pos.asLong());
            row.putBoolean("repaired", tower.repaired());
            row.putBoolean("enabled", tower.enabled());
            row.putLong("fuel", tower.fuel());
            row.putLong("since", tower.since());
            if (tower.owner() != null) {
                row.putUUID("owner", tower.owner());
            }
            entries.add(row);
        });
        root.put("towers", entries);
        return root;
    }
}
