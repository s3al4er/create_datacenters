package com.createdatacenters.client;

import com.createdatacenters.content.network.FillableHolderBlock;
import com.createdatacenters.content.network.FillableHolderBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;

/** Renders the copied block appearance of a fillable holder (or its default skin when empty). */
public class FillableHolderRenderer implements BlockEntityRenderer<FillableHolderBlockEntity> {
    public FillableHolderRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public void render(FillableHolderBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        // Unfilled holders use the normal block model renderer; skip the duplicate BER pass.
        if (be.getBlockState().getRenderShape() == RenderShape.MODEL) return;
        BlockState copied = be.copiedState();
        BlockState drawState;
        if (copied == null || copied.isAir()) {
            drawState = be.getBlockState().setValue(FillableHolderBlock.FILLED, false);
        } else {
            drawState = copied;
        }
        Minecraft.getInstance().getBlockRenderer().renderSingleBlock(
                drawState, pose, buffers, packedLight, packedOverlay);
    }
}
