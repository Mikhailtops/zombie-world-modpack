package dev.zombieworld.groups;

import com.mojang.logging.LogUtils;
import dev.zombieworld.groups.GroupCatalog.Weapon;
import java.lang.reflect.Method;
import java.util.function.Supplier;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

final class RecruitGuns {
    private record Api(Method operator, Method init, Method draw, Method aim, Method shoot, Method bolt, Method reload,
                       Method gun, Method magazine, Method reserve, Method chamber, Method builder, Method gunId,
                       Method mode, Method load, Method chambered, Method build, Class<? extends Enum> fireMode,
                       Method ammoBuilder, Method ammoId, Method ammoCount, Method ammoBuild,
                       Method index, Method gunData, Method cartridge) {
        static Api resolve() throws ReflectiveOperationException {
            Class<?> op = Class.forName("com.tacz.guns.api.entity.IGunOperator");
            Class<?> igun = Class.forName("com.tacz.guns.api.item.IGun");
            Class<?> gunBuilder = Class.forName("com.tacz.guns.api.item.builder.GunItemBuilder");
            Class<?> ammoBuilder = Class.forName("com.tacz.guns.api.item.builder.AmmoItemBuilder");
            Class<? extends Enum> mode = Class.forName("com.tacz.guns.api.item.gun.FireMode").asSubclass(Enum.class);
            Class<?> timeless = Class.forName("com.tacz.guns.api.TimelessAPI");
            Method data = Class.forName("com.tacz.guns.resource.index.CommonGunIndex").getMethod("getGunData");
            return new Api(op.getMethod("fromLivingEntity", LivingEntity.class), op.getMethod("initialData"),
                    op.getMethod("draw", Supplier.class), op.getMethod("aim", boolean.class),
                    op.getMethod("shoot", Supplier.class, Supplier.class), op.getMethod("bolt"), op.getMethod("reload"),
                    igun.getMethod("getIGunOrNull", ItemStack.class), igun.getMethod("getCurrentAmmoCount", ItemStack.class),
                    igun.getMethod("getDummyAmmoAmount", ItemStack.class), igun.getMethod("hasBulletInBarrel", ItemStack.class),
                    gunBuilder.getMethod("create"), gunBuilder.getMethod("setId", ResourceLocation.class),
                    gunBuilder.getMethod("setFireMode", mode), gunBuilder.getMethod("setAmmoCount", int.class),
                    gunBuilder.getMethod("setAmmoInBarrel", boolean.class), gunBuilder.getMethod("forceBuild"), mode,
                    ammoBuilder.getMethod("create"), ammoBuilder.getMethod("setId", ResourceLocation.class),
                    ammoBuilder.getMethod("setCount", int.class), ammoBuilder.getMethod("build"),
                    timeless.getMethod("getCommonGunIndex", ResourceLocation.class), data,
                    data.getReturnType().getMethod("getAmmoId"));
        }
    }

    private static final class OptionalApi {
        static final Api API = read();
        private static Api read() {
            if (!ModList.get().isLoaded("tacz")) return null;
            try { return Api.resolve(); }
            catch (ReflectiveOperationException | LinkageError failure) { log(failure); return null; }
        }
    }

    private static boolean failed;
    private static final boolean TRACE = Boolean.getBoolean("zombieworld.groupShootTrace");

    static boolean available(Weapon weapon) {
        if (!weapon.firearm()) return true;
        var api = OptionalApi.API;
        if (api == null) return false;
        try {
            return ((java.util.Optional<?>) api.index.invoke(null, id(weapon))).isPresent();
        } catch (ReflectiveOperationException | LinkageError failure) { log(failure); return false; }
    }

    private static ResourceLocation id(Weapon weapon) {
        return ResourceLocation.fromNamespaceAndPath("tacz", weapon.gunId);
    }

