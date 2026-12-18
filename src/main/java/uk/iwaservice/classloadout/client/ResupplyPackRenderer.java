package uk.iwaservice.classloadout.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.scores.Team;
import uk.iwaservice.classloadout.resupply.AmmoPackEntity;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.RegistryObject;

/**
 * Renders the pack's own item model - same technique as squadtp's
 * {@code RespawnBeaconRenderer} (draw the item's registered model via
 * {@link net.minecraft.client.renderer.entity.ItemRenderer}), plus the
 * standard nametag/hurt-flash from {@link EntityRenderer}. The item's model
 * is a full Blockbench box (see {@code models/item/health_pack.json} /
 * {@code ammo_pack.json}), not a flat icon, so this renders as a real 3D
 * prop sitting on the ground rather than a floating icon. Shared by both resupply packs; only the item differs.
 *
 * <p>{@code ItemRenderer.render(...)} unconditionally re-translates by
 * (-0.5,-0.5,-0.5) to center a [0,1]-space item/block model on the render
 * origin. That alone centers X/Z correctly (the entity origin is already
 * horizontally centered), but sinks the model half a block into the ground
 * on Y, so only Y is pre-compensated here, back up to 0.
 */
public class ResupplyPackRenderer<T extends Entity> extends EntityRenderer<T> {

    private static final ResourceLocation TEXTURE = new ResourceLocation("minecraft", "textures/misc/particles.png");

    private final RegistryObject<Item> item;

    public ResupplyPackRenderer(EntityRendererProvider.Context context, RegistryObject<Item> item) {
        super(context);
        this.item = item;
        this.shadowRadius = 0.3f;
    }

    @Override
    public ResourceLocation getTextureLocation(T entity) {
        return TEXTURE; // never sampled: render() below draws an item stack instead of a textured quad
    }

    @Override
    public void render(T entity, float entityYaw, float partialTicks,
                       PoseStack poseStack, MultiBufferSource buffer, int packedLight) {
        poseStack.pushPose();
        if (entity instanceof AmmoPackEntity ammo && ammo.isLarge()) {
            poseStack.scale(AmmoPackEntity.LARGE_SCALE, AmmoPackEntity.LARGE_SCALE, AmmoPackEntity.LARGE_SCALE);
        }
        poseStack.translate(0.0, 0.5, 0.0);

        ItemStack stack = new ItemStack(item.get());
        Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED,
                packedLight, OverlayTexture.NO_OVERLAY, poseStack, buffer, entity.level(), entity.getId());
        poseStack.popPose();

        Integer beamRgb = beaconColor(entity);
        if (beamRgb != null) {
            int rgb = beamRgb;
            poseStack.pushPose();
            poseStack.translate(-0.5, 0.0, -0.5); // renderBeaconBeam centers on a block's (0.5, 0.5)
            BeaconRenderer.renderBeaconBeam(poseStack, buffer, BeaconRenderer.BEAM_LOCATION, partialTicks, 1.0f,
                    entity.level().getGameTime(), 0, 256, new float[]{(rgb >> 16 & 0xFF) / 255f, (rgb >> 8 & 0xFF) / 255f, (rgb & 0xFF) / 255f}, 0.2f, 0.25f);
            poseStack.popPose();
        }

        super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
    }

    @Override
    public boolean shouldRender(T entity, Frustum frustum, double camX, double camY, double camZ) {
        return beaconColor(entity) != null || super.shouldRender(entity, frustum, camX, camY, camZ);
    }

    /** Beam RGB if the local player should see this ammo pack's beacon (team color, white if none), else null. */
    private static Integer beaconColor(Entity entity) {
        if (!(entity instanceof AmmoPackEntity ammo) || ammo.getBeaconViewer().isEmpty()) {
            return null;
        }
        LocalPlayer me = Minecraft.getInstance().player;
        if (me == null) {
            return null;
        }
        String viewer = ammo.getBeaconViewer();
        Team team = me.getTeam();
        if (viewer.equals("@" + me.getScoreboardName())) {
            return 0xFFFFFF;
        }
        if (team == null || !viewer.equals(team.getName())) {
            return null;
        }
        Integer c = team.getColor().getColor();
        return c != null ? c : 0xFFFFFF;
    }
}
