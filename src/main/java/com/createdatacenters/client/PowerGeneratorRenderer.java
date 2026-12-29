package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.power.PowerGeneratorBlockEntity;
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

/** Draws the generator's 4x4 px shaft (centred at 8,8 px like a Create shaft), rotating at the adjacent Create RPM. */
public class PowerGeneratorRenderer implements BlockEntityRenderer<PowerGeneratorBlockEntity> {
    private static final ResourceLocation SHAFT_TEX =
            ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/shaft.png");
    private static final RenderType SHAFT_RT = RenderType.entityCutoutNoCull(SHAFT_TEX);

    public PowerGeneratorRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public void render(PowerGeneratorBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof PowerGeneratorBlock)) return;
        Direction facing = state.getValue(PowerGeneratorBlock.FACING);
        float yaw = -facing.toYRot();
        long gameTime = be.getLevel() == null ? 0L : be.getLevel().getGameTime();
        float rpm = be.getLevel() == null ? 0f : PowerGeneratorBlock.findSignedRpm(be.getLevel(), be.getBlockPos());
        // Create's RPM unit: 1 RPM = 6 deg/s = 0.3 deg/tick.
        float angle = (gameTime + partialTick) * rpm * 0.3f;
        // Create rotates kinetic blocks around the positive world axis. Our local shaft +Z is
        // rotated to FACING, which points along the negative axis for NORTH/WEST.
        if (facing.getAxisDirection() == Direction.AxisDirection.NEGATIVE) angle = -angle;

        // Local +Z points along FACING. Extend the shaft to a block face only when a Create kinetic
        // block sits there; otherwise stop flush with the casing collars so it does not stick out.
        boolean positiveConnected = be.getLevel() != null
                && PowerGeneratorBlock.hasKineticNeighbor(be.getLevel(), be.getBlockPos(), facing);
        boolean negativeConnected = be.getLevel() != null
                && PowerGeneratorBlock.hasKineticNeighbor(be.getLevel(), be.getBlockPos(), facing.getOpposite());
        float z0 = negativeConnected ? 0.0f : 3.0f / 16f;
        float z1 = positiveConnected ? 1.0f : 13.0f / 16f;

        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.mulPose(Axis.ZP.rotationDegrees(angle));
        pose.translate(-0.5, -0.5, -0.5);
        VertexConsumer vc = buffers.getBuffer(SHAFT_RT);
        QuadBoxes.box(pose, vc, 6.0f / 16f, 6.0f / 16f, z0, 10.0f / 16f, 10.0f / 16f, z1,
                yaw, packedLight, packedOverlay);
        pose.popPose();
        if (buffers instanceof MultiBufferSource.BufferSource bs) bs.endBatch(SHAFT_RT);
    }
}
