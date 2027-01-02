package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.*;
import dev.zombieworld.groups.GroupData.Group;
import dev.zombieworld.groups.GroupData.Recruit;
import dev.zombieworld.zones.ZoneManager;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.util.Mth;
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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public final class GroupRecruit extends PathfinderMob {
    private static final EntityDataAccessor<Integer> SKIN = SynchedEntityData.defineId(GroupRecruit.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> PALETTE = SynchedEntityData.defineId(GroupRecruit.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> EMBLEM = SynchedEntityData.defineId(GroupRecruit.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> WOUNDED = SynchedEntityData.defineId(GroupRecruit.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> AIMING = SynchedEntityData.defineId(GroupRecruit.class, EntityDataSerializers.BOOLEAN);
    private UUID group;
    private UUID raidTarget;
    private BlockPos raidAnchor;
    private Weapon equipped;
    private long woundedUntil;
    private boolean bleedingOut;
    private UUID recruit;
    private int ammo;
    private int attackDelay;
    private boolean gunReady;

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
        entityData.define(WOUNDED, false);
        entityData.define(AIMING, false);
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
                        .append(Groups.callsign(group, recruit));
        setCustomName(name);
        setCustomNameVisible(false);
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(recruit.role.health);
        setHealth(getMaxHealth());
        equipped = recruit.weapon;
        ammo = recruit.weapon.supply;
        gunReady = false;
    }

    void enlistRaider(UUID target, BlockPos anchor, Weapon weapon, int index, String callsign) {
        enlistRaider(target, anchor, Armor.RIOT, weapon, 24, index, callsign);
    }

    void enlistRaider(UUID target, BlockPos anchor, Armor armor, Weapon weapon, int health, int index, String callsign) {
        group = GroupDiplomacy.IRON_DOGS;
        raidTarget = target;
        raidAnchor = anchor;
        appearance(32 + index, Palette.WINE, 7, armor, weapon);
        String prefix = weapon == Weapon.M700 ? "⌖ " : "";
        setCustomName(Component.translatable("group.zombieworld.iron_dogs_unit", prefix + callsign)
                .withStyle(net.minecraft.ChatFormatting.RED));
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(health);
        setHealth(getMaxHealth());
        var follow = getAttribute(Attributes.FOLLOW_RANGE);
        if (follow != null) follow.setBaseValue(weapon == Weapon.M700 ? 58.0 : 40.0);
        equipped = weapon;
        ammo = weapon.supply;
    }

    void resupply(Weapon weapon) {
        equipped = weapon;
        ammo = weapon.supply;
        setItemSlot(EquipmentSlot.MAINHAND, weapon.item());
        gunReady = false;
    }

    int supply() {
        if (equipped != null && equipped.firearm() && hasNativeAmmo()) return RecruitGuns.remaining(getMainHandItem());
        return ammo;
    }
    UUID groupId() { return group; }
    UUID recruitId() { return recruit; }
    UUID raidTarget() { return raidTarget; }
    boolean raider() { return raidTarget != null; }
    Weapon weapon() { return equipped == null ? Weapon.AXE : equipped; }
    public boolean wounded() { return entityData.get(WOUNDED); }
    public boolean aiming() { return entityData.get(AIMING); }

    boolean down(long now) {
        if (bleedingOut || wounded() || raider()) return false;
        woundedUntil = now + 900;
        entityData.set(WOUNDED, true);
        setHealth(1);
        setTarget(null);
        getNavigation().stop();
        setAiming(false);
        return true;
    }

    void stabilize() {
        woundedUntil = 0;
        entityData.set(WOUNDED, false);
        setHealth(Math.max(1, getMaxHealth() * 0.30F));
    }

    private boolean hasNativeAmmo() {
        var tag = getMainHandItem().getTag();
        return tag != null && tag.contains("DummyAmmo");
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (group != null) tag.putUUID("Group", group);
        if (recruit != null) tag.putUUID("Recruit", recruit);
        tag.putInt("Skin", skin());
        tag.putInt("Palette", palette());
        tag.putInt("Emblem", emblem());
        tag.putInt("GroupAmmo", supply());
        if (equipped != null) tag.putString("GroupWeapon", equipped.name());
        if (raidTarget != null) {
            tag.putUUID("RaidTarget", raidTarget);
            tag.put("RaidAnchor", net.minecraft.nbt.NbtUtils.writeBlockPos(raidAnchor));
        }
        tag.putLong("WoundedUntil", woundedUntil);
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
        equipped = GroupData.read(Weapon.class, tag.getString("GroupWeapon"), null);
        if (tag.hasUUID("RaidTarget")) {
            raidTarget = tag.getUUID("RaidTarget");
            raidAnchor = net.minecraft.nbt.NbtUtils.readBlockPos(tag.getCompound("RaidAnchor"));
        }
        woundedUntil = tag.getLong("WoundedUntil");
        entityData.set(WOUNDED, woundedUntil > 0);
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (hand == InteractionHand.MAIN_HAND && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            if (wounded() && Groups.revive(serverPlayer, this)) return InteractionResult.CONSUME;
            if (Groups.belongs(serverPlayer, this)) {
                Groups.sync(serverPlayer, true);
                Groups.greet(serverPlayer, this);
            }
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    protected void hurtArmor(net.minecraft.world.damagesource.DamageSource source, float damage) {
        if (damage <= 0) return;
        int wear = Math.max(1, (int) (damage / 4));
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack piece = getItemBySlot(slot);
            if (slot.getType() == EquipmentSlot.Type.ARMOR && piece.isDamageableItem())
                piece.hurtAndBreak(wear, this, mob -> mob.broadcastBreakEvent(slot));
        }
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
        if (!(level() instanceof ServerLevel level)) return;
        if (attackDelay > 0) attackDelay--;
        var data = GroupData.get(level.getServer());
        long now = Groups.clock(level.getServer());
        if (wounded()) {
            getNavigation().stop();
            if (now >= woundedUntil) {
                bleedingOut = true;
                hurt(damageSources().generic(), 1000F);
            }
            return;
        }
        if (raider()) {
            Group defending = data.groups.get(raidTarget);
            if (defending == null || !defending.raiders.contains(getUUID()) || now >= defending.raidEnds) { discard(); return; }
            int raiderRange = weapon() == Weapon.M700 ? 54 : 38;
            // Snipers reposition 8 blocks closer toward HQ if stuck without a target/LOS for ~15s.
            if (weapon() == Weapon.M700 && getTarget() == null && tickCount > 0 && tickCount % 300 == 0
                    && defending.headquarters != null && raidAnchor != null
                    && raidAnchor.distSqr(defending.headquarters) > 24 * 24) {
                var dir = defending.headquarters.subtract(raidAnchor);
                double len = Math.max(1.0, Math.sqrt(dir.getX() * dir.getX() + dir.getZ() * dir.getZ()));
                raidAnchor = raidAnchor.offset((int) Math.round(dir.getX() / len * 8.0), 0, (int) Math.round(dir.getZ() / len * 8.0));
            }
            act(level, raidAnchor, weapon(), raiderRange, true);
            return;
        }
        Group group = data.groups.get(this.group);
        Recruit unit = group == null ? null : group.recruits.get(this.recruit);
        if (unit == null || !getUUID().equals(unit.entity)) { discard(); return; }
        if (equipped != unit.weapon) {
            if (equipped == null) unit.armor.equip(this);
            equipped = unit.weapon;
            if (equipped.firearm()) setItemSlot(EquipmentSlot.MAINHAND, RecruitGuns.item(equipped, Math.min(ammo, equipped.supply)));
            gunReady = false;
        }
        BlockPos point = anchor(level, group, unit);
        if (point == null || !level.isLoaded(point)) {
            setTarget(null);
            getNavigation().stop();
            setAiming(false);
            return;
        }
        if (unit.role != Role.MEMBER && unit.point != null && unit.order == Order.HOME && unit.operation != null
                && unit.absent == null && blockPosition().distSqr(unit.point) <= 9) GroupOperations.arrived(level, group, unit);
        int range = unit.order == Order.CLEAR || group.alarmUntil > now ? 34 : 19;
        boolean alliedCombat = group.alarmUntil > now || unit.order == Order.FOLLOW;
        act(level, point, unit.weapon, range, alliedCombat);
        if (getTarget() == null && unit.order == Order.HOME && blockPosition().distSqr(point) <= 64
                && (tickCount + getId()) % 240 == 0
                && level.getNearestPlayer(this, 7) instanceof net.minecraft.server.level.ServerPlayer nearby) {
            Groups.greet(nearby, this);
        }
    }

    private void act(ServerLevel level, BlockPos anchor, Weapon weapon, int range, boolean alert) {
        if (weapon.firearm() && !gunReady && !getMainHandItem().isEmpty()) {
            RecruitGuns.draw(this, true);
            gunReady = true;
            attackDelay = Math.max(attackDelay, 12);
        }
        int reach = Math.max(range, weapon.range);
        LivingEntity target = getTarget();
        if (!validTarget(level, target, anchor, reach)) {
            setTarget(null);
            target = null;
            if ((tickCount + getId()) % 12 == 0 && blockPosition().distSqr(anchor) <= 50 * 50) {
                target = level.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(reach, 10, reach),
                                mob -> validTarget(level, mob, anchor, reach) && hasLineOfSight(mob)).stream()
                        .min(Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
                setTarget(target);
            }
        }
        if (target != null) { fight(level, target, weapon); return; }
        setAiming(false);
        if ((tickCount + getId()) % 10 == 0 && blockPosition().distSqr(anchor) > 4 && !getNavigation().isInProgress()) {
            getNavigation().moveTo(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5, alert ? 1.08 : 0.85);
        }
    }

    private BlockPos anchor(ServerLevel level, Group group, Recruit recruit) {
        if (recruit.order == Order.FOLLOW && recruit.following != null) {
            var leader = level.getServer().getPlayerList().getPlayer(recruit.following);
            if (leader != null && leader.serverLevel() == level && leader.isAlive() && !leader.isSpectator()
                    && group.members.contains(leader.getUUID())) return leader.blockPosition();
        }
        if (!level.dimension().location().equals(group.dimension)) return null;
        if (recruit.order == Order.CLEAR && recruit.point != null) return recruit.point;
        return GroupHeadquarters.idle(group, recruit, Groups.clock(level.getServer()));
    }

    private boolean validTarget(ServerLevel level, LivingEntity mob, BlockPos anchor, int range) {
        return GroupDiplomacy.hostile(level, this, mob) && mob.blockPosition().distSqr(anchor) <= range * range
                && distanceToSqr(mob) <= (range + 6) * (range + 6);
    }

    private void fight(ServerLevel level, LivingEntity target, Weapon weapon) {
        getLookControl().setLookAt(target, 35F, 35F);
        var direction = target.getEyePosition().subtract(getEyePosition());
        float yaw = (float) (Mth.atan2(direction.z, direction.x) * (180 / Math.PI)) - 90;
        float pitch = (float) (-Mth.atan2(direction.y, direction.horizontalDistance()) * (180 / Math.PI));
        setYHeadRot(Mth.approachDegrees(getYHeadRot(), yaw, 35F));
        setYBodyRot(Mth.approachDegrees(yBodyRot, yaw, 15F));
        setYRot(Mth.approachDegrees(getYRot(), yaw, 25F));
        setXRot(Mth.approachDegrees(getXRot(), pitch, 35F));
        double distance = distanceToSqr(target);
        boolean visible = hasLineOfSight(target);
        if (weapon != Weapon.AXE && supply() > 0 && visible && distance <= weapon.range * weapon.range) {
            getNavigation().stop();
            setAiming(weapon.firearm());
            if (attackDelay == 0 && Math.abs(Mth.wrapDegrees(getYHeadRot() - yaw)) < 9) {
                if (weapon == Weapon.BOW) {
                    if (fireBow(level, target)) ammo--;
                    attackDelay = weapon.cadence;
                } else {
                    String result = RecruitGuns.fire(this);
                    attackDelay = "SUCCESS".equals(result) ? weapon.cadence : switch (result) {
                        case "NOT_DRAW", "NEED_BOLT", "NO_AMMO" -> 7;
                        case "IS_DRAWING", "IS_RELOADING", "IS_BOLTING", "COOL_DOWN" -> 4;
                        default -> 20;
                    };
                }
            }
        } else {
            setAiming(false);
            if (visible && distance < 7) {
                getNavigation().stop();
                if (attackDelay == 0) {
                    swing(InteractionHand.MAIN_HAND);
                    doHurtTarget(target);
                    attackDelay = 23;
                }
            } else if (!getNavigation().isInProgress() || (tickCount + getId()) % 15 == 0) {
                getNavigation().moveTo(target, 1.08);
            }
        }
    }

    private void setAiming(boolean aiming) {
        if (aiming() == aiming) return;
        entityData.set(AIMING, aiming);
        if (weapon().firearm()) RecruitGuns.aim(this, aiming);
    }

    private boolean fireBow(ServerLevel level, LivingEntity target) {
        var arrow = new Arrow(level, this);
        var direction = target.getEyePosition().subtract(arrow.position());
        arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
        arrow.shoot(direction.x, direction.y + direction.horizontalDistance() * 0.12, direction.z, 1.55F, 6.0F);
        boolean spawned = level.addFreshEntity(arrow);
        if (spawned) playSound(SoundEvents.SKELETON_SHOOT, 0.8F, 0.95F);
        return spawned;
    }
}
