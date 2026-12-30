package com.oldfriend.client;

import com.oldfriend.OldFriendMod;
import com.oldfriend.entity.FriendEntity;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;

public class FriendRenderer extends HumanoidMobRenderer<FriendEntity, HumanoidModel<FriendEntity>> {
    private static final ResourceLocation TEX = new ResourceLocation(OldFriendMod.MODID, "textures/entity/friend.png");

    public FriendRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new HumanoidModel<>(ctx.bakeLayer(ModelLayers.PLAYER)), 0.5F);
    }

    @Override
    public ResourceLocation getTextureLocation(FriendEntity e) { return TEX; }
}
