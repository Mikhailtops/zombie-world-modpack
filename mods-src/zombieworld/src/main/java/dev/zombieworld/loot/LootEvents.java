package dev.zombieworld.loot;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.Event;

public final class LootEvents {
    enum Refill { FILLED, OCCUPIED, MISSING_POOL, FAILED }

    private record PendingOpen(ResourceLocation dimension, int tick, Map<BlockPos, ResourceLocation> tables) {}

    private final Map<ServerPlayer, PendingOpen> pending = new WeakHashMap<>();
    private LootConfig config = LootConfig.DEFAULT;
    private ClaimProtection claims;

    public void registerCommands(RegisterCommandsEvent event) {
        LootCommands.register(event.getDispatcher(), this);
    }

    public void serverStarted(ServerStartedEvent event) {
        config = LootConfig.load();
        claims = new ClaimProtection();
    }

    public void serverStopping(ServerStoppingEvent event) {
        pending.clear();
        claims = null;
    }

    public void placed(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer) || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
            for (var snapshot : multi.getReplacedBlockSnapshots()) {
                recordPlacement(level, snapshot.getPos());
            }
        } else {
            recordPlacement(level, event.getPos());
        }
    }

    private static void recordPlacement(ServerLevel level, BlockPos pos) {
        if (LootContainers.at(level, pos) != null) {
            LootData.get(level).recordPlacement(LootData.Location.at(level, pos));
        }
    }

    public void broken(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level && LootContainers.at(level, event.getPos()) != null) {
            LootData.get(level).unmark(LootData.Location.at(level, event.getPos()));
        }
    }

    public void rememberLootTable(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        pending.remove(player);
        ServerLevel level = player.serverLevel();
        if (event.getUseBlock() == Event.Result.DENY || player.isSpectator()
                || !level.dimension().location().equals(CityLoot.CITY)) {
            return;
        }
        var target = LootContainers.at(level, event.getPos());
        if (target == null || target.isLootr() || target.isEventCrate()) {
            return;
        }
        // Vanilla may unpack its LootTable while constructing the menu, before Forge posts Open.
        var tables = new HashMap<BlockPos, ResourceLocation>();
        rememberTable(tables, target);
        BlockPos other = LootContainers.otherChestHalf(target);
        if (other != null) {
            rememberTable(tables, LootContainers.at(level, other));
        }
        if (!tables.isEmpty()) {
            pending.put(player, new PendingOpen(level.dimension().location(), level.getServer().getTickCount(), tables));
        }
    }

    private static void rememberTable(Map<BlockPos, ResourceLocation> tables, LootContainers.Target target) {
        if (target != null) {
            ResourceLocation table = target.pendingTable();
            if (table != null) {
                tables.put(target.pos(), table);
            }
        }
    }

    public void opened(PlayerContainerEvent.Open event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        PendingOpen snapshot = pending.remove(player);
        if (player.isSpectator()) {
            return;
        }
        ServerLevel level = player.serverLevel();
        boolean city = level.dimension().location().equals(CityLoot.CITY);
        Map<BlockPos, ResourceLocation> tables = snapshot != null
                && snapshot.dimension().equals(level.dimension().location())
                && snapshot.tick() == level.getServer().getTickCount() ? snapshot.tables() : Map.of();
        var inventories = LootContainers.menuInventories(event.getContainer(), level);
        if (inventories.isEmpty()) {
            return;
        }
        LootData data = LootData.get(level);
        Set<BlockPos> visited = new HashSet<>();
        boolean changed = false;
        for (var group : inventories) {
            if (group.stream().anyMatch(target -> !protection(level, data, target).isEmpty())) {
                continue;
            }
            for (var target : group) {
                if (visited.add(target.pos())) {
                    changed |= openTarget(level, data, player, target, tables.get(target.pos()), city);
                }
            }
        }
        if (changed) {
            event.getContainer().broadcastChanges();
        }
    }

    private boolean openTarget(ServerLevel level, LootData data, ServerPlayer player,
                               LootContainers.Target target, ResourceLocation captured, boolean city) {
        var location = LootData.Location.at(level, target.pos());
        var mark = data.markAt(location);
        if (mark != null) {
            return mark.remaining(level.getGameTime()) == 0
                    && refill(level, data, target, mark, player, false) == Refill.FILLED;
        }
        if (!city) {
            return false;
        }
        ResourceLocation liveTable = target.pendingTable();
        ResourceLocation original = captured == null ? liveTable : captured;
        if (original == null && !target.inventory().isEmpty()) {
            if (!config.replaceAuthoredWildChests() || isAuthoredProtected(target)) {
                return false;
            }
            mark = CityLoot.choose(level, target, null, config.cooldownTicks());
            return refill(level, data, target, mark, player, true) == Refill.FILLED;
        }
        mark = CityLoot.choose(level, target, original, config.cooldownTicks());
        if (captured != null && liveTable == null && captured.equals(mark.pool())) {
            // Opening the menu already rolled the original pool. Only bind its future refills.
            data.put(location, mark.filledAt(level.getGameTime()));
            return false;
        }
        return refill(level, data, target, mark, player, original != null) == Refill.FILLED;
    }

    long defaultCooldown() {
        return config.cooldownTicks();
    }

    boolean isAuthoredProtected(LootContainers.Target target) {
        if (!config.protectWrittenBooks()) {
            return false;
        }
        var inv = target.inventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var stack = inv.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (stack.is(net.minecraft.world.item.Items.WRITTEN_BOOK)
                    || stack.is(net.minecraft.world.item.Items.WRITABLE_BOOK)
                    || stack.hasCustomHoverName()) {
                return true;
            }
        }
        return false;
    }

    String skipReason(ServerLevel level, LootData data, LootContainers.Target target) {
        String protectedBy = protection(level, data, target);
        if (!protectedBy.isEmpty()) {
            return protectedBy;
        }
        if (target.pendingTable() == null && !target.inventory().isEmpty()) {
            if (!config.replaceAuthoredWildChests() || isAuthoredProtected(target)) {
                return "authored-protected";
            }
        }
        return "unmarked-wild";
    }

    String protection(ServerLevel level, LootData data, LootContainers.Target target) {
        String own = ownProtection(level, data, target);
        if (!own.isEmpty()) {
            return own;
        }
        BlockPos other = LootContainers.otherChestHalf(target);
        if (other == null) {
            return "";
        }
        var neighbor = LootContainers.at(level, other);
        if (neighbor == null) {
            return "the other half of this chest is unavailable";
        }
        return ownProtection(level, data, neighbor);
    }

    private String ownProtection(ServerLevel level, LootData data, LootContainers.Target target) {
        if (target.isLootr()) {
            return "Lootr container";
        }
        if (target.isEventCrate()) {
            return "event crate";
        }
        if (data.isPlayerPlaced(LootData.Location.at(level, target.pos()))) {
            return "player-placed container";
        }
        return switch (claims == null ? ClaimProtection.State.UNAVAILABLE : claims.at(level, target.pos())) {
            case CLAIMED -> "OPAC claim";
            case UNAVAILABLE -> "claim protection could not be checked";
            case UNCLAIMED -> "";
        };
    }

    Refill refill(ServerLevel level, LootData data, LootContainers.Target target, LootMark mark,
                  ServerPlayer player, boolean firstVanillaRoll) {
        LootTable table = CityLoot.table(level, mark.pool());
        if (table == LootTable.EMPTY) {
            return Refill.MISSING_POOL;
        }
        ResourceLocation pendingTable = target.pendingTable();
        if (!firstVanillaRoll && !config.clearBeforeRefill()
                && (pendingTable != null || !target.inventory().isEmpty())) {
            return Refill.OCCUPIED;
        }
        var loot = new SimpleContainer(target.inventory().getContainerSize());
        try {
            var params = new LootParams.Builder(level)
                    .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(target.pos()))
                    .withOptionalParameter(LootContextParams.THIS_ENTITY, player)
                    .create(LootContextParamSets.CHEST);
            table.fill(loot, params, level.random.nextLong());
        } catch (RuntimeException invalid) {
            LogUtils.getLogger().warn("Could not generate loot pool {} for {} at {}.",
                    mark.pool(), level.dimension().location(), target.pos(), invalid);
            return Refill.FAILED;
        }
        if (target.blockEntity() instanceof RandomizableContainerBlockEntity randomizable) {
            randomizable.setLootTable(null, 0);
        } else if (pendingTable != null) {
            return Refill.FAILED;
        }
        for (int slot = 0; slot < loot.getContainerSize(); slot++) {
            target.inventory().setItem(slot, loot.getItem(slot));
        }
        target.inventory().setChanged();
        data.put(LootData.Location.at(level, target.pos()), mark.filledAt(level.getGameTime()));
        return Refill.FILLED;
    }
}
