package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.isp.OntBlock;
import com.createdatacenters.content.isp.RackDevices;
import com.createdatacenters.content.laptop.LaptopBlock;
import com.createdatacenters.content.network.FiberCableItem;
import com.createdatacenters.content.network.HdmiCableItem;
import com.createdatacenters.content.network.UsbCableItem;
import com.createdatacenters.content.network.LanCableItem;
import com.createdatacenters.content.pc.KeyboardBlock;
import com.createdatacenters.content.pc.MonitorBlock;
import com.createdatacenters.content.network.ManagedSwitchBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.content.network.PowerCableItem;
import com.createdatacenters.content.network.StandaloneSwitchBlock;
import com.createdatacenters.content.network.RouterBlock;
import com.createdatacenters.content.power.EnergyConverterBlock;
import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.power.PowerPanelBlock;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.util.RackLayout;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * While a network cable is held, highlights every compatible free port around the player and shows
 * a short description of the port under the crosshair in the action bar.
 */
@EventBusSubscriber(modid = CreateDatacenters.MOD_ID, value = Dist.CLIENT)
public final class PortHighlightRenderer {
    private PortHighlightRenderer() {}

    private record Marker(NetworkEndpoint endpoint, Vec3 anchor) {}

    private static List<Marker> markers = List.of();
    private static Item cachedItem;
    private static NetworkEndpoint cachedPending;
    private static List<BlockPos> cachedVia = List.of();
    private static long cachedRevision = -1;
    private static long cachedTick = Long.MIN_VALUE;
    private static Component lastOverlay;
    private static long lastOverlayTick = Long.MIN_VALUE;

