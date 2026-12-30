package dev.zombieworld.zones;

import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncCityZonesPacket;
import dev.zombieworld.net.ZoneEnterPacket;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.items.WalletItem;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

public final class ZoneManager {
    private static final String ELITE = "zw_zone_elite";
    public static final ResourceLocation CITY_ID = ResourceLocation.fromNamespaceAndPath("zombieworld", "city");
    private static final ResourceKey<Level> CITY_KEY = ResourceKey.create(Registries.DIMENSION, CITY_ID);

    public record ResolvedZone(String key, String name, ZoneTier tier, boolean manual) {}

    private static ZoneManager instance;

    private ZoneConfig config = ZoneConfig.DEFAULT;
    private final Map<UUID, String> lastZoneKey = new HashMap<>();
    private final Map<UUID, BlockPos> pos1 = new HashMap<>();
    private final Map<UUID, BlockPos> pos2 = new HashMap<>();
    private int tickCounter = 0;

    public static void setInstance(ZoneManager manager) {
        instance = manager;
    }

    public static ZoneManager instance() {
        return instance;
    }

    public ZoneConfig config() {
        return config;
    }

    public void setPos1(UUID playerId, BlockPos pos) {
        pos1.put(playerId, pos.immutable());
    }

    public void setPos2(UUID playerId, BlockPos pos) {
        pos2.put(playerId, pos.immutable());
    }

    public BlockPos getPos1(UUID playerId) {
        return pos1.get(playerId);
    }

    public BlockPos getPos2(UUID playerId) {
        return pos2.get(playerId);
    }

    public void registerCommands(RegisterCommandsEvent event) {
        ZoneCommands.register(event.getDispatcher(), this);
    }

    public void serverStarted(ServerStartedEvent event) {
        config = ZoneConfig.load();
        syncAll(event.getServer());
    }

    public void serverStopping(ServerStoppingEvent event) {
        lastZoneKey.clear();
        pos1.clear();
        pos2.clear();
    }

    public void reloadConfig(MinecraftServer server) {
        config = ZoneConfig.load();
        syncAll(server);
    }

