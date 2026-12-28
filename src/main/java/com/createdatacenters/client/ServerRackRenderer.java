package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.rack.ApcRackBlock;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.registry.CDBlocks;
import com.createdatacenters.util.RackLayout;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.ItemModelShaper;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;

/**
 * Draws the mounted servers and the swinging mesh door of a 42U rack. The rack frame itself
 * (posts, panels, rails, cables, LEDs) is a regular block model split into lower/upper halves.
 */
public class ServerRackRenderer implements BlockEntityRenderer<ServerRackBlockEntity> {
    private static final ResourceLocation DOOR_TEXTURE = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/rack_door.png");
    private static final ResourceLocation FRAME_TEXTURE = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/rack_frame.png");
    private static final ResourceLocation APC_DOOR_TEXTURE = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/apc_rack_door.png");
    private static final ResourceLocation APC_FRAME_TEXTURE = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/apc_rack_frame.png");
    private static final RenderType DOOR_RENDER_TYPE = RenderType.entityCutoutNoCull(DOOR_TEXTURE);
    private static final RenderType FRAME_RENDER_TYPE = RenderType.entityCutoutNoCull(FRAME_TEXTURE);
    private static final RenderType APC_DOOR_RENDER_TYPE = RenderType.entityCutoutNoCull(APC_DOOR_TEXTURE);
    private static final RenderType APC_FRAME_RENDER_TYPE = RenderType.entityCutoutNoCull(APC_FRAME_TEXTURE);

    private final BlockRenderDispatcher blockRenderer;
    private final ItemModelShaper itemModels;

    public ServerRackRenderer(BlockEntityRendererProvider.Context context) {
        this.blockRenderer = context.getBlockRenderDispatcher();
        this.itemModels = context.getItemRenderer().getItemModelShaper();
    }

    @Override
    public AABB getRenderBoundingBox(ServerRackBlockEntity be) {
        if (be.getBlockState().getValue(ServerRackBlock.HALF) == DoubleBlockHalf.UPPER) return new AABB(be.getBlockPos());
        // the open door swings out in front and cables can run up to 16 blocks away: never cull
        return AABB.INFINITE;
    }

