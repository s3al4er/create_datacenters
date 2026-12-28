package com.createdatacenters.client;

import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.content.server.ServerBlockEntity;
import com.createdatacenters.content.server.ServerData;
import com.createdatacenters.content.server.ServerPart;
import com.createdatacenters.registry.CDItems;
import com.createdatacenters.util.RackLayout;
import com.createdatacenters.util.ServerLayout;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.ItemModelShaper;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Draws the installed components inside an open server chassis.
 * The chassis itself and the closed lid are regular block models; the part models are the same JSON
 * models that are used as item icons (authored centred at 0.5, 0.5, 0.5 in real block scale).
 */
public class ServerBlockRenderer implements BlockEntityRenderer<ServerBlockEntity> {
    private final BlockRenderDispatcher blockRenderer;
    private final ItemModelShaper itemModels;

    public ServerBlockRenderer(BlockEntityRendererProvider.Context context) {
        this.blockRenderer = context.getBlockRenderDispatcher();
        ItemRenderer itemRenderer = context.getItemRenderer();
        // Note: the item model cache is only populated after the first resource reload, i.e. after renderers are
        // constructed, so models are looked up per frame (a cheap map lookup) instead of being cached here.
        this.itemModels = itemRenderer.getItemModelShaper();
    }

    @Override
    public void render(ServerBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof ServerBlock)) return;
        if (!state.getValue(ServerBlock.CLOSED)) {
            renderParts(be, state, pose, buffers, packedLight, packedOverlay);
        }
    }

    private void renderParts(ServerBlockEntity be, BlockState state, PoseStack pose, MultiBufferSource buffers, int packedLight, int packedOverlay) {
        ServerData data = be.getData();
        Direction facing = state.getValue(ServerBlock.FACING);
        VertexConsumer consumer = buffers.getBuffer(RenderType.cutout());

        pose.pushPose();
        pose.translate(0.5, 0.0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        pose.translate(-0.5, 0.0, -0.5);

        for (ServerPart part : ServerPart.values()) {
            int count = Math.min(data.get(part), part.maxCount);
            if (count <= 0) continue;
            BakedModel model = itemModels.getItemModel(CDItems.itemFor(part));
            if (model == null) model = itemModels.getModelManager().getMissingModel();
            for (int i = 0; i < count; i++) {
                int slotIndex = part == ServerPart.DESKTOP_GPU ? data.get(ServerPart.GPU) + i : i;
                float[] anchor = ServerLayout.anchor(part, slotIndex);
                pose.pushPose();
                // Item models are centred at (0.5, 0.5, 0.5): move their centre onto the anchor.
                pose.translate(
                        RackLayout.px(anchor[0]) - 0.5,
                        RackLayout.px(anchor[1]) - 0.5,
                        RackLayout.px(anchor[2]) - 0.5);
                if (part == ServerPart.DESKTOP_GPU) {
                    // The desktop RTX 4090 model is authored horizontal for the PC tower; stand it upright
                    // in the server PCIe slot like the H100 cards.
                    pose.mulPose(Axis.ZP.rotationDegrees(90));
                }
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
    public net.minecraft.world.phys.AABB getRenderBoundingBox(ServerBlockEntity be) {
        // cables can run up to 16 blocks away from the block, so never cull this renderer
        return net.minecraft.world.phys.AABB.INFINITE;
    }
}