    public void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ModNetwork.sendCityZonesToPlayer(player, buildPacket(player.server));
        }
    }

    public void playerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        lastZoneKey.remove(event.getEntity().getUUID());
    }

    public static ZoneTier tierAt(MinecraftServer server, int x, int z) {
        ZoneManager mgr = instance;
        if (mgr == null || server == null) {
            return ZoneTier.T1;
        }
        return mgr.resolve(server, x, z).tier();
    }

    public static boolean isSafe(ServerLevel level, BlockPos pos) {
        return level.dimension().equals(CITY_KEY) && protectedAt(ZoneData.get(level.getServer()).all(), pos, 0);
    }

    private static boolean protectedAt(List<ZoneData.ZoneEntry> zones, BlockPos pos, int buffer) {
        for (var zone : zones) {
            if (zone.tier().isSafe() && zone.contains(pos.getX(), pos.getZ(), buffer)) {
                return true;
            }
        }
        return false;
    }

    private static boolean bypass(Player player) {
        return player.isCreative() || player.hasPermissions(2);
    }

    public void onBreak(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level && !bypass(event.getPlayer()) && isSafe(level, event.getPos())) {
            event.setCanceled(true);
        }
    }

    public void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof Player player)
                || bypass(player)) {
            return;
        }
        boolean protectedBlock = event instanceof BlockEvent.EntityMultiPlaceEvent multi
                ? multi.getReplacedBlockSnapshots().stream().anyMatch(snapshot -> isSafe(level, snapshot.getPos()))
                : isSafe(level, event.getPos());
        if (protectedBlock) {
            event.setCanceled(true);
        }
    }

    public void onExplosion(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !level.dimension().equals(CITY_KEY)) {
            return;
        }
        if (event.getExplosion().getIndirectSourceEntity() instanceof Player player && bypass(player)) {
            return;
        }
        var zones = ZoneData.get(level.getServer()).all();
        event.getAffectedBlocks().removeIf(pos -> protectedAt(zones, pos, 0));
    }

    public void onMonsterJoin(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() || !(event.getEntity() instanceof Monster monster)
                || !(event.getLevel() instanceof ServerLevel level) || !level.dimension().equals(CITY_KEY)) {
            return;
        }
        if (protectedAt(ZoneData.get(level.getServer()).all(), monster.blockPosition(), 4)) {
            // Some mod and command entry points insert an entity without calling Forge finalize-spawn.
            event.setCanceled(true);
            return;
        }
        if (monster instanceof Zombie zombie) {
            int elite = zombie.getPersistentData().getInt(ELITE);
            if (elite > 0) {
                equipElite(zombie, elite == 3);
                zombie.setHealth(zombie.getMaxHealth());
            }
        }
    }

    public ResolvedZone resolve(MinecraftServer server, int x, int z) {
        ZoneData.ZoneEntry best = ZoneData.get(server).all().stream()
                .filter(entry -> entry.contains(x, z))
                .min(Comparator.comparingLong(ZoneData.ZoneEntry::area))
                .orElse(null);
        if (best != null) {
            return new ResolvedZone("m:" + best.id(), best.name(), best.tier(), true);
        }
        double dist = Math.hypot(x - config.centerX(), z - config.centerZ());
        if (dist <= config.t1Radius()) {
            return new ResolvedZone("ring:t1", "Внешние кварталы", ZoneTier.T1, false);
        }
        if (dist <= config.t2Radius()) {
            return new ResolvedZone("ring:t2", "Городской пояс", ZoneTier.T2, false);
        }
        return new ResolvedZone("ring:t3", "Красная зона", ZoneTier.T3, false);
    }

    public void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ++tickCounter < 20) {
            return;
        }
        tickCounter = 0;

        MinecraftServer server = event.getServer();
        ServerLevel city = server.getLevel(CITY_KEY);
        if (city == null) {
            return;
        }
        for (ServerPlayer player : city.players()) {
            ResolvedZone z = resolve(server, player.getBlockX(), player.getBlockZ());
            String prev = lastZoneKey.put(player.getUUID(), z.key());
            if (prev != null && !prev.equals(z.key())) {
                ModNetwork.sendZoneEnter(player, new ZoneEnterPacket(
                        z.name(), z.tier().displayName(), z.tier().uiColor(), z.tier().isSafe()));
            }
        }
    }

    public void onFinalizeSpawn(MobSpawnEvent.FinalizeSpawn event) {
        ServerLevel level = event.getLevel().getLevel();
        if (!level.dimension().location().equals(CITY_ID)) {
            return;
        }
        if (!(event.getEntity() instanceof Monster monster)) {
            return;
        }
        BlockPos pos = BlockPos.containing(event.getX(), event.getY(), event.getZ());
        if (protectedAt(ZoneData.get(level.getServer()).all(), pos, 4)) {
            event.setSpawnCancelled(true);
            return;
        }
        MobSpawnType type = event.getSpawnType();
        if (type == MobSpawnType.COMMAND || type == MobSpawnType.SPAWN_EGG) {
            return;
        }
        ZoneTier tier = resolve(level.getServer(), pos.getX(), pos.getZ()).tier();
        if (tier == ZoneTier.T2) {
            addBaseBonus(monster.getAttribute(Attributes.MAX_HEALTH), config.t2HealthBonus());
            addBaseBonus(monster.getAttribute(Attributes.MOVEMENT_SPEED), config.t2SpeedBonus());
            monster.setHealth(monster.getMaxHealth());
        } else if (tier == ZoneTier.T3) {
            addBaseBonus(monster.getAttribute(Attributes.MAX_HEALTH), config.t3HealthBonus());
            addBaseBonus(monster.getAttribute(Attributes.MOVEMENT_SPEED), config.t3SpeedBonus());
            monster.setHealth(monster.getMaxHealth());
        }
        if (!event.isSpawnCancelled() && !event.isCanceled() && type != MobSpawnType.EVENT && monster instanceof Zombie zombie
                && !zombie.getPersistentData().contains(ELITE)) {
            int elite = tier == ZoneTier.T3 ? 3 : tier == ZoneTier.T2 ? 2 : 0;
            if (elite != 0 && zombie.getRandom().nextFloat() < (elite == 3 ? 0.18f : 0.10f)) {
                zombie.getPersistentData().putInt(ELITE, elite);
                addBaseBonus(zombie.getAttribute(Attributes.MAX_HEALTH), elite == 3 ? 26 : 12);
                zombie.setCustomName(Component.translatable(elite == 3
                        ? "entity.zombieworld.city_elite" : "entity.zombieworld.city_reinforced"));
                zombie.setCustomNameVisible(true);
                zombie.setHealth(zombie.getMaxHealth());
            }
        }
    }

    private static void equipElite(Zombie zombie, boolean heavy) {
        Item helmet = Items.LEATHER_HELMET;
        Item chest = Items.CHAINMAIL_CHESTPLATE;
        if (heavy) {
            int loadout = zombie.getRandom().nextInt(2);
            helmet = loadout == 0 ? Items.IRON_HELMET
                    : BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("marbledsarsenal:swat_armor_helmet")).orElse(Items.IRON_HELMET);
            chest = loadout == 0 ? Items.IRON_CHESTPLATE
                    : BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("marbledsarsenal:swat_armor_chestplate")).orElse(Items.IRON_CHESTPLATE);
        }
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(helmet));
        zombie.setItemSlot(EquipmentSlot.CHEST, new ItemStack(chest));
        zombie.setDropChance(EquipmentSlot.HEAD, 0);
        zombie.setDropChance(EquipmentSlot.CHEST, 0);
    }

    public void onEliteDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Zombie zombie) || !(zombie.level() instanceof ServerLevel level)
                || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT)) {
            return;
        }
        int tier = zombie.getPersistentData().getInt(ELITE);
        if (tier != 2 && tier != 3) {
            return;
        }
        zombie.getPersistentData().remove(ELITE);
        var random = zombie.getRandom();
        boolean heavy = tier == 3;
        WalletItem.issueBills(heavy ? 25 + random.nextInt(41) : 10 + random.nextInt(21), zombie::spawnAtLocation);
        BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("tacz:ammo")).ifPresent(item -> {
            var ammo = new ItemStack(item, heavy ? 12 + random.nextInt(9) : 6 + random.nextInt(7));
            String caliber = random.nextBoolean() ? "tacz:9mm" : heavy ? "tacz:556x45" : "tacz:12g";
            ammo.getOrCreateTag().putString("AmmoId", caliber);
            zombie.spawnAtLocation(ammo);
        });
        if (random.nextFloat() < (heavy ? 0.40f : 0.30f)) {
            var id = ResourceLocation.fromNamespaceAndPath("marbledsfirstaid", heavy ? "first_aid_kit" : "bandages");
            BuiltInRegistries.ITEM.getOptional(id).ifPresent(item -> zombie.spawnAtLocation(new ItemStack(item)));
        }
        if (heavy && random.nextFloat() < 0.10f) {
            zombie.spawnAtLocation(new ItemStack(ModItems.KEYCARD_BLUE.get()));
        }
    }

    private static void addBaseBonus(AttributeInstance attr, double bonus) {
        if (attr != null && bonus > 0.0) {
            attr.setBaseValue(attr.getBaseValue() + bonus);
        }
    }

    public void syncAll(MinecraftServer server) {
        ModNetwork.sendCityZonesToAll(server, buildPacket(server));
    }

    private SyncCityZonesPacket buildPacket(MinecraftServer server) {
        List<SyncCityZonesPacket.Entry> entries = new ArrayList<>();
        for (ZoneData.ZoneEntry z : ZoneData.get(server).all()) {
            entries.add(new SyncCityZonesPacket.Entry(
                    z.id(), z.name(), z.tier().id(), z.shape() == ZoneData.Shape.CIRCLE,
                    z.minX(), z.maxX(), z.minZ(), z.maxZ(), z.centerX(), z.centerZ(), z.radius()));
        }
        return new SyncCityZonesPacket(
                config.centerX(), config.centerZ(), config.t1Radius(), config.t2Radius(),
                config.showRingOverlay(), entries);
    }
}