    @Override
    public void render(ServerRackBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof ServerRackBlock)) return;
        if (state.getValue(ServerRackBlock.HALF) != DoubleBlockHalf.LOWER) return;

        Direction facing = state.getValue(ServerRackBlock.FACING);
        boolean open = state.getValue(ServerRackBlock.OPEN);

        pose.pushPose();
        pose.translate(0.5, 0.0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        pose.translate(-0.5, 0.0, -0.5);

        // --- mounted servers ------------------------------------------------------------------
        // Looked up per frame: the model cache is rebuilt on resource reloads (F3+T).
        BlockState serverState = CDBlocks.SERVER.get().defaultBlockState().setValue(ServerBlock.CLOSED, true);
        BakedModel serverModel = blockRenderer.getBlockModelShaper().getBlockModel(serverState);
        VertexConsumer cutout = buffers.getBuffer(RenderType.cutout());
        boolean anyServer = false;
        for (int slot = 0; slot < RackLayout.SLOT_COUNT; slot++) {
            if (!be.getServer(slot).isEmpty()) {
                anyServer = true;
                pose.pushPose();
                pose.translate(0.0, RackLayout.slotBottom(slot), 0.0);
                blockRenderer.getModelRenderer().renderModel(pose.last(), cutout, serverState, serverModel, 1.0f, 1.0f, 1.0f, packedLight, packedOverlay);
                pose.popPose();
            }
            for (int sub = 0; sub < RackLayout.RACK_DEVICES_PER_SLOT; sub++) {
                var deviceStack = be.getDevice(RackLayout.deviceIndex(slot, sub));
                if (deviceStack.isEmpty()) continue;
                anyServer = true;
                BakedModel model = itemModels.getItemModel(deviceStack);
                if (model == null) model = itemModels.getModelManager().getMissingModel();
                pose.pushPose();
                // Item models are centred at (0.5, 0.5, 0.5); shift back onto the 2U slot position.
                double centerY = RackLayout.rackDeviceBottomPx(slot, sub) + RackLayout.RACK_DEVICE_HEIGHT_PX * 0.5;
                pose.translate(0.0, (centerY - 8.0) / 16.0, (RackLayout.RACK_DEVICE_CENTER_Z_PX - 8.0) / 16.0);
                blockRenderer.getModelRenderer().renderModel(pose.last(), cutout, null, model, 1.0f, 1.0f, 1.0f, packedLight, packedOverlay);
                pose.popPose();
            }
            for (int u = slot * RackLayout.SERVER_U; u < (slot + 1) * RackLayout.SERVER_U; u++) {
                var switchStack = be.getSwitch(u);
                if (switchStack.isEmpty()) continue;
                anyServer = true;
                BakedModel model = itemModels.getItemModel(switchStack);
                if (model == null) model = itemModels.getModelManager().getMissingModel();
                pose.pushPose();
                double centerY = RackLayout.rackPlainSwitchBottomPx(u) + RackLayout.PLAIN_SWITCH_HEIGHT_PX * 0.5;
                pose.translate(0.0, (centerY - 8.0) / 16.0, (RackLayout.PLAIN_SWITCH_CENTER_Z_PX - 8.0) / 16.0);
                blockRenderer.getModelRenderer().renderModel(pose.last(), cutout, null, model, 1.0f, 1.0f, 1.0f, packedLight, packedOverlay);
                pose.popPose();
            }
        }

        // --- mesh door ------------------------------------------------------------------------
        boolean apc = state.getBlock() instanceof ApcRackBlock;
        RenderType doorType = apc ? APC_DOOR_RENDER_TYPE : DOOR_RENDER_TYPE;
        RenderType frameType = apc ? APC_FRAME_RENDER_TYPE : FRAME_RENDER_TYPE;
        renderDoor(pose, buffers, open, facing, packedLight, packedOverlay, doorType, frameType);

        pose.popPose();

        if (buffers instanceof MultiBufferSource.BufferSource source) {
            if (anyServer) source.endBatch(RenderType.cutout());
            source.endBatch(doorType);
            source.endBatch(frameType);
        }

    }

    private static void renderDoor(PoseStack pose, MultiBufferSource buffers, boolean open, Direction facing, int light, int overlay,
                                   RenderType doorType, RenderType frameType) {
        float yaw = -facing.toYRot() + (open ? RackLayout.DOOR_OPEN_DEGREES : 0.0f);
        pose.pushPose();
        pose.translate(RackLayout.px(RackLayout.DOOR_HINGE_X_PX), 0.0f, RackLayout.px(RackLayout.DOOR_HINGE_Z_PX));
        if (open) {
            pose.mulPose(Axis.YP.rotationDegrees(RackLayout.DOOR_OPEN_DEGREES));
        }

        float z0 = RackLayout.px(-0.22f);
        float z1 = RackLayout.px(0.22f);

        // Door frame bars + handle
        VertexConsumer frame = buffers.getBuffer(frameType);
        QuadBoxes.box(pose, frame, RackLayout.px(0.0f), RackLayout.px(2.6f), z0, RackLayout.px(0.45f), RackLayout.px(30.6f), z1, yaw, light, overlay);       // left stile
        QuadBoxes.box(pose, frame, RackLayout.px(11.45f), RackLayout.px(2.6f), z0, RackLayout.px(11.9f), RackLayout.px(30.6f), z1, yaw, light, overlay);    // right stile
        QuadBoxes.box(pose, frame, RackLayout.px(0.45f), RackLayout.px(2.6f), z0, RackLayout.px(11.45f), RackLayout.px(3.05f), z1, yaw, light, overlay);    // bottom rail
        QuadBoxes.box(pose, frame, RackLayout.px(0.45f), RackLayout.px(30.15f), z0, RackLayout.px(11.45f), RackLayout.px(30.6f), z1, yaw, light, overlay);  // top rail
        QuadBoxes.box(pose, frame, RackLayout.px(0.45f), RackLayout.px(16.35f), z0, RackLayout.px(11.45f), RackLayout.px(16.85f), z1, yaw, light, overlay); // middle rail
        QuadBoxes.box(pose, frame, RackLayout.px(11.0f), RackLayout.px(14.3f), z1, RackLayout.px(11.45f), RackLayout.px(19.7f), RackLayout.px(0.7f), yaw, light, overlay); // handle

        // Perforated mesh (cutout texture, visible from both sides)
        VertexConsumer mesh = buffers.getBuffer(doorType);
        float mx0 = RackLayout.px(0.45f);
        float mx1 = RackLayout.px(11.45f);
        float my0 = RackLayout.px(3.05f);
        float my1 = RackLayout.px(30.15f);
        QuadBoxes.verticalQuadZ(pose, mesh, mx0, my0, mx1, my1, z1, true, yaw, light, overlay);
        QuadBoxes.verticalQuadZ(pose, mesh, mx0, my0, mx1, my1, z0, false, yaw, light, overlay);

        pose.popPose();
    }
}