    static ItemStack item(Weapon weapon) { return item(weapon, weapon.supply); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static ItemStack item(Weapon weapon, int total) {
        var api = OptionalApi.API;
        if (api == null) return ItemStack.EMPTY;
        try {
            Object builder = api.builder.invoke(null);
            api.gunId.invoke(builder, id(weapon));
            api.mode.invoke(builder, Enum.valueOf(api.fireMode, weapon.mode));
            boolean chambered = total > 0 && weapon != Weapon.DB_SHORT && weapon != Weapon.UZI;
            int loaded = Math.min(weapon.magazine, Math.max(0, total - (chambered ? 1 : 0)));
            api.load.invoke(builder, loaded);
            api.chambered.invoke(builder, chambered);
            ItemStack stack = (ItemStack) api.build.invoke(builder);
            if (!stack.isEmpty()) {
                var tag = stack.getOrCreateTag();
                tag.putInt("DummyAmmo", Math.max(0, total - loaded - (chambered ? 1 : 0)));
                tag.putInt("MaxDummyAmmo", weapon.supply);
            }
            return stack;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            log(failure);
            return ItemStack.EMPTY;
        }
    }

    static int remaining(ItemStack stack) {
        var api = OptionalApi.API;
        if (api == null) return 0;
        try {
            Object gun = api.gun.invoke(null, stack);
            return gun == null ? 0 : (int) api.magazine.invoke(gun, stack) + (int) api.reserve.invoke(gun, stack)
                    + ((boolean) api.chamber.invoke(gun, stack) ? 1 : 0);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            log(failure);
            return 0;
        }
    }

    static void draw(GroupRecruit mob, boolean initialize) {
        var api = OptionalApi.API;
        if (api == null || mob.getMainHandItem().isEmpty()) return;
        try {
            Object operator = api.operator.invoke(null, mob);
            if (initialize) api.init.invoke(operator);
            api.draw.invoke(operator, (Supplier<ItemStack>) mob::getMainHandItem);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) { log(failure); }
    }

    static void aim(GroupRecruit mob, boolean aiming) {
        var api = OptionalApi.API;
        if (api == null) return;
        try { api.aim.invoke(api.operator.invoke(null, mob), aiming); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError failure) { log(failure); }
    }

    static String fire(GroupRecruit mob) {
        var api = OptionalApi.API;
        if (api == null) return "UNAVAILABLE";
        try {
            Object operator = api.operator.invoke(null, mob);
            String result = ((Enum<?>) api.shoot.invoke(operator, (Supplier<Float>) mob::getXRot,
                    (Supplier<Float>) mob::getYHeadRot)).name();
            switch (result) {
                case "NOT_DRAW" -> draw(mob, false);
                case "NEED_BOLT" -> api.bolt.invoke(operator);
                case "NO_AMMO" -> api.reload.invoke(operator);
                default -> {}
            }
            if (TRACE) LogUtils.getLogger().info("ZW021 TaCZ ShootResult={} recruit={} ironDogs={} weapon={} yaw={} head={} pitch={} ammo={}",
                    result, mob.getUUID(), mob.raider(), mob.weapon(), mob.getYRot(), mob.getYHeadRot(), mob.getXRot(),
                    remaining(mob.getMainHandItem()));
            return result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            log(failure);
            return "ERROR";
        }
    }

    static ItemStack ammunition(Weapon weapon, int count) {
        var api = OptionalApi.API;
        if (api == null || !weapon.firearm()) return ItemStack.EMPTY;
        try {
            var index = ((java.util.Optional<?>) api.index.invoke(null, id(weapon))).orElse(null);
            if (index == null) return ItemStack.EMPTY;
            var cartridge = api.cartridge.invoke(api.gunData.invoke(index));
            Object builder = api.ammoBuilder.invoke(null);
            api.ammoId.invoke(builder, cartridge);
            api.ammoCount.invoke(builder, count);
            return (ItemStack) api.ammoBuild.invoke(builder);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            log(failure);
            return ItemStack.EMPTY;
        }
    }

    private static void log(Throwable failure) {
        if (!failed) {
            failed = true;
            LogUtils.getLogger().warn("Zombie World recruit TaCZ integration unavailable", failure);
        }
    }

    private RecruitGuns() {}
}
