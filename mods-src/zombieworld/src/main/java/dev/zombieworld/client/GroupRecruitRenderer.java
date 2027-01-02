package dev.zombieworld.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.zombieworld.groups.GroupCatalog;
import dev.zombieworld.groups.GroupRecruit;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.ResourceLocation;

final class GroupRecruitRenderer extends HumanoidMobRenderer<GroupRecruit, PlayerModel<GroupRecruit>> {
    private static final ResourceLocation[] PATCHES = java.util.stream.IntStream.range(0, GroupCatalog.EMBLEM_COUNT)
            .mapToObj(index -> ResourceLocation.fromNamespaceAndPath("zombieworld", "textures/entity/group/patch_" + index + ".png"))
            .toArray(ResourceLocation[]::new);

    GroupRecruitRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel<GroupRecruit>(context.bakeLayer(ModelLayers.PLAYER), false) {
            @Override
            public void setupAnim(GroupRecruit mob, float swing, float amount, float age, float yaw, float pitch) {
                rightArmPose = mob.aiming() ? HumanoidModel.ArmPose.CROSSBOW_HOLD : HumanoidModel.ArmPose.EMPTY;
                super.setupAnim(mob, swing, amount, age, yaw, pitch);
            }
        }, 0.45F);
        addLayer(new RenderLayer<>(this) {
            @Override
            public void render(PoseStack pose, MultiBufferSource buffers, int light, GroupRecruit recruit, float swing,
                               float swingAmount, float delta, float age, float yaw, float pitch) {
                int color = GroupCatalog.Palette.values()[recruit.palette()].color;
                var buffer = buffers.getBuffer(RenderType.entityCutoutNoCull(PATCHES[recruit.emblem()]));
                getParentModel().leftSleeve.render(pose, buffer, light, LivingEntityRenderer.getOverlayCoords(recruit, 0),
                        (color >> 16 & 255) / 255F, (color >> 8 & 255) / 255F, (color & 255) / 255F, 1.0F);
            }
        });
        addLayer(new HumanoidArmorLayer<>(this, new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)), context.getModelManager()));
    }

    @Override
    protected void setupRotations(GroupRecruit mob, PoseStack pose, float age, float yaw, float delta) {
        super.setupRotations(mob, pose, age, yaw, delta);
        if (mob.wounded()) {
            pose.translate(0, 0.22, 0);
            pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(90));
        }
    }

    @Override
    public ResourceLocation getTextureLocation(GroupRecruit recruit) {
        return GroupCatalog.skin(recruit.skin());
    }
}
