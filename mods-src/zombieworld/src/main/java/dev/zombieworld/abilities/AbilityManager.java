package dev.zombieworld.abilities;

import dev.zombieworld.events.EventManager;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionData;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.skills.Skills;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.event.RegisterCommandsEvent;

public final class AbilityManager extends SavedData {
    private static final String DATA_NAME = "zombieworld_abilities";
    public static final int ALLY_REP = 70;
    public static final long OPLOT_CD_TICKS = 30L * 1200L;     // 30 min
    public static final long KORDON_CD_TICKS = 45L * 1200L;    // 45 min
    public static final long STERV_CD_TICKS = 60L * 1200L;     // 60 min
    public static final long PDA_STRIKE_CD_TICKS = 15L * 1200L;// 15 min
    public static final int DAILY_REP_CAP = 45;

    private static final Random RANDOM = new Random();
    private static final String BEACON_STRIKE = "beacon_airstrike";
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Integer> dailyRepDay = new HashMap<>();
    private final Map<UUID, Integer> dailyRepUsed = new HashMap<>();

    public static AbilityManager get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                AbilityManager::load, AbilityManager::new, DATA_NAME);
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zwability")
                .then(Commands.literal("reset").requires(source -> source.hasPermission(2))
                        .executes(ctx -> reset(ctx.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(ctx -> {
                                    ServerPlayer player = EntityArgument.getPlayer(ctx, "player");
                                    int result = reset(player);
                                    ctx.getSource().sendSuccess(() -> Component.literal("КД сброшены для " + player.getGameProfile().getName()), false);
                                    return result;
                                })))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("oplot").executes(ctx -> useOplot(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("kordon").executes(ctx -> useKordon(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("airstrike").executes(ctx -> useKordon(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("sterv").executes(ctx -> useSterv(ctx.getSource().getPlayerOrException()))));
    }

    private static int reset(ServerPlayer player) {
        var manager = get(player.server);
        String prefix = player.getUUID() + ":";
        if (manager.cooldowns.keySet().removeIf(key -> key.startsWith(prefix))) {
            manager.setDirty();
        }
        player.sendSystemMessage(Component.literal("Все КД способностей сброшены."));
        return 1;
    }

    public boolean triggerBeacon(ServerPlayer player) {
        long rem = remaining(player.server, player.getUUID(), BEACON_STRIKE);
        if (!player.isCreative() && rem > 0) {
            player.displayClientMessage(Component.literal("§e[Маяк] Перезарядка: " + fmt(rem)), true);
            return false;
        }
        if (!AirstrikeManager.callStrike(player, AirstrikeManager.findTarget(player), "маяк")) {
            return false;
        }
        if (!player.isCreative()) {
            long cooldown = Skills.level(player, SkillBranch.ENGINEER) >= 8 ? PDA_STRIKE_CD_TICKS * 85 / 100 : PDA_STRIKE_CD_TICKS;
            setCooldown(player.server, player.getUUID(), BEACON_STRIKE, cooldown);
        }
        return true;
    }

    private long remaining(MinecraftServer server, UUID playerId, String key) {
        long now = server.overworld().getGameTime();
        long until = cooldowns.getOrDefault(playerId + ":" + key, 0L);
        return Math.max(0L, until - now);
    }

    private void setCooldown(MinecraftServer server, UUID playerId, String key, long ticks) {
        cooldowns.put(playerId + ":" + key, server.overworld().getGameTime() + ticks);
        setDirty();
    }

    public int grantDailyRep(MinecraftServer server, ServerPlayer player, Faction faction, int amount) {
        int day = (int) (server.overworld().getDayTime() / 24000L);
        UUID id = player.getUUID();
        if (dailyRepDay.getOrDefault(id, -1) != day) {
            dailyRepDay.put(id, day);
            dailyRepUsed.put(id, 0);
        }
        int used = dailyRepUsed.getOrDefault(id, 0);
        int allow = Math.min(amount, Math.max(0, DAILY_REP_CAP - used));
        if (allow <= 0) {
            return 0;
        }
        dailyRepUsed.put(id, used + allow);
        setDirty();
        return FactionData.get(server).addScore(player.getStringUUID(), faction, allow);
    }

    public boolean canCallPdaStrike(ServerPlayer player) {
        long rem = remaining(player.server, player.getUUID(), "pda_airstrike");
        if (rem > 0) {
            player.displayClientMessage(Component.literal("§e[КПК] Авиаудар на перезарядке: §f" + fmt(rem)), true);
            return false;
        }
        return true;
    }

    public boolean triggerPdaStrike(ServerPlayer player) {
        if (!canCallPdaStrike(player)) {
            return false;
        }
        BlockPos target = AirstrikeManager.findTarget(player);
        if (!AirstrikeManager.callStrike(player, target, "КПК")) {
            return false;
        }
        setCooldown(player.server, player.getUUID(), "pda_airstrike", PDA_STRIKE_CD_TICKS);
        return true;
    }

    private static int status(ServerPlayer player) {
        AbilityManager mgr = get(player.server);
        FactionData fd = FactionData.get(player.server);
        player.sendSystemMessage(Component.literal("§6[Способности фракций] §7(требуется союзник: реп ≥ " + ALLY_REP + ")"));
        player.sendSystemMessage(Component.literal("§aОплот §7— Реанимация (реп " + fd.getPlayerScore(player, Faction.OPLOT)
                + "): " + stateText(mgr.remaining(player.server, player.getUUID(), "oplot"))));
        player.sendSystemMessage(Component.literal("§9Кордон §7— Авиаудар (реп " + fd.getPlayerScore(player, Faction.KORDON)
                + "): " + stateText(mgr.remaining(player.server, player.getUUID(), "kordon"))));
        player.sendSystemMessage(Component.literal("§eСтервятники §7— Чёрный сброс (реп " + fd.getPlayerScore(player, Faction.STERVYATNIKI)
                + "): " + stateText(mgr.remaining(player.server, player.getUUID(), "sterv"))));
        player.sendSystemMessage(Component.literal("§cКПК Авиаудар ($1000 / $1150): §7"
                + stateText(mgr.remaining(player.server, player.getUUID(), "pda_airstrike"))));
        player.sendSystemMessage(Component.literal("§cМаяк авиаудара: §7"
                + stateText(player.isCreative() ? 0 : mgr.remaining(player.server, player.getUUID(), BEACON_STRIKE))));
        return 1;
    }

    private static String stateText(long remTicks) {
        return remTicks <= 0 ? "§aГОТОВО" : "§eКД " + fmt(remTicks);
    }

    private static int useOplot(ServerPlayer player) {
        int rep = FactionData.get(player.server).getPlayerScore(player, Faction.OPLOT);
        if (rep < ALLY_REP && !player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("§c[Оплот] Нужно быть союзником (реп ≥ " + ALLY_REP + ", сейчас " + rep + ")."));
            return 0;
        }
        AbilityManager mgr = get(player.server);
        long rem = mgr.remaining(player.server, player.getUUID(), "oplot");
        if (rem > 0) {
            player.sendSystemMessage(Component.literal("§e[Оплот] Реанимация на перезарядке: §f" + fmt(rem)));
            return 0;
        }
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(14.0f);
        List<MobEffect> toRemove = new ArrayList<>();
        for (MobEffectInstance inst : player.getActiveEffects()) {
            ResourceLocation id = BuiltInRegistries.MOB_EFFECT.getKey(inst.getEffect());
            String key = id == null ? "" : id.toString();
            if (inst.getEffect().getCategory() == MobEffectCategory.HARMFUL
                    || key.contains("infect") || key.contains("cure") || key.contains("bleed")) {
                toRemove.add(inst.getEffect());
            }
        }
        for (MobEffect eff : toRemove) {
            player.removeEffect(eff);
        }
        player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 600, 1));
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 600, 0));
        ServerLevel level = player.serverLevel();
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, player.getX(), player.getY() + 1.1, player.getZ(), 28, 0.7, 0.9, 0.7, 0.1);
        level.playSound(null, player.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.9f, 1.25f);
        player.sendSystemMessage(Component.literal("§a[Оплот] Полевая реанимация выполнена! §7(+Реген II и Стойкость I на 30 сек)"));
        mgr.setCooldown(player.server, player.getUUID(), "oplot", OPLOT_CD_TICKS);
        return 1;
    }

    private static int useKordon(ServerPlayer player) {
        int rep = FactionData.get(player.server).getPlayerScore(player, Faction.KORDON);
        if (rep < ALLY_REP && !player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("§c[Кордон] Нужен статус союзника (реп ≥ " + ALLY_REP + ", сейчас " + rep + ")."));
            return 0;
        }
        AbilityManager mgr = get(player.server);
        long rem = mgr.remaining(player.server, player.getUUID(), "kordon");
        if (rem > 0) {
            player.sendSystemMessage(Component.literal("§e[Кордон] Авиаудар на перезарядке: §f" + fmt(rem)));
            return 0;
        }
        BlockPos target = AirstrikeManager.findTarget(player);
        if (!AirstrikeManager.callStrike(player, target, "Кордон")) {
            return 0;
        }
        mgr.setCooldown(player.server, player.getUUID(), "kordon", KORDON_CD_TICKS);
        return 1;
    }

    private static int useSterv(ServerPlayer player) {
        int rep = FactionData.get(player.server).getPlayerScore(player, Faction.STERVYATNIKI);
        if (rep < ALLY_REP && !player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("§c[Стервятники] Нужен статус союзника (реп ≥ " + ALLY_REP + ", сейчас " + rep + ")."));
            return 0;
        }
        AbilityManager mgr = get(player.server);
        long rem = mgr.remaining(player.server, player.getUUID(), "sterv");
        if (rem > 0) {
            player.sendSystemMessage(Component.literal("§e[Стервятники] Чёрный сброс на перезарядке: §f" + fmt(rem)));
            return 0;
        }
        List<ItemStack> cargo = new ArrayList<>();
        BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("tacz:ammo")).ifPresent(item -> {
            ItemStack a1 = new ItemStack(item, 48);
            a1.getOrCreateTag().putString("AmmoId", "tacz:556x45");
            cargo.add(a1);
            ItemStack a2 = new ItemStack(item, 32);
            a2.getOrCreateTag().putString("AmmoId", "tacz:762x39");
            cargo.add(a2);
        });
        BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("marbledsfirstaid:first_aid_kit"))
                .ifPresent(item -> cargo.add(new ItemStack(item, 2)));
        BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("kubejs:adrenaline_shot_enhanced"))
                .ifPresent(item -> cargo.add(new ItemStack(item, 1)));
        BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("kubejs:morphine_shot_enhanced"))
                .ifPresent(item -> cargo.add(new ItemStack(item, 1)));
        if (RANDOM.nextFloat() < 0.35f) {
            cargo.add(new ItemStack(ModItems.KEYCARD_BLUE.get(), 1));
        }
        if (RANDOM.nextFloat() < 0.12f) {
            cargo.add(new ItemStack(ModItems.KEYCARD_RED.get(), 1));
        }
        EventManager evm = EventManager.instance();
        boolean dropped = evm != null && evm.spawnMarketDrop(player.serverLevel(), player, cargo, "Чёрный сброс");
        if (!dropped) {
            for (ItemStack s : cargo) {
                if (!player.getInventory().add(s)) {
                    player.drop(s, false);
                }
            }
        }
        player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 1.15f);
        player.sendSystemMessage(Component.literal("§e[Стервятники] §fЧёрный сброс " + (dropped ? "идёт на парашюте рядом!" : "выдан на месте.")));
        mgr.setCooldown(player.server, player.getUUID(), "sterv", STERV_CD_TICKS);
        return 1;
    }

    private static String fmt(long ticks) {
        long totalSec = (ticks + 19L) / 20L;
        long min = totalSec / 60L;
        long sec = totalSec % 60L;
        return min > 0 ? (min + "м " + sec + "с") : (sec + "с");
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        CompoundTag cds = new CompoundTag();
        cooldowns.forEach(cds::putLong);
        root.put("cooldowns", cds);
        CompoundTag drDay = new CompoundTag();
        dailyRepDay.forEach((u, d) -> drDay.putInt(u.toString(), d));
        root.put("dailyRepDay", drDay);
        CompoundTag drUsed = new CompoundTag();
        dailyRepUsed.forEach((u, v) -> drUsed.putInt(u.toString(), v));
        root.put("dailyRepUsed", drUsed);
        return root;
    }

    private static AbilityManager load(CompoundTag root) {
        AbilityManager m = new AbilityManager();
        CompoundTag cds = root.getCompound("cooldowns");
        for (String k : cds.getAllKeys()) {
            m.cooldowns.put(k, cds.getLong(k));
        }
        CompoundTag drDay = root.getCompound("dailyRepDay");
        for (String k : drDay.getAllKeys()) {
            try { m.dailyRepDay.put(UUID.fromString(k), drDay.getInt(k)); } catch (IllegalArgumentException ignored) {}
        }
        CompoundTag drUsed = root.getCompound("dailyRepUsed");
        for (String k : drUsed.getAllKeys()) {
            try { m.dailyRepUsed.put(UUID.fromString(k), drUsed.getInt(k)); } catch (IllegalArgumentException ignored) {}
        }
        return m;
    }
}
