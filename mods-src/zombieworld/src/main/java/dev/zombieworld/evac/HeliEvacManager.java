package dev.zombieworld.evac;

import com.mojang.logging.LogUtils;
import dev.zombieworld.items.EvacFlareItem.Target;
import dev.zombieworld.zones.ZoneConfig;
import dev.zombieworld.zones.ZoneManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

public final class HeliEvacManager {
    private static final ResourceKey<Level> CITY_KEY =
            ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath("zombieworld", "city"));
    private static final int PICKUP_TICKS = 140; // 7 seconds
    private static final int FADE_START_TICK = 110; // 1.5s fade-to-black before transfer
    private static final int DROP_HEIGHT = 75;
    private static final int PARACHUTE_MAX_TICKS = 1100; // 55 seconds safety cap
    private static final long COOLDOWN_MILLIS = 10_000L;
    private static final double PAD_HALF = 2.1; // generous 3x3 pad capture

    private static final class Evac {
        final ResourceKey<Level> sourceDim;
        final Target target;
        final BlockPos pad;
        final UUID callerId;
        int ticks;
        boolean faded;

        Evac(ResourceKey<Level> sourceDim, Target target, BlockPos pad, UUID callerId) {
            this.sourceDim = sourceDim;
            this.target = target;
            this.pad = pad;
            this.callerId = callerId;
        }
    }

    private static final class Chute {
        int ticksLeft;

        Chute(int ticksLeft) {
            this.ticksLeft = ticksLeft;
        }
    }

    private static final List<Evac> ACTIVE = new ArrayList<>();
    private static final Map<UUID, Chute> PARACHUTING = new HashMap<>();
    private static final Map<UUID, Long> COOLDOWNS = new HashMap<>();
    private static final RandomSource RANDOM = RandomSource.create();

    private HeliEvacManager() {}

    public static boolean requestEvac(ServerPlayer caller, Target target) {
        ServerLevel level = caller.serverLevel();
        ResourceKey<Level> expectedSource = target == Target.OVERWORLD ? CITY_KEY : Level.OVERWORLD;
        if (!level.dimension().equals(expectedSource)) {
            caller.sendSystemMessage(Component.literal(target == Target.OVERWORLD
                    ? "§c[Эвакуация] §fЭта шашка работает только в §eгороде§f (для вылета в обычный мир)."
                    : "§c[Эвакуация] §fЭта шашка работает только в §eобычном мире§f (для возврата в город)."));
            return false;
        }
        ResourceKey<Level> destKey = target == Target.OVERWORLD ? Level.OVERWORLD : CITY_KEY;
        if (caller.server.getLevel(destKey) == null) {
            caller.sendSystemMessage(Component.literal("§c[Эвакуация] §fЦелевое измерение недоступно."));
            return false;
        }

        long now = System.currentTimeMillis();
        Long cd = COOLDOWNS.get(caller.getUUID());
        if (!caller.isCreative() && cd != null && cd > now) {
            long secs = (cd - now + 999L) / 1000L;
            caller.sendSystemMessage(Component.literal("§e[Эвакуация] §fПодождите " + secs + " с перед повторным вызовом."));
            return false;
        }

        BlockPos pad = caller.blockPosition();
        if (!isOpenPad(level, pad)) {
            caller.sendSystemMessage(Component.literal(
                    "§c[Эвакуация] §fНужна открытая площадка §e3×3§f под открытым небом!"));
            return false;
        }

        // Prevent stacking two active pickups right on top of each other
        for (Evac e : ACTIVE) {
            if (e.sourceDim.equals(level.dimension()) && e.pad.distSqr(pad) <= 36.0) {
                caller.sendSystemMessage(Component.literal("§e[Эвакуация] §fВертолёт уже вызван на эту точку."));
                return false;
            }
        }

        ACTIVE.add(new Evac(level.dimension(), target, pad, caller.getUUID()));
        if (!caller.isCreative()) {
            COOLDOWNS.put(caller.getUUID(), now + COOLDOWN_MILLIS);
        }

        String destLabel = target == Target.OVERWORLD ? "Обычный мир" : "Город";
        level.playSound(null, pad, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 1.4f, 0.7f);
        level.playSound(null, pad, SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.PLAYERS, 0.9f, 1.3f);

        for (ServerPlayer p : playersOnPad(level, pad, 16.0)) {
            p.sendSystemMessage(Component.literal("§a[104.2 FM] §fСигнал принят! Вертолёт летит → §e" + destLabel
                    + "§f. Встаньте в зону §e3×3§f у дыма (7 с)."));
            if (p.distanceToSqr(pad.getX() + 0.5, pad.getY() + 0.5, pad.getZ() + 0.5) <= 6.0 * 6.0) {
                title(p, "§aЭВАКУАЦИЯ", "§fДержите площадку 3×3 (7 с)", 5, 40, 10);
            }
        }
        LogUtils.getLogger().info("Heli evac requested by {} ({} -> {}) at {}",
                caller.getGameProfile().getName(), level.dimension().location(), destKey.location(), pad.toShortString());
        return true;
    }

    public static void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = event.getServer();

        // 1) Tick active helicopter pickups
        if (!ACTIVE.isEmpty()) {
            Iterator<Evac> it = ACTIVE.iterator();
            while (it.hasNext()) {
                Evac e = it.next();
                ServerLevel src = server.getLevel(e.sourceDim);
                if (src == null) {
                    it.remove();
                    continue;
                }
                e.ticks++;
                tickEvacEffects(src, e);

                if (e.ticks == 60) {
                    for (ServerPlayer p : playersOnPad(src, e.pad, 10.0)) {
                        title(p, "§eБОРТ НА ПОДЛЁТЕ", "§7Не покидайте точку 3×3!", 5, 35, 10);
                    }
                }
                if (e.ticks >= FADE_START_TICK && !e.faded) {
                    e.faded = true;
                    String subtitle = e.target == Target.OVERWORLD ? "§7Перелёт в обычный мир..." : "§7Возвращение в город...";
                    for (ServerPlayer p : playersForTransfer(src, e)) {
                        p.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 70, 0, false, false, false));
                        p.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 70, 0, false, false, false));
                        title(p, "§fПОСАДКА НА БОРТ", subtitle, 8, 45, 15);
                    }
                }
                if (e.ticks >= PICKUP_TICKS) {
                    completeEvac(server, src, e);
                    it.remove();
                }
            }
        }

        // 2) Tick parachuting players
        if (!PARACHUTING.isEmpty()) {
            Iterator<Map.Entry<UUID, Chute>> it = PARACHUTING.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, Chute> entry = it.next();
                ServerPlayer p = server.getPlayerList().getPlayer(entry.getKey());
                if (p == null || !p.isAlive()) {
                    it.remove();
                    continue;
                }
                Chute chute = entry.getValue();
                chute.ticksLeft--;
                p.fallDistance = 0.0f;

                if (chute.ticksLeft % 2 == 0) {
                    p.serverLevel().sendParticles(ParticleTypes.CLOUD,
                            p.getX(), p.getY() + 2.4, p.getZ(), 2, 0.55, 0.1, 0.55, 0.01);
                }

                // Clear slow falling cleanly on touchdown (after initial 1s drop grace)
                if (chute.ticksLeft < PARACHUTE_MAX_TICKS - 20
                        && (p.onGround() || p.isInWater() || p.isInLava() || chute.ticksLeft <= 0)) {
                    p.removeEffect(MobEffects.SLOW_FALLING);
                    p.fallDistance = 0.0f;
                    p.serverLevel().sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                            p.getX(), p.getY() + 0.1, p.getZ(), 8, 0.45, 0.1, 0.45, 0.02);
                    p.serverLevel().playSound(null, p.blockPosition(),
                            SoundEvents.WOOL_FALL, SoundSource.PLAYERS, 0.9f, 0.8f);
                    p.displayClientMessage(Component.literal("§a[Рация] §fВысадка завершена."), true);
                    it.remove();
                }
            }
        }
    }

    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        PARACHUTING.remove(id);
        COOLDOWNS.remove(id);
    }

    public static void stopping(ServerStoppingEvent event) {
        ACTIVE.clear();
        PARACHUTING.clear();
        COOLDOWNS.clear();
    }

    private static void tickEvacEffects(ServerLevel level, Evac e) {
        double cx = e.pad.getX() + 0.5;
        double cy = e.pad.getY() + 0.2;
        double cz = e.pad.getZ() + 0.5;

        // Rising flare smoke column
        if (e.ticks % 2 == 0) {
            level.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, cx, cy + 0.6, cz, 2, 0.15, 0.8, 0.15, 0.04);
            level.sendParticles(e.target == Target.OVERWORLD ? ParticleTypes.HAPPY_VILLAGER : ParticleTypes.FLAME,
                    cx, cy + 0.4, cz, 2, 0.25, 0.2, 0.25, 0.02);
        }

        // Expanding ground rotor wash ring once helicopter approaches
        if (e.ticks >= 40 && e.ticks % 3 == 0) {
            double r = 2.0 + Math.sin(e.ticks * 0.25) * 0.6;
            for (int i = 0; i < 8; i++) {
                double ang = (e.ticks * 0.35) + i * (Math.PI * 2.0 / 8.0);
                level.sendParticles(ParticleTypes.CLOUD,
                        cx + Math.cos(ang) * r, cy + 0.15, cz + Math.sin(ang) * r,
                        1, 0.08, 0.02, 0.08, 0.02);
            }
        }

        // Layered rhythmic helicopter rotor thump (gets louder & steadier on approach)
        int interval = e.ticks < 50 ? 6 : 4;
        if (e.ticks % interval == 0) {
            float progress = Math.min(1.0f, e.ticks / 100.0f);
            float vol = 0.35f + progress * 1.45f;
            level.playSound(null, e.pad, SoundEvents.PHANTOM_FLAP, SoundSource.MASTER, vol, 0.52f);
            level.playSound(null, e.pad, SoundEvents.IRON_GOLEM_STEP, SoundSource.MASTER, vol * 0.65f, 0.45f);
            if (e.ticks >= 60 && e.ticks % 8 == 0) {
                level.playSound(null, e.pad, SoundEvents.ELYTRA_FLYING, SoundSource.MASTER, 0.45f, 0.65f);
            }
        }
    }

    private static void completeEvac(MinecraftServer server, ServerLevel src, Evac e) {
        ResourceKey<Level> destKey = e.target == Target.OVERWORLD ? Level.OVERWORLD : CITY_KEY;
        ServerLevel dest = server.getLevel(destKey);
        if (dest == null) {
            return;
        }
        List<ServerPlayer> riders = playersForTransfer(src, e);
        if (riders.isEmpty()) {
            return;
        }

        BlockPos landing = pickSafeLanding(dest, e.target);
        src.playSound(null, e.pad, SoundEvents.ELYTRA_FLYING, SoundSource.MASTER, 1.5f, 0.5f);

        for (int i = 0; i < riders.size(); i++) {
            ServerPlayer p = riders.get(i);
            // Tiny spread so a squad doesn't stack inside one pixel
            double ox = (i == 0) ? 0.0 : Math.cos(i * 2.1) * 1.5;
            double oz = (i == 0) ? 0.0 : Math.sin(i * 2.1) * 1.5;
            double tx = landing.getX() + 0.5 + ox;
            double ty = Math.min(dest.getMaxBuildHeight() - 8, landing.getY() + DROP_HEIGHT);
            double tz = landing.getZ() + 0.5 + oz;

            p.fallDistance = 0.0f;
            dev.zombieworld.admin.AdminGuard.markLegitMove(p, 10);
            p.teleportTo(dest, tx, ty, tz, p.getYRot(), p.getXRot());
            p.removeEffect(MobEffects.BLINDNESS);
            p.removeEffect(MobEffects.DARKNESS);
            p.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 18, 0, false, false, false));
            p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, PARACHUTE_MAX_TICKS, 0, false, false, true));
            PARACHUTING.put(p.getUUID(), new Chute(PARACHUTE_MAX_TICKS));

            dest.playSound(null, p.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.MASTER, 1.5f, 0.5f);
            dest.playSound(null, p.blockPosition(), SoundEvents.ELYTRA_FLYING, SoundSource.PLAYERS, 0.9f, 0.8f);
            String zoneTitle = e.target == Target.OVERWORLD ? "§aОБЫЧНЫЙ МИР" : "§eГОРОД";
            title(p, zoneTitle, "§fПарашют раскрыт! (" + landing.getX() + ", " + landing.getZ() + ")", 5, 65, 20);
            p.sendSystemMessage(Component.literal("§a[104.2 FM] §fДесантирование выполнено. Координаты зоны: §e"
                    + landing.getX() + ", " + landing.getZ() + "§f."));
        }
        LogUtils.getLogger().info("Heli evac completed: {} player(s) -> {} at {}",
                riders.size(), destKey.location(), landing.toShortString());
    }

    private static BlockPos pickSafeLanding(ServerLevel dest, Target target) {
        int cx;
        int cz;
        int minR;
        int maxR;
        if (target == Target.OVERWORLD) {
            BlockPos spawn = dest.getSharedSpawnPos();
            cx = spawn.getX();
            cz = spawn.getZ();
            minR = 250;
            maxR = 2500;
        } else {
            ZoneConfig cfg = ZoneConfig.load();
            cx = cfg.centerX();
            cz = cfg.centerZ();
            minR = 120;
            maxR = Math.max(400, cfg.t2Radius() + 140);
        }

        BlockPos fallback = new BlockPos(cx, 90, cz);
        for (int attempt = 0; attempt < 16; attempt++) {
            double ang = RANDOM.nextDouble() * Math.PI * 2.0;
            double dist = minR + RANDOM.nextDouble() * (maxR - minR);
            int x = cx + (int) Math.round(Math.cos(ang) * dist);
            int z = cz + (int) Math.round(Math.sin(ang) * dist);
            // Force chunk load safely for accurate surface heightmap
            dest.getChunk(x >> 4, z >> 4);
            int y = dest.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (y <= dest.getMinBuildHeight() + 8 || y < 55) {
                continue;
            }
            BlockPos ground = new BlockPos(x, y - 1, z);
            if (target == Target.CITY && ZoneManager.isSafe(dest, ground)) {
                continue;
            }
            if (!dest.getFluidState(ground).isEmpty() || !dest.getFluidState(ground.above()).isEmpty()) {
                continue;
            }
            var state = dest.getBlockState(ground);
            if (state.is(Blocks.LAVA) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CACTUS) || state.is(Blocks.FIRE)) {
                continue;
            }
            return new BlockPos(x, y, z);
        }
        dest.getChunk(fallback.getX() >> 4, fallback.getZ() >> 4);
        int fy = Math.max(64, dest.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, fallback.getX(), fallback.getZ()));
        return new BlockPos(fallback.getX(), fy, fallback.getZ());
    }

    public static boolean isOpenPad(ServerLevel level, BlockPos center) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos p = center.offset(dx, 0, dz);
                if (!level.canSeeSky(p)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static List<ServerPlayer> playersForTransfer(ServerLevel src, Evac e) {
        List<ServerPlayer> list = playersOnPad(src, e.pad, PAD_HALF);
        // Ensure caller is still included if slightly stepped back
        ServerPlayer caller = src.getServer().getPlayerList().getPlayer(e.callerId);
        if (caller != null && caller.serverLevel() == src && caller.isAlive() && !caller.isSpectator()
                && !list.contains(caller)
                && caller.distanceToSqr(e.pad.getX() + 0.5, e.pad.getY() + 0.5, e.pad.getZ() + 0.5) <= 4.5 * 4.5) {
            list.add(caller);
        }
        return list;
    }

    private static List<ServerPlayer> playersOnPad(ServerLevel level, BlockPos pad, double radius) {
        AABB box = new AABB(
                pad.getX() + 0.5 - radius, pad.getY() - 2.0, pad.getZ() + 0.5 - radius,
                pad.getX() + 0.5 + radius, pad.getY() + 3.5, pad.getZ() + 0.5 + radius);
        return level.getEntitiesOfClass(ServerPlayer.class, box, p -> p.isAlive() && !p.isSpectator());
    }

    private static void title(ServerPlayer p, String main, String sub, int fadeIn, int stay, int fadeOut) {
        p.connection.send(new ClientboundSetTitlesAnimationPacket(fadeIn, stay, fadeOut));
        p.connection.send(new ClientboundSetTitleTextPacket(Component.literal(main)));
        p.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(sub)));
    }
}
