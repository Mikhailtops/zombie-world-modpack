package dev.zombieworld.skills;

import dev.zombieworld.events.EventData;
import dev.zombieworld.events.EventType;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionNpcs;
import dev.zombieworld.skills.SkillsData.Cooldown;
import dev.zombieworld.zones.ZoneManager;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;

public final class SkillCombat {
    private static final double QUIET_DISTANCE_SQUARED = 14 * 14;
    private static final Map<UUID, Mark> marks = new HashMap<>();
    private record Mark(UUID owner, long expires) {}

    private SkillCombat() {}

    private static boolean zombie(LivingEntity entity) {
        var type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return entity instanceof Zombie
                || (type.getNamespace().equals("zombies_plus") || type.getNamespace().equals("mutantmonsters"))
                    && type.getPath().contains("zombie");
    }

    private static boolean elite(LivingEntity entity) {
        var data = entity.getPersistentData();
        return data.getBoolean("zw_elite") || data.getInt("zw_zone_elite") > 0 || data.getInt("zw_elite_tier") > 0;
    }

    private static boolean bandit(LivingEntity entity) {
        return entity.getTags().contains("zw_roaming_bandit");
    }

    private static boolean dawn(LivingEntity entity) {
        return entity instanceof Mob && BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace().equals("easy_npc")
                && FactionNpcs.faction(entity) == Faction.BLACK_DAWN;
    }

    private static boolean enemy(LivingEntity entity) {
        return zombie(entity) || bandit(entity) || dawn(entity);
    }

    public static void hurt(LivingHurtEvent event) {
        if (event.getEntity().level().isClientSide || event.getAmount() <= 0) {
            return;
        }
        LivingEntity victim = event.getEntity();
        Entity source = event.getSource().getEntity();
        if (source instanceof ServerPlayer player && Skills.playable(player)) {
            if (victim instanceof ServerPlayer other) {
                SkillAllies.recordPvp(player, other);
            } else if (enemy(victim)) {
                int assault = Skills.level(player, SkillBranch.ASSAULT);
                if (assault > 0) {
                    event.setAmount(event.getAmount() * (1 + assault * 0.0125f));
                }
                int scout = Skills.level(player, SkillBranch.SCOUT);
                if (scout > 0 && !event.getSource().is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) {
                    double distance = player.distanceToSqr(victim);
                    int percent = distance >= 18 * 18 ? scout * 2 : 0;
                    if (scout >= 4 && distance >= 12 * 12 && victim.getHealth() >= victim.getMaxHealth() * 0.95f
                            && Skills.ready(player, Cooldown.SNIPER)) {
                        percent = Math.min(25, percent + 20);
                        Skills.cooldown(player, Cooldown.SNIPER, 4);
                    }
                    event.setAmount(event.getAmount() * (1 + percent / 100f));
                }
            }
        }
        if (victim instanceof ServerPlayer player && Skills.playable(player)) {
            int medic = Skills.level(player, SkillBranch.MEDIC);
            if (medic > 0 && event.getSource().is(DamageTypes.FALL)) {
                event.setAmount(event.getAmount() * (1 - medic * 0.025f));
            }
            if (Skills.level(player, SkillBranch.ASSAULT) >= 6 && source instanceof LivingEntity attacker
                    && attacker.distanceToSqr(player) < 100 && (zombie(attacker) && elite(attacker) || bandit(attacker) || dawn(attacker))) {
                event.setAmount(event.getAmount() * 0.9f);
            }
        }
    }

