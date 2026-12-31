package dev.zombieworld.skills;

import com.mojang.logging.LogUtils;
import dev.zombieworld.skills.SkillsData.Cooldown;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.ModList;

public final class SkillMedicine {
    private static final String CONCUSSION = "zombie_world:concussion";
    private static final Map<UUID, Treatment> treatments = new HashMap<>();
    private static final Map<UUID, Treatment> treating = new HashMap<>();
    private static final Map<UUID, Heal> heals = new HashMap<>();
    private static boolean spreading;

    private record Treatment(ServerPlayer medic, ServerPlayer patient, ItemStack stack, ItemStack refund,
                             int count, int uses, long started, boolean vaccine, boolean concussion,
                             boolean eligibleBandage) {}
    private record Heal(ServerPlayer medic, ServerPlayer patient, float before, float limit) {}

    private static final class MedicalApi {
        static final Method TARGET = resolveTarget();
        static final Method KUBEJS_NBT = resolveConcussion();

        private static Method resolveTarget() {
            if (ModList.get().isLoaded("marbledsfirstaid")) {
                try {
                    return Class.forName("net.marblednull.marbledsfirstaid.util.VariableUtils")
                            .getMethod("getEntityTargetUUID", Player.class);
                } catch (ReflectiveOperationException | LinkageError failure) {
                    LogUtils.getLogger().warn("Medical Remedies target lookup unavailable.", failure);
                }
            }
            return null;
        }

        private static Method resolveConcussion() {
            if (ModList.get().isLoaded("kubejs")) {
                try {
                    return Class.forName("dev.latvian.mods.kubejs.core.WithPersistentData")
                            .getMethod("kjs$getPersistentData");
                } catch (ReflectiveOperationException | LinkageError failure) {
                    LogUtils.getLogger().warn("KubeJS concussion lookup unavailable.", failure);
                }
            }
            return null;
        }
    }

    private SkillMedicine() {}

    public static void useTick(LivingEntityUseItemEvent.Tick event) {
        if (event.getDuration() != 1 || !(event.getEntity() instanceof ServerPlayer medic) || !Skills.playable(medic)
                || Skills.level(medic, SkillBranch.MEDIC) == 0) {
            return;
        }
        ItemStack stack = event.getItem();
        var item = BuiltInRegistries.ITEM.getKey(stack.getItem());
        boolean vaccine = item.toString().equals("cure:vaccine");
        if (!vaccine && !item.getNamespace().equals("marbledsfirstaid")) {
            return;
        }
        ServerPlayer patient = vaccine ? medic : medicalTarget(medic);
        if (patient == null || patient != medic && !SkillAllies.allied(medic, patient)) {
            return;
        }
        var refund = stack.copy();
        refund.setCount(1);
        var treatment = new Treatment(medic, patient, stack, refund, stack.getCount(), uses(medic, stack),
                Skills.now(medic), vaccine, concussion(patient),
                Skills.level(medic, SkillBranch.MEDIC) >= 6 && (item.toString().equals("marbledsfirstaid:bandaid")
                        || item.toString().equals("marbledsfirstaid:bandages")));
        treatments.put(medic.getUUID(), treatment);
        treating.put(patient.getUUID(), treatment);
    }

    private static ServerPlayer medicalTarget(ServerPlayer medic) {
        try {
            if (MedicalApi.TARGET != null) {
                String id = (String) MedicalApi.TARGET.invoke(null, medic);
                if (id != null && !id.isBlank()) {
                    var entity = medic.serverLevel().getEntity(UUID.fromString(id));
                    return entity instanceof ServerPlayer player ? player : null;
                }
            }
        } catch (ReflectiveOperationException | IllegalArgumentException failure) {
            return null;
        }
        return medic;
    }

    private static boolean concussion(ServerPlayer player) {
        try {
            return MedicalApi.KUBEJS_NBT != null && MedicalApi.KUBEJS_NBT.getDeclaringClass().isInstance(player)
                    && ((CompoundTag) MedicalApi.KUBEJS_NBT.invoke(player)).getBoolean(CONCUSSION);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return false;
        }
    }

    private static int uses(ServerPlayer player, ItemStack stack) {
        return player.getStats().getValue(Stats.ITEM_USED.get(stack.getItem()));
    }

