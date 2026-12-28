package com.createdatacenters.client;

import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.pc.PcBlockEntity;
import com.createdatacenters.content.pc.PcData;
import com.createdatacenters.content.pc.PcPart;
import com.createdatacenters.registry.CDItems;
import com.createdatacenters.util.PcLayout;
import com.createdatacenters.util.RackLayout;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.ItemModelShaper;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/** Draws the installed desktop components inside an open PC case. */
public class PcBlockRenderer implements BlockEntityRenderer<PcBlockEntity> {
    private final BlockRenderDispatcher blockRenderer;
    private final ItemModelShaper itemModels;

    public PcBlockRenderer(BlockEntityRendererProvider.Context context) {
        this.blockRenderer = context.getBlockRenderDispatcher();
        ItemRenderer itemRenderer = context.getItemRenderer();
        this.itemModels = itemRenderer.getItemModelShaper();
    }

    @Override
    public void render(PcBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof PcBlock)) return;
        if (state.getValue(PcBlock.CLOSED)) return;
        renderParts(be, state, pose, buffers, packedLight, packedOverlay);
    }

    private void renderParts(PcBlockEntity be, BlockState state, PoseStack pose, MultiBufferSource buffers, int packedLight, int packedOverlay) {
        PcData data = be.getData();
        Direction facing = state.getValue(PcBlock.FACING);
        VertexConsumer consumer = buffers.getBuffer(RenderType.cutout());

        pose.pushPose();
        pose.translate(0.5, 0.0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        pose.translate(-0.5, 0.0, -0.5);

        for (PcPart part : PcPart.values()) {
            int count = Math.min(data.get(part), part.maxCount);
            if (count <= 0) continue;
            BakedModel model = itemModels.getItemModel(CDItems.itemFor(part));
            if (model == null) model = itemModels.getModelManager().getMissingModel();
            for (int i = 0; i < count; i++) {
                int slotIndex = part == PcPart.H100 ? data.get(PcPart.GPU) + i : i;
                float[] anchor = PcLayout.anchor(part, slotIndex);
                pose.pushPose();
                pose.translate(
                        RackLayout.px(anchor[0]) - 0.5,
                        RackLayout.px(anchor[1]) - 0.5,
                        RackLayout.px(anchor[2]) - 0.5);
                blockRenderer.getModelRenderer().renderModel(pose.last(), consumer, null, model, 1.0f, 1.0f, 1.0f, packedLight, packedOverlay);
                pose.popPose();
            }
        }
        pose.popPose();
        if (buffers instanceof MultiBufferSource.BufferSource source) {
            source.endBatch(RenderType.cutout());
        }
    }

    @Override
    public net.minecraft.world.phys.AABB getRenderBoundingBox(PcBlockEntity be) {
        return net.minecraft.world.phys.AABB.INFINITE;
    }
}