    public static void damaged(LivingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && Skills.playable(player)
                && Skills.level(player, SkillBranch.ASSAULT) == 8 && event.getAmount() > 0
                && Skills.ready(player, Cooldown.ADRENALINE)) {
            float after = player.getHealth() - event.getAmount();
            if (after > 0 && after < player.getMaxHealth() * 0.30f) {
                Skills.cooldown(player, Cooldown.ADRENALINE, 90);
                player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 80, 0));
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 80, 0));
            }
        }
    }

    public static void secondChance(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !player.isCreative() && !player.isSpectator()
                && Skills.level(player, SkillBranch.MEDIC) == 8 && Skills.ready(player, Cooldown.SECOND_CHANCE)
                && !event.getSource().is(DamageTypes.FELL_OUT_OF_WORLD) && !event.getSource().is(DamageTypes.GENERIC_KILL)) {
            event.setCanceled(true);
            player.setHealth(2);
            player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 40, 1));
            Skills.cooldown(player, Cooldown.SECOND_CHANCE, 600);
            player.playNotifySound(SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.65f, 1.1f);
            player.displayClientMessage(Component.translatable("skill.zombieworld.second_chance"), true);
        }
    }

    public static void killed(LivingDeathEvent event) {
        if (event.getEntity().level().isClientSide) {
            return;
        }
        LivingEntity victim = event.getEntity();
        Mark mark = marks.remove(victim.getUUID());
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || !Skills.playable(player) || !enemy(victim)) {
            return;
        }
        boolean zombie = zombie(victim);
        boolean elite = elite(victim);
        boolean dawn = dawn(victim);
        boolean bandit = bandit(victim);
        if (Skills.level(player, SkillBranch.ASSAULT) > 0) {
            int amount = dawn ? 35 : bandit ? 20 : elite ? 25 : 10;
            if (zombie && victim.level().dimension().location().equals(ZoneManager.CITY_ID)) {
                var tier = ZoneManager.tierAt(player.server, victim.getBlockX(), victim.getBlockZ());
                amount = switch (tier) {
                    case T2 -> Math.round(amount * 1.3f);
                    case T3 -> Math.round(amount * 1.6f);
                    default -> amount;
                };
            }
            int assault = Skills.level(player, SkillBranch.ASSAULT);
            Skills.award(player, SkillBranch.ASSAULT, amount);
            if (assault >= 4 && Skills.ready(player, Cooldown.COURAGE)) {
                Skills.cooldown(player, Cooldown.COURAGE, 7);
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 60, 0));
            }
        }
        int scout = player.distanceToSqr(victim) >= 18 * 18 ? (elite || dawn ? 35 : 18) : 0;
        if (bandit || dawn) {
            scout += 15;
        }
        if (mark != null && mark.expires() > Skills.now(player)) {
            var owner = player.server.getPlayerList().getPlayer(mark.owner());
            if (owner != null && SkillAllies.allied(owner, player)) {
                Skills.award(owner, SkillBranch.SCOUT, 12);
                scout += 12;
            }
        }
        Skills.award(player, SkillBranch.SCOUT, scout);
    }

    public static void markTarget(ServerPlayer player) {
        if (!Skills.playable(player) || Skills.level(player, SkillBranch.SCOUT) < 4 || !Skills.ready(player, Cooldown.MARK)) {
            return;
        }
        Vec3 origin = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        var obstruction = player.pick(48, 1, false);
        Vec3 end = obstruction.getType() == HitResult.Type.MISS ? origin.add(look.scale(48)) : obstruction.getLocation();
        var hit = ProjectileUtil.getEntityHitResult(player, origin, end,
                player.getBoundingBox().expandTowards(end.subtract(origin)).inflate(1),
                candidate -> candidate instanceof LivingEntity living && living.isAlive() && candidate.isPickable() && enemy(living),
                origin.distanceToSqr(end));
        if (hit == null || !(hit.getEntity() instanceof LivingEntity target)) {
            return;
        }
        long now = Skills.now(player);
        var existing = marks.get(target.getUUID());
        if (existing != null && existing.expires() > now) {
            return;
        }
        marks.put(target.getUUID(), new Mark(player.getUUID(), now + 300));
        Skills.cooldown(player, Cooldown.MARK, 15);
        target.addEffect(new MobEffectInstance(MobEffects.GLOWING, 300, 0, false, false, true));
        player.playNotifySound(SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 0.75f, 1.4f);
    }

    public static void changeTarget(LivingChangeTargetEvent event) {
        if (event.getNewTarget() instanceof ServerPlayer player && event.getEntity() instanceof Mob mob
                && Skills.level(player, SkillBranch.SCOUT) >= 6 && quiet(player, mob)) {
            event.setCanceled(true);
        }
    }

    private static boolean quiet(ServerPlayer player, Mob mob) {
        if (!player.isCrouching() || !zombie(mob) || mob.distanceToSqr(player) <= QUIET_DISTANCE_SQUARED) {
            return false;
        }
        int guard = mob.getPersistentData().getInt("zw_guard_id");
        return guard == 0 || EventData.get(player.server).active().stream()
                .noneMatch(event -> event.id == guard && event.type == EventType.AIRDROP);
    }

    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % 10 != 0) {
            return;
        }
        long now = event.getServer().overworld().getGameTime();
        marks.values().removeIf(mark -> mark.expires() <= now);
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            if (Skills.playable(player) && player.isCrouching() && Skills.level(player, SkillBranch.SCOUT) >= 8) {
                for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(64),
                        mob -> mob.getTarget() == player && quiet(player, mob))) {
                    mob.setTarget(null);
                }
            }
        }
    }

    public static void stopping(net.minecraftforge.event.server.ServerStoppingEvent event) {
        marks.clear();
        SkillAllies.clear();
    }
}
