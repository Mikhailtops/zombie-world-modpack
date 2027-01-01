package dev.zombieworld.groups;

import dev.zombieworld.ZombieWorld;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class GroupEntities {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ZombieWorld.ID);
    public static final RegistryObject<EntityType<GroupRecruit>> RECRUIT = ENTITIES.register("group_recruit",
            () -> EntityType.Builder.of(GroupRecruit::new, MobCategory.MISC).sized(0.6F, 1.8F)
                    .clientTrackingRange(8).build("group_recruit"));

    public static void attributes(EntityAttributeCreationEvent event) {
        event.put(RECRUIT.get(), GroupRecruit.attributes().build());
    }

    private GroupEntities() {}
}
