package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.power.PowerPanelBlock;
import com.createdatacenters.content.power.PowerPanelBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

/** Draws the ten breaker levers inside an opened power panel (green = on, red = off). */
public class PowerPanelRenderer implements BlockEntityRenderer<PowerPanelBlockEntity> {
    private static final ResourceLocation LED_GREEN = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/led_green.png");
    private static final ResourceLocation LED_RED = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/led_red.png");
    private static final RenderType ON_RT = RenderType.entityCutoutNoCull(LED_GREEN);
    private static final RenderType OFF_RT = RenderType.entityCutoutNoCull(LED_RED);

    public PowerPanelRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public void render(PowerPanelBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof PowerPanelBlock)) return;
        if (!state.getValue(PowerPanelBlock.OPEN)) return;
        Direction facing = state.getValue(PowerPanelBlock.FACING);
        float yaw = -facing.toYRot();
        pose.pushPose();
        pose.translate(0.5, 0.0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.translate(-0.5, 0.0, -0.5);
        MultiBufferSource.BufferSource source = buffers instanceof MultiBufferSource.BufferSource bs ? bs : null;
        // The buffer source shares one active builder between render types: never hold two
        // VertexConsumers at once. Draw and flush all ON breakers, then all OFF breakers.
        boolean anyOn = false;
        for (int i = 0; i < PowerPanelBlockEntity.OUTPUT_COUNT; i++) {
            if (!be.isOn(i)) continue;
            anyOn = true;
            drawBreaker(pose, buffers.getBuffer(ON_RT), i, yaw, packedLight, packedOverlay);
        }
        if (anyOn && source != null) source.endBatch(ON_RT);
        boolean anyOff = false;
        for (int i = 0; i < PowerPanelBlockEntity.OUTPUT_COUNT; i++) {
            if (be.isOn(i)) continue;
            anyOff = true;
            drawBreaker(pose, buffers.getBuffer(OFF_RT), i, yaw, packedLight, packedOverlay);
        }
        if (anyOff && source != null) source.endBatch(OFF_RT);
        pose.popPose();
    }

    private static void drawBreaker(PoseStack pose, VertexConsumer vc, int i, float yaw, int light, int overlay) {
        float x0 = PowerPanelBlock.breakerColX(i);
        float y0 = PowerPanelBlock.breakerRowY(i);
        QuadBoxes.box(pose, vc,
                x0 / 16.0f, y0 / 16.0f, 12.0f / 16.0f,
                (x0 + 4.4f) / 16.0f, (y0 + 1.8f) / 16.0f, 12.8f / 16.0f,
                yaw, light, overlay);
    }
}