    private static ServerPlayer healer(ServerPlayer patient) {
        var action = treating.get(patient.getUUID());
        return action != null && action.started == Skills.now(patient) && Skills.playable(action.medic)
                && (action.medic == patient || SkillAllies.allied(action.medic, patient)) ? action.medic : patient;
    }

    public static void modifyHeal(LivingHealEvent event) {
        if (!spreading && event.getEntity() instanceof ServerPlayer patient && event.getAmount() > 0) {
            Heal previous = heals.remove(patient.getUUID());
            if (previous != null) {
                resolve(previous);
            }
            int level = Math.max(Skills.level(patient, SkillBranch.MEDIC), Skills.level(healer(patient), SkillBranch.MEDIC));
            if (level > 0) {
                event.setAmount(event.getAmount() * (1 + 0.03f * level));
            }
        }
    }

    public static void observeHeal(LivingHealEvent event) {
        if (!spreading && event.getEntity() instanceof ServerPlayer patient && event.getAmount() > 0) {
            ServerPlayer healer = healer(patient);
            if (Skills.playable(healer) && Skills.level(healer, SkillBranch.MEDIC) != 0) {
                float health = patient.getHealth();
                float possible = Math.min(event.getAmount(), patient.getMaxHealth() - health);
                if (possible > 0) {
                    heals.put(patient.getUUID(), new Heal(healer, patient, health, possible));
                }
            }
        }
    }

    private static void resolve(Heal heal) {
        ServerPlayer medic = heal.medic;
        if (!Skills.playable(medic) || !heal.patient.isAlive() || Skills.level(medic, SkillBranch.MEDIC) == 0) {
            return;
        }
        float actual = Math.min(heal.limit, heal.patient.getHealth() - heal.before);
        boolean helpedAlly = actual > 0 && (medic != heal.patient || fieldHeal(medic, heal.patient, actual));
        if (medic != heal.patient && actual > 0) {
            fieldHeal(medic, heal.patient, actual);
        }
        if (actual >= 1 && Skills.ready(medic, Cooldown.HEAL_XP)) {
            Skills.cooldown(medic, Cooldown.HEAL_XP, 3);
            int xp = Math.min(15, 9 + (int) actual) + (helpedAlly ? 5 : 0);
            Skills.award(medic, SkillBranch.MEDIC, xp);
        }
    }

    private static boolean fieldHeal(ServerPlayer medic, ServerPlayer primary, float actual) {
        if (Skills.level(medic, SkillBranch.MEDIC) < 4 || !Skills.ready(medic, Cooldown.FIELD_MEDIC)) {
            return false;
        }
        ServerPlayer nearest = null;
        double limit = 49;
        for (ServerPlayer player : medic.serverLevel().players()) {
            double distance = medic.distanceToSqr(player);
            if (distance <= limit && player != primary && player.getHealth() < player.getMaxHealth()
                    && SkillAllies.allied(medic, player)) {
                nearest = player;
                limit = distance;
            }
        }
        if (nearest == null) {
            return false;
        }
        float before = nearest.getHealth();
        spreading = true;
        try {
            nearest.heal(actual * 0.35f);
        } finally {
            spreading = false;
        }
        if (nearest.getHealth() <= before) {
            return false;
        }
        Skills.cooldown(medic, Cooldown.FIELD_MEDIC, 10);
        medic.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.55f, 1.3f);
        return true;
    }

    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        List<Heal> pending = new ArrayList<>(heals.values());
        heals.clear();
        pending.forEach(SkillMedicine::resolve);
        long now = event.getServer().overworld().getGameTime();
        var iterator = treatments.entrySet().iterator();
        while (iterator.hasNext()) {
            var action = iterator.next().getValue();
            if (now - action.started < 3) {
                continue;
            }
            iterator.remove();
            treating.remove(action.patient.getUUID(), action);
            if (!Skills.playable(action.medic) || uses(action.medic, action.refund) <= action.uses) {
                continue;
            }
            if (action.vaccine || action.concussion && !concussion(action.patient)) {
                Skills.award(action.medic, SkillBranch.MEDIC, 15);
            }
            if (action.eligibleBandage && action.stack.getCount() < action.count && action.medic.getRandom().nextFloat() < 0.15f) {
                action.medic.getInventory().placeItemBackInInventory(action.refund, false);
            }
        }
    }

    public static void stopping(ServerStoppingEvent event) {
        heals.clear();
        treatments.clear();
        treating.clear();
    }
}
