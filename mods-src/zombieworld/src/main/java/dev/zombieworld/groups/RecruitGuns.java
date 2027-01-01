package dev.zombieworld.groups;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Method;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

final class RecruitGuns {
    private record Api(Method operator, Method draw, Method shoot, Method bolt,
                       Method gun, Method load, Method chamber) {}

    private static Api api;
    private static boolean initialized;
    private static boolean failed;

    private static Api access() {
        if (!initialized) {
            initialized = true;
            if (ModList.get().isLoaded("tacz")) {
                try {
                    Class<?> operator = Class.forName("com.tacz.guns.api.entity.IGunOperator");
                    Class<?> gun = Class.forName("com.tacz.guns.api.item.IGun");
                    api = new Api(operator.getMethod("fromLivingEntity", LivingEntity.class),
                            operator.getMethod("draw", Supplier.class),
                            operator.getMethod("shoot", Supplier.class, Supplier.class), operator.getMethod("bolt"),
                            gun.getMethod("getIGunOrNull", ItemStack.class),
                            gun.getMethod("setCurrentAmmoCount", ItemStack.class, int.class),
                            gun.getMethod("setBulletInBarrel", ItemStack.class, boolean.class));
                } catch (ReflectiveOperationException | LinkageError incompatible) {
                    log(incompatible);
                }
            }
        }
        return api;
    }

    static ItemStack pistol() {
        if (access() == null) return ItemStack.EMPTY;
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun"))
                .map(item -> {
                    ItemStack stack = new ItemStack(item);
                    var tag = stack.getOrCreateTag();
                    tag.putString("GunId", "tacz:glock_17");
                    tag.putString("GunFireMode", "SEMI");
                    return stack;
                }).orElse(ItemStack.EMPTY);
    }

    static boolean isPistol(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(
                ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun"));
    }

    static boolean fire(GroupRecruit mob, LivingEntity target, boolean draw) {
        var access = access();
        if (access == null) return false;
        try {
            Object operator = access.operator.invoke(null, mob);
            ItemStack stack = mob.getMainHandItem();
            if (draw) {
                access.draw.invoke(operator, (Supplier<ItemStack>) mob::getMainHandItem);
                return false;
            }
            Object gun = access.gun.invoke(null, stack);
            if (gun == null) return false;
            var aim = target.getEyePosition().subtract(mob.getEyePosition());
            Supplier<Float> pitch = () -> (float) (-Mth.atan2(aim.y, aim.horizontalDistance()) * (180.0 / Math.PI));
            Supplier<Float> yaw = () -> (float) (Mth.atan2(aim.z, aim.x) * (180.0 / Math.PI)) - 90.0F;
            access.load.invoke(gun, stack, 0);
            access.chamber.invoke(gun, stack, true);
            String result = ((Enum<?>) access.shoot.invoke(operator, pitch, yaw)).name();
            if ("NEED_BOLT".equals(result)) access.bolt.invoke(operator);
            if ("NOT_DRAW".equals(result)) access.draw.invoke(operator, (Supplier<ItemStack>) mob::getMainHandItem);
            return "SUCCESS".equals(result);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError problem) {
            log(problem);
            return false;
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
