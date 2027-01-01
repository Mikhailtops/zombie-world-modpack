package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.groups.GroupData.Recruit;
import dev.zombieworld.zones.ZoneManager;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.level.Level;

public final class GroupRecruit extends PathfinderMob {
    private static final EntityDataAccessor<Integer> SKIN = SynchedEntityData.defineId(GroupRecruit.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> PALETTE = SynchedEntityData.defineId(GroupRecruit.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> EMBLEM = SynchedEntityData.defineId(GroupRecruit.class, EntityDataSerializers.INT);
    private UUID group;
    private UUID recruit;
    private int ammo;
    private int attackDelay;
    private boolean gunDrawn;

    public GroupRecruit(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setCanPickUpLoot(false);
    }

    public static AttributeSupplier.Builder attributes() {
        return Mob.createMobAttributes().add(Attributes.MAX_HEALTH, 24).add(Attributes.FOLLOW_RANGE, 28)
                .add(Attributes.MOVEMENT_SPEED, 0.29).add(Attributes.ATTACK_DAMAGE, 2)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.10);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(4, new OpenDoorGoal(this, true));
        goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 7));
        goalSelector.addGoal(8, new RandomLookAroundGoal(this));
    }

    @Override
    protected net.minecraft.world.entity.ai.navigation.PathNavigation createNavigation(Level level) {
        var navigation = new net.minecraft.world.entity.ai.navigation.GroundPathNavigation(this, level);
        navigation.setCanOpenDoors(true);
        return navigation;
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(SKIN, 0);
        entityData.define(PALETTE, 0);
        entityData.define(EMBLEM, 0);
    }

    public int skin() {
        return entityData.get(SKIN);
    }

    public int palette() {
        return entityData.get(PALETTE);
    }

    public int emblem() {
        return entityData.get(EMBLEM);
    }

    public void appearance(int skin, Palette palette, int emblem, Armor armor, Weapon weapon) {
        entityData.set(SKIN, skin);
        entityData.set(PALETTE, palette.ordinal());
        entityData.set(EMBLEM, emblem);
        armor.equip(this);
        setItemSlot(EquipmentSlot.MAINHAND, weapon.item());
    }

    void enlist(Group group, Recruit recruit) {
        this.group = group.id;
        this.recruit = recruit.id;
        appearance(recruit.skin, group.palette, group.emblem, recruit.armor, recruit.weapon);
        var name = recruit.role == Role.MEMBER ? Component.translatable("group.zombieworld.member_of", group.name)
                : Component.translatable(GroupCatalog.key(recruit.role)).append(" · ")
                        .append(group.callsign(recruit.role, recruit.skin));
        setCustomName(name);
        setCustomNameVisible(false);
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(recruit.role.health);
        setHealth(getMaxHealth());
        ammo = recruit.weapon.supply;
    }

    void resupply(Weapon weapon) {
        ammo = weapon.supply;
        gunDrawn = false;
    }

    int supply() { return ammo; }
    UUID groupId() { return group; }
    UUID recruitId() { return recruit; }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (group != null) tag.putUUID("Group", group);
        if (recruit != null) tag.putUUID("Recruit", recruit);
        tag.putInt("Skin", skin());
        tag.putInt("Palette", palette());
        tag.putInt("Emblem", emblem());
        tag.putInt("GroupAmmo", ammo);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        group = tag.hasUUID("Group") ? tag.getUUID("Group") : null;
        recruit = tag.hasUUID("Recruit") ? tag.getUUID("Recruit") : null;
        entityData.set(SKIN, tag.getInt("Skin"));
        entityData.set(PALETTE, Math.floorMod(tag.getInt("Palette"), Palette.values().length));
        entityData.set(EMBLEM, Math.floorMod(tag.getInt("Emblem"), GroupCatalog.EMBLEM_COUNT));
        ammo = Math.max(0, tag.getInt("GroupAmmo"));
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (hand == InteractionHand.MAIN_HAND && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            if (Groups.belongs(serverPlayer, this)) {
                Groups.sync(serverPlayer, true);
                Groups.greet(serverPlayer, this);
            }
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    protected void dropEquipment() {}

    @Override
    public boolean isPersistenceRequired() {
        return true;
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (attackDelay > 0) attackDelay--;
        if (!(level() instanceof ServerLevel level) || (tickCount + getId()) % 5 != 0) return;
        Group group = GroupData.get(level.getServer()).groups.get(this.group);
        Recruit recruit = group == null ? null : group.recruits.get(this.recruit);
        if (recruit == null || !getUUID().equals(recruit.entity)) {
            discard();
            return;
        }
        BlockPos anchor = anchor(level, group, recruit);
        if (anchor == null || !level.isLoaded(anchor)) {
            setTarget(null);
            getNavigation().stop();
            return;
        }

        int range = recruit.order == Order.CLEAR ? 17 : 12;
        LivingEntity target = getTarget();
        if (!validTarget(level, target, anchor, range)) {
            setTarget(null);
            if ((tickCount + getId()) % 20 == 0 && blockPosition().distSqr(anchor) <= 25 * 25) {
                target = level.getEntitiesOfClass(Monster.class, getBoundingBox().inflate(range),
                                mob -> validTarget(level, mob, anchor, range) && hasLineOfSight(mob)).stream()
                        .min(Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
                setTarget(target);
            } else {
                target = null;
            }
        }
        if (target != null) {
            fight(level, target, recruit.weapon);
        } else {
            boolean following = recruit.order == Order.FOLLOW;
            if (blockPosition().distSqr(anchor) > (following ? 13 : 4) && !getNavigation().isInProgress()) {
                getNavigation().moveTo(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5, following ? 1.05 : 0.85);
            } else if (recruit.order == Order.HOME && blockPosition().distSqr(anchor) < 16
                    && (tickCount + getId()) % 100 == 0 && random.nextBoolean() && !getNavigation().isInProgress()) {
                var step = anchor.offset(random.nextInt(7) - 3, 0, random.nextInt(7) - 3);
                if (level.isLoaded(step)) getNavigation().moveTo(step.getX() + 0.5, step.getY(), step.getZ() + 0.5, 0.7);
            }
            if (recruit.order == Order.HOME && blockPosition().distSqr(anchor) <= 8 * 8
                    && (tickCount + getId()) % 240 == 0 && random.nextInt(3) == 0) {
                if (level.getNearestPlayer(this, 7) instanceof net.minecraft.server.level.ServerPlayer nearby) {
                    Groups.greet(nearby, this);
                }
            }
        }
    }

    private BlockPos anchor(ServerLevel level, Group group, Recruit recruit) {
        if (recruit.order == Order.FOLLOW && recruit.following != null) {
            var leader = level.getServer().getPlayerList().getPlayer(recruit.following);
            if (leader != null && leader.serverLevel() == level && leader.isAlive() && !leader.isSpectator()
                    && group.members.contains(leader.getUUID())) return leader.blockPosition();
        }
        if (!level.dimension().location().equals(group.dimension)) return null;
        if ((recruit.order == Order.POST || recruit.order == Order.CLEAR) && recruit.point != null) return recruit.point;
        return group.headquarters;
    }

    private boolean validTarget(ServerLevel level, LivingEntity mob, BlockPos anchor, int range) {
        return mob instanceof Monster && mob.isAlive() && mob.blockPosition().distSqr(anchor) <= range * range
                && distanceToSqr(mob) < 25 * 25 && !ZoneManager.isSafe(level, mob.blockPosition());
    }

    private void fight(ServerLevel level, LivingEntity target, Weapon weapon) {
        getLookControl().setLookAt(target, 40.0F, 40.0F);
        double distance = distanceToSqr(target);
        boolean visible = hasLineOfSight(target);
        if (weapon != Weapon.AXE && ammo > 0 && visible && distance <= 17 * 17 && distance >= 7) {
            getNavigation().stop();
            if (attackDelay == 0) {
                boolean shot;
                boolean pistol = RecruitGuns.isPistol(getMainHandItem());
                if (pistol) {
                    boolean alreadyDrawn = gunDrawn;
                    shot = RecruitGuns.fire(this, target, !gunDrawn);
                    gunDrawn = true;
                    if (!shot && alreadyDrawn) shot = fireProjectile(level, target, true);
                    attackDelay = shot ? 20 : 8;
                } else {
                    shot = fireProjectile(level, target, false);
                    attackDelay = weapon == Weapon.BOW ? 32 : 38;
                }
                if (shot) ammo--;
            }
        } else if (visible && distance < 7) {
            getNavigation().stop();
            if (attackDelay == 0) {
                swing(InteractionHand.MAIN_HAND);
                doHurtTarget(target);
                attackDelay = 23;
            }
        } else if (!getNavigation().isInProgress() || (tickCount + getId()) % 20 == 0) {
            getNavigation().moveTo(target, 1.08);
        }
    }

    private boolean fireProjectile(ServerLevel level, LivingEntity target, boolean pistol) {
        var projectile = new Arrow(level, this);
        var direction = target.getEyePosition().subtract(projectile.position());
        projectile.pickup = AbstractArrow.Pickup.DISALLOWED;
        if (pistol) {
            projectile.setInvisible(true);
            projectile.setBaseDamage(2.0);
        }
        double lead = direction.horizontalDistance() * (pistol ? 0.025 : 0.12);
        projectile.shoot(direction.x, direction.y + lead, direction.z, pistol ? 2.7F : 1.55F, pistol ? 2.5F : 6.0F);
        boolean spawned = level.addFreshEntity(projectile);
        if (spawned) playSound(pistol ? SoundEvents.FIREWORK_ROCKET_BLAST : SoundEvents.SKELETON_SHOOT, 0.8F, 0.95F);
        return spawned;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (source.getEntity() instanceof GroupRecruit) return false;
        if (source.getEntity() instanceof Player player && Groups.belongs(player, this)) return false;
        return super.hurt(source, amount);
    }
}
