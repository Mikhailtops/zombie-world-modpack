package dev.zombieworld.factions;

import dev.zombieworld.items.ModItems;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.patrols.EasyNpcSpawner;
import dev.zombieworld.patrols.PatrolManager;
import dev.zombieworld.zones.ZoneManager;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.ModList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public final class FactionNpcs {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final ResourceLocation GUN = ResourceLocation.parse("tacz:modern_kinetic_gun");
    private static final double RANGE = 22;
    private static final double SQUAD_CALLOUT_RANGE = 22;
    private final Map<Mob, UUID> targets = new WeakHashMap<>();
    private final Map<UUID, Integer> warnings = new HashMap<>();
    private final Map<UUID, Integer> strafeDir = new HashMap<>();
    private final Map<UUID, Integer> strafeNextSwitch = new HashMap<>();
    private final Map<Mob, Retaliation> retaliation = new WeakHashMap<>();
    private final Map<UUID, Mob> roamingBandits = new HashMap<>();
    private final Map<GreetingKey, Integer> greetings = new HashMap<>();
    private static FactionNpcs instance;
    private record Retaliation(UUID player, int expires) {}
    private record GreetingKey(UUID player, UUID npc) {}

    public FactionNpcs() {
        instance = this;
    }

    private enum Greeting {
        VOLKOV("волков", "[Волков] Добро пожаловать в Оплот.", "voice_oplot_greet"),
        SOKOLOV("соколов", "[Соколов] Нужна медицинская помощь?", "voice_oplot_medic"),
        GROMOV("громов", "[Громов] На Кордоне держите оружие опущенным.", "voice_kordon_halt"),
        VORON("ворон", "[Ворон] Привет. Что ищешь?", "voice_sterv_greet");

        final String surname;
        final String message;
        final SoundEvent sound;

        Greeting(String surname, String message, String sound) {
            this.surname = surname;
            this.message = message;
            this.sound = SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath("zombieworld", sound));
        }

        static Greeting forNpc(Entity npc) {
            if (!isHumanoid(npc)) {
                return null;
            }
            String name = FactionNpcs.name(npc);
            for (Greeting greeting : values()) {
                if (name.contains(greeting.surname)) {
                    return greeting;
                }
            }
            return null;
        }
    }

    private record GreetingActions(Method has, Method getSet, Method set, Object trigger, Object empty) {
        private static GreetingActions api;
        private static boolean resolved;

        static void suppress(Entity npc) {
            if (!resolved) {
                resolved = true;
                try {
                    Class<?> capability = Class.forName("de.markusbordihn.easynpc.entity.easynpc.data.ActionEventDataCapable");
                    Method getSet = capability.getMethod("getActionEventSet");
                    for (Method setter : getSet.getReturnType().getMethods()) {
                        if (setter.getName().equals("setActionEvent") && setter.getParameterCount() == 2) {
                            Class<?> trigger = setter.getParameterTypes()[0];
                            api = new GreetingActions(capability.getMethod("hasActionEvent", trigger), getSet, setter,
                                    trigger.getField("ON_DISTANCE_CLOSE").get(null),
                                    setter.getParameterTypes()[1].getConstructor().newInstance());
                            break;
                        }
                    }
                } catch (ReflectiveOperationException | LinkageError failure) {
                    LOGGER.warn("Could not suppress Easy NPC distance greetings", failure);
                }
            }
            if (api == null || !api.has.getDeclaringClass().isInstance(npc)) {
                return;
            }
            try {
                if ((boolean) api.has.invoke(npc, api.trigger)) {
                    api.set.invoke(api.getSet.invoke(npc), api.trigger, api.empty);
                }
            } catch (ReflectiveOperationException | LinkageError failure) {
                LOGGER.warn("Could not disable Easy NPC distance greetings", failure);
                api = null;
            }
        }
    }

    private static final class EasyNpcApi {
        private static final Method FACTION = find();

        private static Method find() {
            if (ModList.get().isLoaded("easy_npc")) {
                try {
                    return Class.forName("de.markusbordihn.easynpc.entity.easynpc.data.FactionDataCapable")
                            .getMethod("getFactionName");
                } catch (ReflectiveOperationException | LinkageError unavailable) {
                    return null;
                }
            }
            return null;
        }
    }

    private static boolean isHumanoid(Entity entity) {
        if (!(entity instanceof Mob)) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return id.getNamespace().equals("easy_npc")
                && (id.getPath().equals("humanoid") || id.getPath().equals("humanoid_slim"));
    }

    private static boolean isEasyNpc(Entity entity) {
        return entity instanceof Mob
                && BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace().equals("easy_npc");
    }

    public static Faction faction(Entity npc) {
        String raw = npc.getPersistentData().getString("FactionName");
        if (raw.isBlank()) {
            Method method = EasyNpcApi.FACTION;
            if (method != null && method.getDeclaringClass().isInstance(npc)) {
                try {
                    String name = (String) method.invoke(npc);
                    return name == null ? null : Faction.byId(name.strip());
                } catch (ReflectiveOperationException ignored) {
                    // Older Easy NPC versions may only expose the saved faction tag.
                }
            }
            raw = npc.saveWithoutId(new CompoundTag()).getString("FactionName");
        }
        return raw == null || raw.isBlank() ? null : Faction.byId(raw.strip());
    }

    public record Merchant(Faction faction, String catalog) {}

    private record ShopRole(Faction faction, String catalog, String surname) {}

    private static final java.util.List<ShopRole> SHOP_ROLES = java.util.List.of(
            new ShopRole(Faction.OPLOT, "oplot_karp", "карп"),
            new ShopRole(Faction.OPLOT, "oplot_sokolov", "соколов"),
            new ShopRole(Faction.OPLOT, "oplot_lavrov", "лавров"),
            new ShopRole(Faction.KORDON, "kordon_klimov", "климов"),
            new ShopRole(Faction.KORDON, "kordon_shram", "шрам"));

    public static Merchant merchant(Entity npc) {
        if (!isHumanoid(npc) || !npc.isAlive()) {
            return null;
        }
        Faction faction = faction(npc);
        if (faction == null || faction == Faction.BLACK_DAWN) {
            return null;
        }
        String name = name(npc);
        for (var role : SHOP_ROLES) {
            if (role.faction() == faction && (npc.getTags().contains("zw_shop_" + role.catalog())
                    || !name.contains("охранник") && name.contains(role.surname()))) {
                return new Merchant(faction, role.catalog());
            }
        }
        boolean tagged = npc.getTags().contains("zw_shop") || npc.getTags().contains("zw_shop_" + faction.id());
        boolean named = !name.contains("охранник") && (faction == Faction.STERVYATNIKI && hasName(name, "ворон", "ржавый")
                || faction == Faction.KORDON && name.contains("лавров"));
        return tagged || named ? new Merchant(faction, faction.id()) : null;
    }

    public static boolean keepDefaultDialogue(Entity npc) {
        String name = name(npc);
        return npc.getTags().contains("zw_shop_dialogue")
                || hasName(name, "смотрящий", "лидер", "генерал", "командир", "охранник");
    }

    private static boolean hasName(String name, String... parts) {
        for (String part : parts) {
            if (name.contains(part)) {
                return true;
            }
        }
        return false;
    }

    private static String name(Entity npc) {
        var custom = npc.getCustomName();
        return custom == null ? "" : custom.getString().toLowerCase(Locale.ROOT);
    }

    private static boolean armed(Mob npc) {
        return GUN.equals(BuiltInRegistries.ITEM.getKey(npc.getMainHandItem().getItem()));
    }

    private static boolean playable(ServerPlayer player) {
        return player.isAlive() && !player.isCreative() && !player.isSpectator();
    }

    public void onHurt(LivingHurtEvent event) {
        if (!(event.getEntity() instanceof Mob victim) || !(victim.level() instanceof ServerLevel level)
                || !isEasyNpc(victim) || !armed(victim) && !roaming(victim)) {
            return;
        }
        if (!(event.getSource().getEntity() instanceof LivingEntity attacker) || !attacker.isAlive() || attacker == victim) {
            return;
        }
        if (attacker instanceof ServerPlayer player && !playable(player)) {
            return;
        }
        if (roaming(victim) && attacker instanceof ServerPlayer player) {
            retaliation.put(victim, new Retaliation(player.getUUID(), level.getServer().getTickCount() + 400));
        }
        Faction faction = faction(victim);
        if (faction == null) {
            return;
        }
        // Squad callout: nearby armed allies of the same faction respond to the attacker.
        if (attacker instanceof Mob attackerMob && faction(attackerMob) == faction) {
            return;
        }
        victim.setTarget(attacker);
        var allies = victim.level().getEntitiesOfClass(Mob.class, victim.getBoundingBox().inflate(SQUAD_CALLOUT_RANGE),
                mob -> mob != victim && mob.isAlive() && isEasyNpc(mob) && armed(mob)
                        && roaming(mob) == roaming(victim)
                        && mob.getPersistentData().getInt(EasyNpcSpawner.GUARD_ID)
                        == victim.getPersistentData().getInt(EasyNpcSpawner.GUARD_ID)
                        && mob.distanceToSqr(victim) <= SQUAD_CALLOUT_RANGE * SQUAD_CALLOUT_RANGE
                        && faction(mob) == faction);
        for (Mob ally : allies) {
            LivingEntity cur = ally.getTarget();
            if (ally.getSensing().hasLineOfSight(attacker) && (cur == null || !cur.isAlive()
                    || ally.distanceToSqr(attacker) < ally.distanceToSqr(cur) * 0.75)) {
                ally.setTarget(attacker);
            }
        }
    }

    public void tick(TickEvent.ServerTickEvent event) {
        int now = event.getServer().getTickCount();
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (now % 8 == 0) {
            tickTacticalMovement(event, now);
        }
        if (now % 35 != 0) {
            return;
        }
        FactionData reputation = FactionData.get(event.getServer());
        tickRoamingBandits(reputation, now);
        tickGreetings(event.getServer(), now);
        Map<Mob, ServerPlayer> nearest = new HashMap<>();
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            if (!playable(player)) {
                continue;
            }
            boolean oplot = reputation.getPlayerScore(player, Faction.OPLOT) < -30;
            boolean kordon = reputation.getPlayerScore(player, Faction.KORDON) < -30;
            boolean sterv = reputation.getPlayerScore(player, Faction.STERVYATNIKI) < -30;
            if (!oplot && !kordon && !sterv) {
                continue;
            }
            for (Mob npc : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(RANGE),
                    mob -> mob.isAlive() && isEasyNpc(mob) && armed(mob) && !roaming(mob)
                            && mob.distanceToSqr(player) <= RANGE * RANGE)) {
                Faction faction = faction(npc);
                if ((faction == Faction.OPLOT && oplot) || (faction == Faction.KORDON && kordon)
                        || (faction == Faction.STERVYATNIKI && sterv)) {
                    ServerPlayer old = nearest.get(npc);
                    if (old == null || npc.distanceToSqr(player) < npc.distanceToSqr(old)) {
                        nearest.put(npc, player);
                    }
                }
            }
        }
        targets.entrySet().removeIf(entry -> {
            Mob npc = entry.getKey();
            if (nearest.containsKey(npc)) {
                return false;
            }
            if (npc.getTarget() instanceof ServerPlayer player && player.getUUID().equals(entry.getValue())) {
                npc.setTarget(null);
            }
            return true;
        });
        nearest.forEach((npc, player) -> {
            if (npc.getTarget() != player) {
                npc.setTarget(player);
            }
            if (npc.getTarget() == player) {
                targets.put(npc, player.getUUID());
                Integer last = warnings.get(player.getUUID());
                if (last == null || now - last >= 400) {
                    warnings.put(player.getUUID(), now);
                    Faction faction = faction(npc);
                    if (faction != null) {
                        player.sendSystemMessage(Component.literal("[" + faction.displayName()
                                + "] Замечен нарушитель! Огонь!"));
                    }
                }
            }
        });
    }

    private static boolean roaming(Entity npc) {
        return npc.getTags().contains(EasyNpcSpawner.ROAMING_BANDIT);
    }

    public void protectFriendlyBanditTarget(LivingChangeTargetEvent event) {
        if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)
                || !roaming(mob) || !isEasyNpc(mob) || !(event.getNewTarget() instanceof ServerPlayer player)) {
            return;
        }
        int threshold = PatrolManager.instance().config().roamingBanditFriendlyRep();
        if (!playable(player) || FactionData.get(level.getServer()).getPlayerScore(player, Faction.STERVYATNIKI) >= threshold
                && !retaliating(mob, player, level.getServer().getTickCount())) {
            event.setCanceled(true);
        }
    }

    private boolean retaliating(Mob mob, ServerPlayer player, int now) {
        var attack = retaliation.get(mob);
        return attack != null && attack.expires() > now && attack.player().equals(player.getUUID());
    }

    public static void trackSpawnedBandit(Mob mob) {
        if (instance != null && mob.level() instanceof ServerLevel && mob.isAlive() && roaming(mob) && isEasyNpc(mob)) {
            instance.roamingBandits.put(mob.getUUID(), mob);
        }
    }

    public void entityJoined(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof Mob mob) {
            trackSpawnedBandit(mob);
            if (Greeting.forNpc(mob) != null) {
                GreetingActions.suppress(mob);
            }
        }
    }

    public void entityLeft(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof Mob mob) {
            roamingBandits.remove(mob.getUUID(), mob);
        }
    }

    public void onRoamingDeath(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel)) {
            return;
        }
        LivingEntity victim = event.getEntity();
        boolean wasBandit = roaming(victim);
        roamingBandits.remove(victim.getUUID(), victim);
        roamingDeath(event);

        // Reward players for fighting Black Dawn and roaming bandits in the city (daily capped).
        if (isEasyNpc(victim) && event.getSource().getEntity() instanceof ServerPlayer player) {
            var abilities = dev.zombieworld.abilities.AbilityManager.get(player.server);
            if (wasBandit) {
                int k = abilities.grantDailyRep(player.server, player, Faction.KORDON, 2);
                int o = abilities.grantDailyRep(player.server, player, Faction.OPLOT, 1);
                if (k > 0 || o > 0) {
                    player.sendSystemMessage(Component.literal("§7[Репутация] §9Кордон +2 (" + k + ")§7, §aОплот +1 (" + o + ")"));
                }
            } else if (faction(victim) == Faction.BLACK_DAWN) {
                boolean heavy = victim.getMaxHealth() >= 80;
                int dk = heavy ? 8 : 3;
                int doplot = heavy ? 5 : 2;
                int k = abilities.grantDailyRep(player.server, player, Faction.KORDON, dk);
                int o = abilities.grantDailyRep(player.server, player, Faction.OPLOT, doplot);
                if (k > 0 || o > 0) {
                    player.sendSystemMessage(Component.literal("§7[Репутация] §9Кордон +" + dk + " (" + k + ")§7, §aОплот +" + doplot + " (" + o + ")"));
                }
            }
        }
    }

    private void tickGreetings(MinecraftServer server, int now) {
        greetings.values().removeIf(expiry -> expiry <= now);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ServerLevel level = player.serverLevel();
            if (!player.isAlive() || player.isSpectator() || !level.dimension().location().equals(ZoneManager.CITY_ID)) {
                continue;
            }
            for (Mob npc : level.getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(8),
                    mob -> mob.isAlive() && isHumanoid(mob) && mob.distanceToSqr(player) <= 64)) {
                Greeting greeting = Greeting.forNpc(npc);
                if (greeting == null) {
                    continue;
                }
                GreetingActions.suppress(npc);
                if (player.hasLineOfSight(npc)
                        && greetings.putIfAbsent(new GreetingKey(player.getUUID(), npc.getUUID()), now + 3600) == null) {
                    player.sendSystemMessage(Component.literal(greeting.message));
                    player.playNotifySound(greeting.sound, SoundSource.VOICE, 0.8f, 1.0f);
                }
            }
        }
    }

    private void tickRoamingBandits(FactionData reputation, int now) {
        int friendly = PatrolManager.instance().config().roamingBanditFriendlyRep();
        retaliation.entrySet().removeIf(entry -> entry.getKey().isRemoved() || now >= entry.getValue().expires());
        var iterator = roamingBandits.values().iterator();
        while (iterator.hasNext()) {
            Mob mob = iterator.next();
            if (!(mob.level() instanceof ServerLevel level) || !roaming(mob) || !mob.isAlive()) {
                iterator.remove();
                continue;
            }
            LivingEntity nearest = null;
            double rangeSq = 24 * 24;
            for (ServerPlayer player : level.players()) {
                double distance = mob.distanceToSqr(player);
                if (distance <= rangeSq && playable(player)
                        && (reputation.getPlayerScore(player, Faction.STERVYATNIKI) < friendly
                        || retaliating(mob, player, now))) {
                    nearest = player;
                    rangeSq = distance;
                }
            }
            for (Mob other : level.getEntitiesOfClass(Mob.class, mob.getBoundingBox().inflate(24),
                    target -> target != mob && target.isAlive() && isEasyNpc(target))) {
                double distance = mob.distanceToSqr(other);
                if (distance <= rangeSq) {
                    Faction faction = faction(other);
                    if (faction == Faction.OPLOT || faction == Faction.KORDON || faction == Faction.BLACK_DAWN) {
                        nearest = other;
                        rangeSq = distance;
                    }
                }
            }
            if (mob.getTarget() != nearest) {
                mob.setTarget(nearest);
            }
        }
    }

    public void serverStarted(ServerStartedEvent event) {
        ensureEasyNpcFactions(event.getServer());
    }

    /**
     * Registers all Zombie World factions in Easy NPC's FactionData registry.
     * Without this, Easy NPC's FactionDataCapable#applyFactionToScoreboard wipes
     * FactionName back to "" on every spawned NPC.
     */
    private static void ensureEasyNpcFactions(MinecraftServer server) {
        if (!ModList.get().isLoaded("easy_npc")) {
            return;
        }
        try {
            Class<?> cls = Class.forName("de.markusbordihn.easynpc.data.saveddata.FactionData");
            Method init = cls.getMethod("init", MinecraftServer.class);
            init.invoke(null, server);
            Object data = cls.getMethod("get", MinecraftServer.class).invoke(null, server);
            Method hasFaction = cls.getMethod("hasFaction", String.class);
            Method createFaction = cls.getMethod("createFaction", String.class);
            Method setColor = cls.getMethod("setFactionColor", String.class, ChatFormatting.class);
            Method addHostile = cls.getMethod("addHostileFaction", String.class, String.class);

            Map<String, ChatFormatting> colors = Map.of(
                    Faction.OPLOT.id(), ChatFormatting.GREEN,
                    Faction.KORDON.id(), ChatFormatting.BLUE,
                    Faction.STERVYATNIKI.id(), ChatFormatting.GOLD,
                    Faction.BLACK_DAWN.id(), ChatFormatting.RED
            );
            int created = 0;
            for (var entry : colors.entrySet()) {
                if (!(boolean) hasFaction.invoke(data, entry.getKey())) {
                    createFaction.invoke(data, entry.getKey());
                    setColor.invoke(data, entry.getKey(), entry.getValue());
                    created++;
                }
            }
            String bd = Faction.BLACK_DAWN.id();
            for (Faction friendly : new Faction[]{Faction.OPLOT, Faction.KORDON, Faction.STERVYATNIKI}) {
                addHostile.invoke(data, bd, friendly.id());
                addHostile.invoke(data, friendly.id(), bd);
            }
            LOGGER.info("Easy NPC factions ready (created {} new; total 4 Zombie World factions registered).", created);
        } catch (ReflectiveOperationException | LinkageError ex) {
            LOGGER.warn("Could not register factions in Easy NPC FactionData: {}", ex.toString());
        }
    }

    private void tickTacticalMovement(TickEvent.ServerTickEvent event, int now) {
        // Lightweight strafe, spacing, and wounded fallback around players for armed Easy NPCs.
        // Only updates MoveControl.strafe (never hijacks LookControl or shooting goals).
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            var level = player.serverLevel();
            if (ZoneManager.isSafe(level, player.blockPosition())) {
                continue;
            }
            var nearby = level.getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(32),
                    mob -> mob.isAlive() && isEasyNpc(mob) && armed(mob) && mob.getTarget() != null);
            for (Mob mob : nearby) {
                if (!seen.add(mob.getUUID())) {
                    continue;
                }
                LivingEntity target = mob.getTarget();
                if (target == null || !target.isAlive()
                        || target instanceof ServerPlayer && ZoneManager.isSafe(level, target.blockPosition())
                        || !mob.getSensing().hasLineOfSight(target)) {
                    continue;
                }
                double distSq = mob.distanceToSqr(target);
                if (distSq > 36 * 36) {
                    continue;
                }
                double dist = Math.sqrt(distSq);
                String gunId = "";
                CompoundTag tag = mob.getMainHandItem().getTag();
                if (tag != null) {
                    gunId = tag.getString("GunId");
                }
                double minDist;
                double maxDist;
                if (gunId.contains("db_short")) {
                    minDist = 4.0;
                    maxDist = 9.0;
                } else if (gunId.contains("mp5") || gunId.contains("uzi") || gunId.contains("m1911")) {
                    minDist = 7.5;
                    maxDist = 15.5;
                } else {
                    minDist = 11.5;
                    maxDist = 23.0;
                }
                boolean heavy = mob.getMaxHealth() >= 80;
                boolean wounded = !heavy && mob.getHealth() / mob.getMaxHealth() < 0.35f;

                UUID id = mob.getUUID();
                int nextSwitch = strafeNextSwitch.getOrDefault(id, 0);
                int dir = strafeDir.getOrDefault(id, (id.hashCode() & 1) == 0 ? 1 : -1);
                if (now >= nextSwitch) {
                    dir = mob.getRandom().nextFloat() < 0.65f ? -dir : dir;
                    strafeDir.put(id, dir);
                    strafeNextSwitch.put(id, now + 24 + mob.getRandom().nextInt(22));
                }

                float fwd = 0f;
                float side = (wounded ? 0.85f : (heavy ? 0.45f : 0.68f)) * dir;
                if (wounded && dist < maxDist + 4.0) {
                    fwd = -0.75f;
                } else if (dist < minDist) {
                    fwd = heavy ? -0.15f : -0.60f;
                } else if (dist > maxDist) {
                    fwd = heavy ? 0.45f : 0.55f;
                }
                if (fwd != 0f || side != 0f) {
                    mob.getMoveControl().strafe(fwd, side);
                }
            }
        }
        if (now % 240 == 0) {
            strafeDir.keySet().retainAll(seen);
            strafeNextSwitch.keySet().retainAll(seen);
        }
    }

    public void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        warnings.remove(event.getEntity().getUUID());
    }

    public void serverStopping(ServerStoppingEvent event) {
        warnings.clear();
        targets.clear();
        strafeDir.clear();
        strafeNextSwitch.clear();
        retaliation.clear();
        roamingBandits.clear();
        greetings.clear();
    }

    public static void roamingDeath(LivingDeathEvent event) {
        if (roaming(event.getEntity()) && isEasyNpc(event.getEntity())
                && event.getSource().getEntity() instanceof ServerPlayer player) {
            int penalty = PatrolManager.instance().config().banditKillsRepPenalty();
            if (penalty > 0) {
                int score = FactionData.get(player.server).addScore(player.getStringUUID(), Faction.STERVYATNIKI, -penalty);
                player.sendSystemMessage(Component.literal("[Стервятники] Репутация −" + penalty + " (" + score + ")."));
            }
        }
    }

    public static void drops(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof Mob npc) || !(npc.level() instanceof ServerLevel level)
                || !isEasyNpc(npc)) {
            return;
        }
        if (roaming(npc)) {
            event.getDrops().clear();
            if (level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT)) {
                banditDrops(event, npc);
            }
            return;
        }
        Faction faction = faction(npc);
        if (faction != Faction.BLACK_DAWN) {
            if (faction != null && (armed(npc) || npc.getTags().contains("zw_guard")
                    || name(npc).contains("охранник"))) {
                event.getDrops().clear();
            }
            return;
        }
        event.getDrops().clear();
        if (!level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT)) {
            return;
        }
        String lowerName = name(npc);
        double maxHp = npc.getMaxHealth();
        int tier;
        if (maxHp >= 80 || lowerName.contains("элитный боец чр")) {
            tier = 4; // Juggernaut / Heavy Elite (90 HP)
        } else if (maxHp >= 54 || lowerName.contains("призрак чр") || lowerName.contains("чистильщик чр")) {
            tier = 3; // Ghost / Reaper (55-56 HP)
        } else if (maxHp >= 49 || lowerName.contains("штурмовик чр")) {
            tier = 2; // Assault Trooper (50 HP)
        } else {
            tier = 1; // Scout / Rifleman (46 HP)
        }
        var random = npc.getRandom();
        int cash = switch (tier) {
            case 4 -> 100 + random.nextInt(101); // $100-$200
            case 3 -> 45 + random.nextInt(46);   // $45-$90
            case 2 -> 25 + random.nextInt(36);   // $25-$60
            default -> 15 + random.nextInt(26);  // $15-$40
        };
        WalletItem.issueBills(cash, stack -> addDrop(event, npc, stack));
        var ammo = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("tacz:ammo"));
        ammo.ifPresent(item -> {
            int count = switch (tier) {
                case 4 -> 16 + random.nextInt(17); // 16-32
                case 3 -> 12 + random.nextInt(11); // 12-22
                case 2 -> 10 + random.nextInt(9);  // 10-18
                default -> 6 + random.nextInt(7);  // 6-12
            };
            String ammoId = switch (tier) {
                case 4 -> "tacz:556x45";
                case 3 -> random.nextFloat() < 0.70f ? "tacz:556x45" : "tacz:9mm";
                case 2 -> random.nextBoolean() ? "tacz:556x45" : "tacz:9mm";
                default -> random.nextFloat() < 0.35f ? "tacz:556x45" : "tacz:9mm";
            };
            var stack = new ItemStack(item, count);
            stack.getOrCreateTag().putString("AmmoId", ammoId);
            addDrop(event, npc, stack);
        });
        float medChance = switch (tier) {
            case 4 -> 0.50f;
            case 3 -> 0.35f;
            case 2 -> 0.30f;
            default -> 0.25f;
        };
        if (random.nextFloat() < medChance) {
            String path = switch (tier) {
                case 4, 3 -> "first_aid_kit";
                case 2 -> random.nextBoolean() ? "bandages" : "first_aid_kit";
                default -> "bandages";
            };
            BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath("marbledsfirstaid", path))
                    .ifPresent(item -> addDrop(event, npc, new ItemStack(item)));
        }
        float blueChance = switch (tier) {
            case 4 -> 0.45f;
            case 3 -> 0.25f;
            case 2 -> 0.15f;
            default -> 0.10f;
        };
        if (random.nextFloat() < blueChance) {
            addDrop(event, npc, new ItemStack(ModItems.KEYCARD_BLUE.get()));
        }
        float redChance = switch (tier) {
            case 4 -> 0.25f;
            case 3 -> 0.08f;
            default -> 0f;
        };
        if (redChance > 0f && random.nextFloat() < redChance) {
            addDrop(event, npc, new ItemStack(ModItems.KEYCARD_RED.get()));
        }
    }

    private static void banditDrops(LivingDropsEvent event, Mob npc) {
        var random = npc.getRandom();
        WalletItem.issueBills(10 + random.nextInt(26), stack -> addDrop(event, npc, stack));
        BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("tacz:ammo")).ifPresent(item -> {
            var stack = new ItemStack(item, 6 + random.nextInt(7));
            stack.getOrCreateTag().putString("AmmoId", random.nextBoolean() ? "tacz:9mm" : "tacz:12g");
            addDrop(event, npc, stack);
        });
        if (random.nextFloat() < 0.25f) {
            BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("marbledsfirstaid:bandages"))
                    .ifPresent(item -> addDrop(event, npc, new ItemStack(item)));
        }
        if (random.nextFloat() < 0.10f) {
            addDrop(event, npc, new ItemStack(ModItems.KEYCARD_GREEN.get()));
        }
    }

    private static void addDrop(LivingDropsEvent event, Mob npc, ItemStack stack) {
        var drop = new ItemEntity(npc.level(), npc.getX(), npc.getY() + 0.25, npc.getZ(), stack);
        drop.setDefaultPickUpDelay();
        event.getDrops().add(drop);
    }
}
