package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.content.isp.OntBlock;
import com.createdatacenters.content.power.PowerPanelBlock;
import com.createdatacenters.content.network.StandaloneSwitchBlock;
import com.createdatacenters.content.isp.RackDevices;
import com.createdatacenters.content.laptop.LaptopBlock;
import com.createdatacenters.content.pc.KeyboardBlock;
import com.createdatacenters.content.pc.MonitorBlock;
import com.createdatacenters.content.network.ManagedSwitchBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.content.network.RouterBlock;
import com.createdatacenters.content.power.EnergyConverterBlock;
import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.util.CableRouter;
import com.createdatacenters.util.PcLayout;
import com.createdatacenters.util.RackLayout;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Draws the physical cables (LAN and power) as thin sagging tubes between their two port anchors.
 * Each cable is drawn by the block entity renderer of its owning rack / server, and only when that block
 * entity is rendered. The polyline comes from {@link CablePathCache} (collision-aware routed cable), so
 * cables leave ports perpendicularly and wrap around / drape over blocks instead of passing through them.
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = CreateDatacenters.MOD_ID, value = Dist.CLIENT)
public final class CableRenderer {
    private CableRenderer() {}

    private static final ResourceLocation LAN_TEX = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/cable_lan.png");
    private static final ResourceLocation POWER_TEX = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/cable_power.png");
    private static final ResourceLocation FIBER_TEX = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/cable_fiber.png");
    private static final ResourceLocation HDMI_TEX = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/cable_hdmi.png");
    private static final ResourceLocation USB_TEX = ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "textures/block/cable_usb.png");
    private static final RenderType LAN_RT = RenderType.entityCutoutNoCull(LAN_TEX);
    private static final RenderType POWER_RT = RenderType.entityCutoutNoCull(POWER_TEX);
    private static final RenderType FIBER_RT = RenderType.entityCutoutNoCull(FIBER_TEX);
    private static final RenderType HDMI_RT = RenderType.entityCutoutNoCull(HDMI_TEX);
    private static final RenderType USB_RT = RenderType.entityCutoutNoCull(USB_TEX);
    private static final double RADIUS = CableRouter.TUBE_RADIUS;

    /**
     * Draws every synced cable in one global world pass. Cables used to be drawn from the block
     * entity renderer of one endpoint, so an endpoint outside the view frustum / render distance
     * made the whole (potentially very long) cable disappear. Rendering them here keeps the path
     * visible no matter which endpoint is being looked at or how far the player walked along it.
     */
    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null || mc.player == null) return;
        List<ClientNetwork.LinkView> links = ClientNetwork.links();
        if (links.isEmpty()) return;
        PoseStack pose = event.getPoseStack();
        if (pose == null) return;

        Vec3 cam = event.getCamera().getPosition();
        Frustum frustum = event.getFrustum();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        boolean drewLan = false;
        boolean drewPower = false;
        boolean drewFiber = false;
        boolean drewHdmi = false;
        boolean drewUsb = false;
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        for (ClientNetwork.LinkView link : links) {
            CablePathCache.RoutedCable routed = CablePathCache.getRouted(level, link);
            List<Vec3> path = routed.path();
            if (path == null || path.size() < 2) continue;
            if (frustum != null && !routed.sections().isEmpty() && !anySectionVisible(frustum, routed.sections())) {
                continue;
            }
            boolean hdmi = isHdmi(link.a()) || isHdmi(link.b());
            boolean usb = isUsb(link.a()) || isUsb(link.b());
            boolean fiber = isFiber(link.a()) || isFiber(link.b());
            boolean power = isPower(link.a()) || isPower(link.b());
            VertexConsumer vc = buffers.getBuffer(hdmi ? HDMI_RT : usb ? USB_RT : fiber ? FIBER_RT : power ? POWER_RT : LAN_RT);
            drawCable(level, vc, pose, path, frustum, routed.sections(), OverlayTexture.NO_OVERLAY);
            if (hdmi) drewHdmi = true;
            else if (usb) drewUsb = true;
            else if (fiber) drewFiber = true;
            else if (power) drewPower = true;
            else drewLan = true;
        }
        pose.popPose();
        if (drewLan) buffers.endBatch(LAN_RT);
        if (drewPower) buffers.endBatch(POWER_RT);
        if (drewFiber) buffers.endBatch(FIBER_RT);
        if (drewHdmi) buffers.endBatch(HDMI_RT);
        if (drewUsb) buffers.endBatch(USB_RT);
    }

    private static boolean anySectionVisible(Frustum frustum, List<CablePathCache.Section> sections) {
        for (CablePathCache.Section s : sections) {
            if (frustum.isVisible(s.bounds())) return true;
        }
        return false;
    }

    private static boolean isPower(NetworkEndpoint e) {
        return e.kind() == Kind.GENERATOR || e.kind() == Kind.CONVERTER || e.kind() == Kind.RACK_POWER || e.kind() == Kind.PC_POWER;
    }

    private static boolean isFiber(NetworkEndpoint e) {
        return NetworkHelper.isFiberKind(e.kind());
    }

    private static boolean isHdmi(NetworkEndpoint e) {
        return e.kind() == Kind.PC_HDMI || e.kind() == Kind.MONITOR_HDMI;
    }

    private static boolean isUsb(NetworkEndpoint e) {
        return e.kind() == Kind.PC_USB || e.kind() == Kind.KEYBOARD_USB;
    }

    /** World position where the cable plugs in (model pixel position rotated by the block's facing). */
    @Nullable
    static Vec3 anchor(Level level, NetworkEndpoint e) {
        BlockPos pos = e.pos();
        BlockState state = level.getBlockState(pos);
        Direction facing = Direction.SOUTH;
        float x;
        float y;
        float z;
        switch (e.kind()) {
            case ROUTER_PORT -> {
                if (state.getBlock() instanceof RouterBlock) facing = state.getValue(RouterBlock.FACING);
                x = RackLayout.ROUTER_PORT_X0_PX + RackLayout.ROUTER_PORT_STEP_PX * e.port();
                y = 1.6f;
                z = 4.0f;
            }
            case SWITCH_PORT -> {
                if (state.getBlock() instanceof ServerRackBlock) facing = state.getValue(ServerRackBlock.FACING);
                x = RackLayout.SWITCH_PORT_X0_PX + RackLayout.SWITCH_PORT_STEP_PX * e.port();
                y = RackLayout.SWITCH_ANCHOR_Y_PX;
                z = 0.3f;
            }
            case SERVER -> {
                if (state.getBlock() instanceof ServerRackBlock) {
                    facing = state.getValue(ServerRackBlock.FACING);
                    y = RackLayout.slotBottomPx(e.port()) + 1.25f;
                } else if (state.getBlock() instanceof ServerBlock) {
                    facing = state.getValue(ServerBlock.FACING);
                    y = 1.25f;
                } else if (e.port() >= 0) {
                    // Rack-mounted server in an unloaded chunk: keep the geometry stable.
                    y = RackLayout.slotBottomPx(e.port()) + 1.25f;
                } else {
                    y = 1.25f;
                }
                x = 8.94f;
                z = 1.5f;
            }
            case GENERATOR -> {
                if (state.getBlock() instanceof PowerGeneratorBlock) facing = state.getValue(PowerGeneratorBlock.FACING);
                x = 8f;
                y = 8.0f;
                z = 16f;
            }
            case CONVERTER -> {
                if (state.getBlock() instanceof EnergyConverterBlock) facing = state.getValue(EnergyConverterBlock.FACING);
                x = 8f;
                y = 6.0f;
                z = 15.5f;
            }
            case RACK_POWER -> {
                if (state.getBlock() instanceof ServerRackBlock) facing = state.getValue(ServerRackBlock.FACING);
                x = RackLayout.RACK_POWER_X_PX;
                y = RackLayout.RACK_POWER_Y_PX;
                z = RackLayout.RACK_POWER_Z_PX;
            }
            case ROUTER_WAN -> {
                if (state.getBlock() instanceof RouterBlock) facing = state.getValue(RouterBlock.FACING);
                x = RackLayout.ROUTER_WAN_X_PX;
                y = RackLayout.ROUTER_WAN_Y_PX;
                z = RackLayout.ROUTER_WAN_Z_PX;
            }
            case LAPTOP -> {
                if (state.getBlock() instanceof LaptopBlock) facing = state.getValue(LaptopBlock.FACING);
                x = RackLayout.LAPTOP_PORT_X_PX;
                y = RackLayout.LAPTOP_PORT_Y_PX;
                z = RackLayout.LAPTOP_PORT_Z_PX;
            }
            case ONT_FIBER, ONT_LAN -> {
                if (state.getBlock() instanceof OntBlock) facing = state.getValue(OntBlock.FACING);
                x = e.kind() == Kind.ONT_FIBER ? RackLayout.ONT_FIBER_X_PX : RackLayout.ONT_LAN_X_PX;
                y = RackLayout.ONT_PORT_Y_PX;
                z = RackLayout.ONT_PORT_Z_PX;
            }
            case CORE_FIBER, EDGE_FIBER, OLT_FIBER -> {
                if (state.getBlock() instanceof ServerRackBlock) facing = state.getValue(ServerRackBlock.FACING);
                int deviceIndex = RackDevices.deviceIndexFromPort(e.port());
                int slot = RackLayout.deviceSlot(deviceIndex);
                int sub = RackLayout.deviceSub(deviceIndex);
                int fiberPort = RackDevices.fiberPortFromPort(e.port());
                x = 5.0f + 2.0f * fiberPort;
                y = RackLayout.rackDeviceBottomPx(slot, sub) + RackLayout.RACK_DEVICE_HEIGHT_PX * 0.5f;
                z = 1.5f;
            }
            case PLAIN_SWITCH_PORT -> {
                if (state.getBlock() instanceof ServerRackBlock) facing = state.getValue(ServerRackBlock.FACING);
                int unit = RackLayout.plainSwitchSlot(e.port());
                int portIndex = RackLayout.plainSwitchPortIndex(e.port());
                x = 3.5f + 1.25f * portIndex;
                y = RackLayout.rackPlainSwitchBottomPx(unit) + RackLayout.PLAIN_SWITCH_HEIGHT_PX * 0.5f;
                z = 1.5f;
            }
            case MANAGED_SWITCH_PORT -> {
                if (state.getBlock() instanceof ServerRackBlock) {
                    facing = state.getValue(ServerRackBlock.FACING);
                    int unit = RackLayout.plainSwitchSlot(e.port());
                    int portIndex = RackLayout.plainSwitchPortIndex(e.port());
                    x = 3.5f + 1.25f * portIndex;
                    y = RackLayout.rackPlainSwitchBottomPx(unit) + RackLayout.PLAIN_SWITCH_HEIGHT_PX * 0.5f;
                    z = 1.5f;
                } else if (state.getBlock() instanceof ManagedSwitchBlock) {
                    facing = state.getValue(ManagedSwitchBlock.FACING);
                    x = 3.5f + 1.25f * Math.max(0, Math.min(7, e.port()));
                    y = 2.0f;
                    z = 13.0f;
                } else {
                    return null;
                }
            }
            case STANDALONE_SWITCH_PORT -> {
                if (state.getBlock() instanceof StandaloneSwitchBlock) facing = state.getValue(StandaloneSwitchBlock.FACING);
                x = 3.5f + 1.25f * Math.max(0, Math.min(7, e.port()));
                y = 2.0f;
                z = 13.0f;
            }
            case PC -> {
                if (state.getBlock() instanceof PcBlock) facing = state.getValue(PcBlock.FACING);
                x = PcLayout.PC_LAN_X_PX;
                y = PcLayout.PC_LAN_Y_PX;
                z = PcLayout.PC_LAN_Z_PX;
            }
            case PC_HDMI -> {
                if (state.getBlock() instanceof PcBlock) facing = state.getValue(PcBlock.FACING);
                x = PcLayout.PC_HDMI_X_PX;
                y = PcLayout.PC_HDMI_Y_PX;
                z = PcLayout.PC_HDMI_Z_PX;
            }
            case MONITOR_HDMI -> {
                if (state.getBlock() instanceof MonitorBlock) facing = state.getValue(MonitorBlock.FACING);
                x = PcLayout.MONITOR_HDMI_X_PX;
                y = PcLayout.MONITOR_HDMI_Y_PX;
                z = PcLayout.MONITOR_HDMI_Z_PX;
            }
            case PC_USB -> {
                if (state.getBlock() instanceof PcBlock) facing = state.getValue(PcBlock.FACING);
                x = PcLayout.PC_USB_X_PX;
                y = PcLayout.PC_USB_Y_PX;
                z = PcLayout.PC_USB_Z_PX;
            }
            case KEYBOARD_USB -> {
                if (state.getBlock() instanceof KeyboardBlock) facing = state.getValue(KeyboardBlock.FACING);
                x = PcLayout.KEYBOARD_USB_X_PX;
                y = PcLayout.KEYBOARD_USB_Y_PX;
                z = PcLayout.KEYBOARD_USB_Z_PX;
            }
            case PC_POWER -> {
                if (state.getBlock() instanceof PcBlock) facing = state.getValue(PcBlock.FACING);
                x = PcLayout.PC_POWER_X_PX;
                y = PcLayout.PC_POWER_Y_PX;
                z = PcLayout.PC_POWER_Z_PX;
            }
            case PANEL_INPUT -> {
                if (state.getBlock() instanceof PowerPanelBlock) facing = state.getValue(PowerPanelBlock.FACING);
                x = 8.0f;
                y = 16.0f;
                z = 8.0f;
            }
            case PANEL_OUTPUT -> {
                if (state.getBlock() instanceof PowerPanelBlock) facing = state.getValue(PowerPanelBlock.FACING);
                x = PowerPanelBlock.outputPortX(Math.max(0, Math.min(PowerPanelBlock.OUTPUT_COUNT - 1, e.port())));
                y = 1.2f;
                z = 12.7f;
            }
            default -> {
                return null;
            }
        }
        float[] r = RackLayout.rotateXZ(x / 16f, z / 16f, facing);
        return new Vec3(pos.getX() + r[0], pos.getY() + y / 16f, pos.getZ() + r[1]);
    }

    /** Outward direction (unit, horizontal) a cable leaves the port by. */
    @Nullable
    static Vec3 anchorNormal(Level level, NetworkEndpoint e) {
        BlockPos pos = e.pos();
        BlockState state = level.getBlockState(pos);
        Direction facing = Direction.SOUTH;
        float dx;
        float dz;
        switch (e.kind()) {
            case ROUTER_PORT -> {
                if (state.getBlock() instanceof RouterBlock) facing = state.getValue(RouterBlock.FACING);
                dx = 0f;
                dz = -1f; // LAN ports sit on the back face
            }
            case SWITCH_PORT -> {
                if (state.getBlock() instanceof ServerRackBlock) facing = state.getValue(ServerRackBlock.FACING);
                dx = 0f;
                dz = -1f; // rear switch head
            }
            case SERVER -> {
                if (state.getBlock() instanceof ServerRackBlock) facing = state.getValue(ServerRackBlock.FACING);
                else if (state.getBlock() instanceof ServerBlock) facing = state.getValue(ServerBlock.FACING);
                dx = 0f;
                dz = -1f; // LAN port is on the rear panel
            }
            case GENERATOR -> {
                if (state.getBlock() instanceof PowerGeneratorBlock) facing = state.getValue(PowerGeneratorBlock.FACING);
                dx = 0f;
                dz = 1f; // output sits on the shaft end of the front face
            }
            case CONVERTER -> {
                if (state.getBlock() instanceof EnergyConverterBlock) facing = state.getValue(EnergyConverterBlock.FACING);
                dx = 0f;
                dz = 1f;
            }
            case RACK_POWER -> {
                if (state.getBlock() instanceof ServerRackBlock) facing = state.getValue(ServerRackBlock.FACING);
                dx = 0f;
                dz = -1f; // inlet on the rear face of the top cap
            }
            case ROUTER_WAN -> {
                if (state.getBlock() instanceof RouterBlock) facing = state.getValue(RouterBlock.FACING);
                dx = 0f;
                dz = -1f;
            }
            case LAPTOP -> {
                if (state.getBlock() instanceof LaptopBlock) facing = state.getValue(LaptopBlock.FACING);
                dx = 0f;
                dz = -1f;
            }
            case ONT_FIBER, ONT_LAN -> {
                if (state.getBlock() instanceof OntBlock) facing = state.getValue(OntBlock.FACING);
                dx = 0f;
                dz = -1f;
            }
            case CORE_FIBER, EDGE_FIBER, OLT_FIBER, PLAIN_SWITCH_PORT -> {
                if (state.getBlock() instanceof ServerRackBlock) facing = state.getValue(ServerRackBlock.FACING);
                dx = 0f;
                dz = -1f;
            }
            case MANAGED_SWITCH_PORT -> {
                if (state.getBlock() instanceof ServerRackBlock) {
                    facing = state.getValue(ServerRackBlock.FACING);
                    dx = 0f;
                    dz = -1f;
                } else if (state.getBlock() instanceof ManagedSwitchBlock) {
                    facing = state.getValue(ManagedSwitchBlock.FACING);
                    dx = 0f;
                    dz = 1f;
                } else {
                    return null;
                }
            }
            case STANDALONE_SWITCH_PORT -> {
                if (state.getBlock() instanceof StandaloneSwitchBlock) facing = state.getValue(StandaloneSwitchBlock.FACING);
                dx = 0f;
                dz = 1f;
            }
            case PC -> {
                if (state.getBlock() instanceof PcBlock) facing = state.getValue(PcBlock.FACING);
                dx = 0f;
                dz = -1f; // LAN port on the rear panel
            }
            case PC_HDMI -> {
                if (state.getBlock() instanceof PcBlock) facing = state.getValue(PcBlock.FACING);
                dx = 0f;
                dz = -1f; // HDMI port on the rear panel (graphics card)
            }
            case MONITOR_HDMI -> {
                if (state.getBlock() instanceof MonitorBlock) facing = state.getValue(MonitorBlock.FACING);
                dx = 0f;
                dz = -1f; // HDMI port on the back of the monitor
            }
            case PC_USB -> {
                if (state.getBlock() instanceof PcBlock) facing = state.getValue(PcBlock.FACING);
                dx = 0f;
                dz = -1f; // USB port on the rear panel
            }
            case KEYBOARD_USB -> {
                if (state.getBlock() instanceof KeyboardBlock) facing = state.getValue(KeyboardBlock.FACING);
                dx = 0f;
                dz = -1f; // USB port on the rear edge of the keyboard
            }
            case PC_POWER -> {
                if (state.getBlock() instanceof PcBlock) facing = state.getValue(PcBlock.FACING);
                dx = 0f;
                dz = -1f; // PSU power inlet on the rear panel
            }
            case PANEL_OUTPUT -> {
                if (state.getBlock() instanceof PowerPanelBlock) facing = state.getValue(PowerPanelBlock.FACING);
                dx = 0f;
                dz = 1f;
            }
            case PANEL_INPUT -> {
                return new Vec3(0.0, 1.0, 0.0);
            }
            default -> {
                return null;
            }
        }
        float[] r = RackLayout.rotateDirXZ(dx, dz, facing);
        return new Vec3(r[0], 0.0, r[1]);
    }

    private static void drawCable(Level level, VertexConsumer vc, PoseStack pose, List<Vec3> path,
                                  @Nullable Frustum frustum, List<CablePathCache.Section> sections, int overlay) {
        int count = path.size();
        if (count < 2) return;
        double[] cum = new double[count];
        for (int i = 1; i < count; i++) {
            Vec3 p = path.get(i - 1);
            Vec3 q = path.get(i);
            cum[i] = cum[i - 1] + Math.sqrt((q.x - p.x) * (q.x - p.x) + (q.y - p.y) * (q.y - p.y) + (q.z - p.z) * (q.z - p.z));
        }
        double total = cum[count - 1];
        if (total < 1e-6) return;
        int[] light = {0x00F000F0};
        if (frustum == null || sections.isEmpty()) {
            drawSegments(level, vc, pose, path, cum, total, 1, count - 1, light, overlay);
        } else {
            for (CablePathCache.Section s : sections) {
                if (!frustum.isVisible(s.bounds())) continue;
                int from = Math.max(1, s.from() + 1);
                int to = Math.min(count - 1, s.to());
                if (from <= to) drawSegments(level, vc, pose, path, cum, total, from, to, light, overlay);
            }
        }
    }

    private static void drawSegments(Level level, VertexConsumer vc, PoseStack pose, List<Vec3> path,
                                     double[] cum, double total, int from, int to, int[] lightRef, int overlay) {
        for (int i = from; i <= to; i++) {
            Vec3 p = path.get(i - 1);
            Vec3 q = path.get(i);
            double px = p.x, py = p.y, pz = p.z;
            double qx = q.x, qy = q.y, qz = q.z;
            double tx = qx - px, ty = qy - py, tz = qz - pz;
            double len = Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (len < 1e-8) continue;
            // Sampling light on every vertex of every long cable every frame is expensive; refresh
            // the sample every 8 segments so the lighting still follows the route cheaply.
            if ((i - 1) % 8 == 0) {
                BlockPos mid = BlockPos.containing((p.x + q.x) * 0.5, (p.y + q.y) * 0.5, (p.z + q.z) * 0.5);
                lightRef[0] = level.isLoaded(mid) ? LevelRenderer.getLightColor(level, mid) : 0x00F000F0;
            }
            int light = lightRef[0];
            tx /= len;
            ty /= len;
            tz /= len;

            // side = tangent x up(0,1,0)
            double sx = -tz, sy = 0.0, sz = tx;
            double slen = Math.sqrt(sx * sx + sz * sz);
            if (slen < 1e-4) {
                sx = 1.0;
                sy = 0.0;
                sz = 0.0;
            } else {
                sx /= slen;
                sz /= slen;
            }
            // up = tangent x side
            double ux = ty * sz - tz * sy;
            double uy = tz * sx - tx * sz;
            double uz = tx * sy - ty * sx;
            double ulen = Math.sqrt(ux * ux + uy * uy + uz * uz);
            if (ulen > 1e-6) {
                ux /= ulen;
                uy /= ulen;
                uz /= ulen;
            } else {
                ux = 0.0;
                uy = 1.0;
                uz = 0.0;
            }
            double sox = sx * RADIUS, soy = sy * RADIUS, soz = sz * RADIUS;
            double uox = ux * RADIUS, uoy = uy * RADIUS, uoz = uz * RADIUS;

            float v0 = (float) (cum[i - 1] / total);
            float v1 = (float) (cum[i] / total);

            PoseStack.Pose last = pose.last();
            // ribbon 1: faces along up/down
            emit(last, vc, px - sox, py - soy, pz - soz, 0f, v0, ux, uy, uz, light, overlay);
            emit(last, vc, px + sox, py + soy, pz + soz, 1f, v0, ux, uy, uz, light, overlay);
            emit(last, vc, qx + sox, qy + soy, qz + soz, 1f, v1, ux, uy, uz, light, overlay);
            emit(last, vc, qx - sox, qy - soy, qz - soz, 0f, v1, ux, uy, uz, light, overlay);
            // ribbon 2: faces sideways -> reads as a round cable from any angle
            emit(last, vc, px - uox, py - uoy, pz - uoz, 0f, v0, sx, sy, sz, light, overlay);
            emit(last, vc, px + uox, py + uoy, pz + uoz, 1f, v0, sx, sy, sz, light, overlay);
            emit(last, vc, qx + uox, qy + uoy, qz + uoz, 1f, v1, sx, sy, sz, light, overlay);
            emit(last, vc, qx - uox, qy - uoy, qz - uoz, 0f, v1, sx, sy, sz, light, overlay);
        }
    }

    private static void emit(PoseStack.Pose pose, VertexConsumer vc, double x, double y, double z, float u, float v,
                             double nx, double ny, double nz, int light, int overlay) {
        vc.addVertex(pose, (float) x, (float) y, (float) z)
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(overlay)
                .setLight(light)
                .setNormal(pose, (float) nx, (float) ny, (float) nz);
    }
}