    @SubscribeEvent
    public static void onRenderStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null) return;
        ItemStack stack = mc.player.getMainHandItem();
        boolean lan = stack.getItem() instanceof LanCableItem;
        boolean fiber = stack.getItem() instanceof FiberCableItem;
        boolean power = stack.getItem() instanceof PowerCableItem;
        boolean hdmi = stack.getItem() instanceof HdmiCableItem;
        boolean usb = stack.getItem() instanceof UsbCableItem;
        if (!lan && !fiber && !power && !hdmi && !usb) {
            markers = List.of();
            lastOverlay = null;
            return;
        }
        Level level = mc.level;
        long tick = level.getGameTime();
        NetworkEndpoint pending = NetworkHelper.getPending(stack);
        List<BlockPos> via = NetworkHelper.getPendingWaypoints(stack);
        long revision = ClientNetwork.revision();
        if (cachedItem != stack.getItem() || !Objects.equals(cachedPending, pending)
                || !cachedVia.equals(via)
                || cachedRevision != revision || tick - cachedTick >= 10 || tick < cachedTick) {
            markers = scan(level, mc.player.blockPosition(), lan, fiber, power, hdmi, usb, pending, via);
            cachedItem = stack.getItem();
            cachedPending = pending;
            cachedVia = via;
            cachedRevision = revision;
            cachedTick = tick;
        }

        NetworkEndpoint target = resolveTarget(mc, level, lan, fiber, power, hdmi, usb);
        updateOverlay(mc, level, tick, target, lan, fiber, power, hdmi, usb, pending, via);

        PoseStack pose = event.getPoseStack();
        if (pose == null || markers.isEmpty()) return;
        Vec3 cam = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vc = buffers.getBuffer(RenderType.lines());
        float[] base = cableColor(lan, fiber, power, hdmi, usb);
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        for (Marker m : markers) {
            boolean isTarget = target != null && m.endpoint.equals(target);
            float r = isTarget ? 0.55f : base[0];
            float g = isTarget ? 1.0f : base[1];
            float b = isTarget ? 0.55f : base[2];
            double s = isTarget ? 0.10 : 0.075;
            LevelRenderer.renderLineBox(pose, vc,
                    m.anchor.x - s, m.anchor.y - s, m.anchor.z - s,
                    m.anchor.x + s, m.anchor.y + s, m.anchor.z + s, r, g, b, 1.0f);
        }
        pose.popPose();
        buffers.endBatch(RenderType.lines());
    }

    private static float[] cableColor(boolean lan, boolean fiber, boolean power, boolean hdmi, boolean usb) {
        if (usb) return new float[]{0.88f, 0.92f, 0.98f};
        if (hdmi) return new float[]{0.90f, 0.85f, 0.55f};
        if (fiber) return new float[]{1.0f, 0.78f, 0.20f};
        if (power) return new float[]{1.0f, 0.50f, 0.20f};
        return new float[]{0.25f, 0.65f, 1.0f};
    }

    @Nullable
    private static NetworkEndpoint resolveTarget(Minecraft mc, Level level, boolean lan, boolean fiber, boolean power, boolean hdmi, boolean usb) {
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return null;
        BlockPos pos = hit.getBlockPos();
        BlockState state = level.getBlockState(pos);
        if (lan) {
            return NetworkHelper.resolveLanEndpoint(level, state, pos, hit.getDirection(), hit.getLocation());
        }
        if (fiber) {
            return NetworkHelper.resolveFiberEndpoint(level, state, pos, hit.getDirection(), hit.getLocation());
        }
        if (power) {
            return NetworkHelper.resolvePowerEndpoint(level, state, pos, hit.getDirection(), hit.getLocation());
        }
        if (hdmi) {
            return NetworkHelper.resolveHdmiEndpoint(level, state, pos, hit.getDirection(), hit.getLocation());
        }
        if (usb) {
            return NetworkHelper.resolveUsbEndpoint(level, state, pos, hit.getDirection(), hit.getLocation());
        }
        return null;
    }

    private static void updateOverlay(Minecraft mc, Level level, long tick, @Nullable NetworkEndpoint target,
                                      boolean lan, boolean fiber, boolean power, boolean hdmi, boolean usb,
                                      @Nullable NetworkEndpoint pending, List<BlockPos> via) {
        if (target == null) {
            lastOverlay = null;
            return;
        }
        Component desc = describe(target);
        Component suffix;
        if (!isCompatible(target, lan, fiber, power, hdmi, usb, pending)) {
            suffix = Component.translatable("port.create_datacenters.incompatible").withStyle(ChatFormatting.RED);
        } else if (ClientNetwork.isLinked(target)) {
            suffix = Component.translatable("port.create_datacenters.busy").withStyle(ChatFormatting.RED);
        } else if (pending != null && tooFar(pending, target, lan, fiber, power, hdmi, usb, via)) {
            suffix = Component.translatable("port.create_datacenters.too_far").withStyle(ChatFormatting.RED);
        } else {
            suffix = Component.translatable("port.create_datacenters.click").withStyle(ChatFormatting.GREEN);
        }
        Component msg = desc.copy().append(Component.literal(" - ")).append(suffix);
        if (!msg.equals(lastOverlay) || tick - lastOverlayTick >= 20) {
            mc.gui.setOverlayMessage(msg, false);
            lastOverlay = msg;
            lastOverlayTick = tick;
        }
    }

    private static Component describe(NetworkEndpoint e) {
        return switch (e.kind()) {
            case ROUTER_WAN -> Component.translatable("port.create_datacenters.router_wan");
            case ROUTER_PORT -> Component.translatable("port.create_datacenters.router_lan", e.port() + 1);
            case SWITCH_PORT -> Component.translatable("port.create_datacenters.switch", e.port() + 1);
            case PLAIN_SWITCH_PORT -> Component.translatable("port.create_datacenters.plain_switch",
                    RackLayout.plainSwitchPortIndex(e.port()) + 1);
            case STANDALONE_SWITCH_PORT -> Component.translatable("port.create_datacenters.standalone_switch", e.port() + 1);
            case PANEL_INPUT -> Component.translatable("port.create_datacenters.panel_input");
            case PANEL_OUTPUT -> Component.translatable("port.create_datacenters.panel_output", e.port() + 1);
            case SERVER -> Component.translatable("port.create_datacenters.server");
            case LAPTOP -> Component.translatable("port.create_datacenters.laptop");
            case ONT_LAN -> Component.translatable("port.create_datacenters.ont_lan");
            case ONT_FIBER -> Component.translatable("port.create_datacenters.ont_fiber");
            case CORE_FIBER -> Component.translatable("port.create_datacenters.core_fiber", RackDevices.fiberPortFromPort(e.port()) + 1);
            case EDGE_FIBER -> Component.translatable("port.create_datacenters.edge_fiber", RackDevices.fiberPortFromPort(e.port()) + 1);
            case OLT_FIBER -> Component.translatable("port.create_datacenters.olt_fiber", RackDevices.fiberPortFromPort(e.port()) + 1);
            case GENERATOR -> Component.translatable("port.create_datacenters.generator");
            case CONVERTER -> Component.translatable("port.create_datacenters.converter");
            case RACK_POWER -> Component.translatable("port.create_datacenters.rack_power");
            case PC -> Component.translatable("port.create_datacenters.pc");
            case PC_HDMI -> Component.translatable("port.create_datacenters.pc_hdmi");
            case MONITOR_HDMI -> Component.translatable("port.create_datacenters.monitor_hdmi");
            case PC_USB -> Component.translatable("port.create_datacenters.pc_usb");
            case KEYBOARD_USB -> Component.translatable("port.create_datacenters.keyboard_usb");
            case PC_POWER -> Component.translatable("port.create_datacenters.pc_power");
            case MANAGED_SWITCH_PORT -> Component.translatable("port.create_datacenters.managed_switch", RackLayout.plainSwitchPortIndex(e.port()) + 1);
        };
    }

    private static boolean isCompatible(NetworkEndpoint e, boolean lan, boolean fiber, boolean power, boolean hdmi, boolean usb,
                                        @Nullable NetworkEndpoint pending) {
        if (lan) {
            if (pending != null) return NetworkHelper.canLinkLan(pending, e);
            Kind k = e.kind();
            return k == Kind.ROUTER_PORT || k == Kind.ROUTER_WAN || k == Kind.SWITCH_PORT
                    || k == Kind.PLAIN_SWITCH_PORT || k == Kind.STANDALONE_SWITCH_PORT
                    || k == Kind.MANAGED_SWITCH_PORT
                    || k == Kind.SERVER || k == Kind.LAPTOP || k == Kind.PC || k == Kind.ONT_LAN;
        }
        if (fiber) {
            if (pending != null) return NetworkHelper.canLinkFiber(pending, e);
            return NetworkHelper.isFiberKind(e.kind());
        }
        if (power) {
            if (pending != null) return NetworkHelper.canLinkPower(pending, e);
            return e.kind() == Kind.GENERATOR || e.kind() == Kind.CONVERTER || e.kind() == Kind.RACK_POWER
                    || e.kind() == Kind.PC_POWER || e.kind() == Kind.PANEL_INPUT || e.kind() == Kind.PANEL_OUTPUT;
        }
        if (hdmi) {
            if (pending != null) return NetworkHelper.canLinkHdmi(pending, e);
            return e.kind() == Kind.PC_HDMI || e.kind() == Kind.MONITOR_HDMI;
        }
        if (usb) {
            if (pending != null) return NetworkHelper.canLinkUsb(pending, e);
            return e.kind() == Kind.PC_USB || e.kind() == Kind.KEYBOARD_USB;
        }
        return false;
    }

    private static boolean tooFar(NetworkEndpoint a, NetworkEndpoint b, boolean lan, boolean fiber, boolean power,
                                  boolean hdmi, boolean usb, List<BlockPos> via) {
        if (lan) return NetworkHelper.lanRouteTooFar(a, b, via);
        if (hdmi) return NetworkHelper.hdmiRouteTooFar(a, b, via);
        if (usb) return NetworkHelper.usbRouteTooFar(a, b, via);
        return false; // fiber and power cables have no length limit
    }

    private static List<Marker> scan(Level level, BlockPos center, boolean lan, boolean fiber, boolean power, boolean hdmi, boolean usb,
                                     @Nullable NetworkEndpoint pending, List<BlockPos> via) {
        List<Marker> out = new ArrayList<>();
        int r = fiber ? 28 : 16;
        int ry = fiber ? 10 : 8;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = center.getX() - r; x <= center.getX() + r; x++) {
            for (int z = center.getZ() - r; z <= center.getZ() + r; z++) {
                for (int y = center.getY() - ry; y <= center.getY() + ry; y++) {
                    pos.set(x, y, z);
                    if (!level.isLoaded(pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) continue;
                    if (state.getBlock() instanceof ServerRackBlock) {
                        if (state.getValue(ServerRackBlock.HALF) != DoubleBlockHalf.LOWER) continue;
                        BlockPos rackPos = pos.immutable();
                        if (((ServerRackBlock) state.getBlock()).hasBuiltInSwitch()) {
                            for (int p = 0; p < RackLayout.SWITCH_PORT_COUNT; p++) {
                                add(out, level, new NetworkEndpoint(Kind.SWITCH_PORT, rackPos, p), lan, fiber, power, hdmi, usb, pending, via);
                            }
                        }
                        ServerRackBlockEntity rack = ServerRackBlock.getRack(level, rackPos);
                        if (rack != null) {
                            for (int slot = 0; slot < RackLayout.SLOT_COUNT; slot++) {
                                if (!rack.getServer(slot).isEmpty()) {
                                    add(out, level, new NetworkEndpoint(Kind.SERVER, rackPos, slot), lan, fiber, power, hdmi, usb, pending, via);
                                }
                                for (int u = slot * RackLayout.SERVER_U; u < (slot + 1) * RackLayout.SERVER_U; u++) {
                                    var switchStack = rack.getSwitch(u);
                                    if (!switchStack.isEmpty()) {
                                        Kind swKind = com.createdatacenters.content.isp.RackDevices.isManagedSwitch(switchStack)
                                                ? Kind.MANAGED_SWITCH_PORT : Kind.PLAIN_SWITCH_PORT;
                                        for (int p = 0; p < RackLayout.PLAIN_SWITCH_PORTS; p++) {
                                            add(out, level, new NetworkEndpoint(swKind, rackPos,
                                                    RackLayout.plainSwitchPort(u, p)), lan, fiber, power, hdmi, usb, pending, via);
                                        }
                                    }
                                }
                                for (int sub = 0; sub < RackLayout.RACK_DEVICES_PER_SLOT; sub++) {
                                    int idx = RackLayout.deviceIndex(slot, sub);
                                    RackDevices.DeviceKind kind = RackDevices.kindOf(rack.getDevice(idx));
                                    if (kind == null) continue;
                                    Kind fiberKind = RackDevices.fiberKind(kind);
                                    for (int fp = 0; fp < RackLayout.RACK_DEVICE_FIBER_PORTS; fp++) {
                                        add(out, level, new NetworkEndpoint(fiberKind, rackPos,
                                                RackDevices.encodeFiberPort(idx, fp)), lan, fiber, power, hdmi, usb, pending, via);
                                    }
                                }
                            }
                        }
                    } else if (state.getBlock() instanceof RouterBlock) {
                        BlockPos p = pos.immutable();
                        add(out, level, new NetworkEndpoint(Kind.ROUTER_WAN, p, 0), lan, fiber, power, hdmi, usb, pending, via);
                        for (int port = 0; port < RouterBlock.PORT_COUNT; port++) {
                            add(out, level, new NetworkEndpoint(Kind.ROUTER_PORT, p, port), lan, fiber, power, hdmi, usb, pending, via);
                        }
                    } else if (state.getBlock() instanceof OntBlock) {
                        BlockPos p = pos.immutable();
                        add(out, level, new NetworkEndpoint(Kind.ONT_LAN, p, 0), lan, fiber, power, hdmi, usb, pending, via);
                        add(out, level, new NetworkEndpoint(Kind.ONT_FIBER, p, 0), lan, fiber, power, hdmi, usb, pending, via);
                    } else if (state.getBlock() instanceof StandaloneSwitchBlock) {
                        BlockPos p = pos.immutable();
                        for (int port = 0; port < RackLayout.PLAIN_SWITCH_PORTS; port++) {
                            add(out, level, new NetworkEndpoint(Kind.STANDALONE_SWITCH_PORT, p, port), lan, fiber, power, hdmi, usb, pending, via);
                        }
                    } else if (state.getBlock() instanceof ManagedSwitchBlock) {
                        BlockPos p = pos.immutable();
                        for (int port = 0; port < RackLayout.PLAIN_SWITCH_PORTS; port++) {
                            add(out, level, new NetworkEndpoint(Kind.MANAGED_SWITCH_PORT, p, port), lan, fiber, power, hdmi, usb, pending, via);
                        }
                    } else if (state.getBlock() instanceof LaptopBlock) {
                        add(out, level, new NetworkEndpoint(Kind.LAPTOP, pos.immutable(), 0), lan, fiber, power, hdmi, usb, pending, via);
                    } else if (state.getBlock() instanceof PcBlock) {
                        BlockPos p = pos.immutable();
                        if (state.getValue(PcBlock.CLOSED)) {
                            add(out, level, new NetworkEndpoint(Kind.PC, p, 0), lan, fiber, power, hdmi, usb, pending, via);
                        }
                        add(out, level, new NetworkEndpoint(Kind.PC_HDMI, p, 0), lan, fiber, power, hdmi, usb, pending, via);
                        add(out, level, new NetworkEndpoint(Kind.PC_USB, p, 0), lan, fiber, power, hdmi, usb, pending, via);
                        add(out, level, new NetworkEndpoint(Kind.PC_POWER, p, 0), lan, fiber, power, hdmi, usb, pending, via);
                    } else if (state.getBlock() instanceof MonitorBlock) {
                        add(out, level, new NetworkEndpoint(Kind.MONITOR_HDMI, pos.immutable(), 0), lan, fiber, power, hdmi, usb, pending, via);
                    } else if (state.getBlock() instanceof KeyboardBlock) {
                        add(out, level, new NetworkEndpoint(Kind.KEYBOARD_USB, pos.immutable(), 0), lan, fiber, power, hdmi, usb, pending, via);
                    } else if (state.getBlock() instanceof ServerBlock && state.getValue(ServerBlock.CLOSED)) {
                        add(out, level, new NetworkEndpoint(Kind.SERVER, pos.immutable(), -1), lan, fiber, power, hdmi, usb, pending, via);
                    } else if (state.getBlock() instanceof PowerGeneratorBlock) {
                        add(out, level, new NetworkEndpoint(Kind.GENERATOR, pos.immutable(), 0), lan, fiber, power, hdmi, usb, pending, via);
                    } else if (state.getBlock() instanceof EnergyConverterBlock) {
                        add(out, level, new NetworkEndpoint(Kind.CONVERTER, pos.immutable(), 0), lan, fiber, power, hdmi, usb, pending, via);
                    } else if (state.getBlock() instanceof PowerPanelBlock) {
                        BlockPos p = pos.immutable();
                        add(out, level, new NetworkEndpoint(Kind.PANEL_INPUT, p, 0), lan, fiber, power, hdmi, usb, pending, via);
                        for (int o = 0; o < PowerPanelBlock.OUTPUT_COUNT; o++) {
                            add(out, level, new NetworkEndpoint(Kind.PANEL_OUTPUT, p, o), lan, fiber, power, hdmi, usb, pending, via);
                        }
                    }
                }
            }
        }
        return out;
    }

    private static void add(List<Marker> out, Level level, NetworkEndpoint ep, boolean lan, boolean fiber,
                            boolean power, boolean hdmi, boolean usb, @Nullable NetworkEndpoint pending, List<BlockPos> via) {
        if (!isCompatible(ep, lan, fiber, power, hdmi, usb, pending)) return;
        if (ClientNetwork.isLinked(ep)) return;
        if (pending != null && tooFar(pending, ep, lan, fiber, power, hdmi, usb, via)) return;
        Vec3 anchor = CableRenderer.anchor(level, ep);
        if (anchor != null) out.add(new Marker(ep, anchor));
    }
}
