package dev.zombieworld.factions;

import dev.zombieworld.items.ModItems;
import dev.zombieworld.items.WalletItem;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.ModList;

public final class FactionNpcs {
    private static final ResourceLocation GUN = ResourceLocation.parse("tacz:modern_kinetic_gun");
    private static final double RANGE = 22;
    private final Map<Mob, UUID> targets = new WeakHashMap<>();
    private final Map<UUID, Integer> warnings = new HashMap<>();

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

    private static Faction faction(Entity npc) {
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

    public static Faction merchant(Entity npc) {
        if (!isHumanoid(npc) || !npc.isAlive()) {
            return null;
        }
        Faction faction = faction(npc);
        if (faction == null || faction == Faction.BLACK_DAWN) {
            return null;
        }
        if (npc.getTags().contains("zw_shop") || npc.getTags().contains("zw_shop_" + faction.id())) {
            return faction;
        }
        String name = name(npc);
        if (name.contains("охранник")) {
            return null;
        }
        return switch (faction) {
            case OPLOT -> hasName(name, "карп", "соколов", "лавров") ? faction : null;
            case KORDON -> hasName(name, "лавров", "климов", "шрам") ? faction : null;
            case STERVYATNIKI -> hasName(name, "ворон", "ржавый") ? faction : null;
            case BLACK_DAWN -> null;
        };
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

    public void tick(TickEvent.ServerTickEvent event) {
        int now = event.getServer().getTickCount();
        if (event.phase != TickEvent.Phase.END || now % 35 != 0) {
            return;
        }
        FactionData reputation = FactionData.get(event.getServer());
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
                    mob -> mob.isAlive() && isEasyNpc(mob) && armed(mob)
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

    public void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        warnings.remove(event.getEntity().getUUID());
    }

    public void serverStopping(ServerStoppingEvent event) {
        warnings.clear();
        targets.clear();
    }

    public static void drops(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof Mob npc) || !(npc.level() instanceof ServerLevel level)
                || !isEasyNpc(npc)) {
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
        boolean elite = npc.getMaxHealth() >= 80 || name(npc).contains("элитный боец чр");
        var random = npc.getRandom();
        int cash = elite ? 100 + random.nextInt(101) : 20 + random.nextInt(61);
        WalletItem.issueBills(cash, stack -> addDrop(event, npc, stack));
        var ammo = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("tacz:ammo"));
        ammo.ifPresent(item -> {
            var stack = new ItemStack(item, elite ? 16 + random.nextInt(17) : 8 + random.nextInt(13));
            stack.getOrCreateTag().putString("AmmoId", elite || random.nextBoolean() ? "tacz:556x45" : "tacz:9mm");
            addDrop(event, npc, stack);
        });
        if (!elite && random.nextFloat() < 0.30f) {
            String path = random.nextBoolean() ? "bandages" : "first_aid_kit";
            BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath("marbledsfirstaid", path))
                    .ifPresent(item -> addDrop(event, npc, new ItemStack(item)));
        }
        if (random.nextFloat() < (elite ? 0.45f : 0.15f)) {
            addDrop(event, npc, new ItemStack(ModItems.KEYCARD_BLUE.get()));
        }
        if (elite && random.nextFloat() < 0.25f) {
            addDrop(event, npc, new ItemStack(ModItems.KEYCARD_RED.get()));
        }
    }

    private static void addDrop(LivingDropsEvent event, Mob npc, ItemStack stack) {
        var drop = new ItemEntity(npc.level(), npc.getX(), npc.getY() + 0.25, npc.getZ(), stack);
        drop.setDefaultPickUpDelay();
        event.getDrops().add(drop);
    }
}
