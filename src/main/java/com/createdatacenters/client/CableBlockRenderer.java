package com.createdatacenters.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;

/** Block entity renderer for blocks that only need to draw cables owned at their position. */
public class CableBlockRenderer<T extends BlockEntity> implements BlockEntityRenderer<T> {
    public CableBlockRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public AABB getRenderBoundingBox(T be) {
        return AABB.INFINITE;
    }

    @Override
    public void render(T be, float partialTick, PoseStack pose, MultiBufferSource buffers, int packedLight, int packedOverlay) {
        CableRenderer.renderFor(be.getBlockPos(), pose, buffers, packedLight, packedOverlay);
    }
}
