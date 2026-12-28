package com.createdatacenters.content.isp;

import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.registry.CDItems;
import com.createdatacenters.util.RackLayout;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;

/** Mapping helpers for the 2U ISP devices mounted in a rack. */
public final class RackDevices {
    private RackDevices() {}

    public enum DeviceKind {CORE, EDGE, OLT}

    @Nullable
    public static DeviceKind kindOf(ItemStack stack) {
        if (stack.isEmpty()) return null;
        if (stack.is(CDItems.ISP_CORE_ROUTER.get())) return DeviceKind.CORE;
        if (stack.is(CDItems.ISP_EDGE_ROUTER.get())) return DeviceKind.EDGE;
        if (stack.is(CDItems.ISP_OLT.get())) return DeviceKind.OLT;
        return null;
    }

    public static boolean isPlainSwitch(ItemStack stack) {
        return !stack.isEmpty() && stack.is(CDItems.ETHERNET_SWITCH.get());
    }

    public static boolean isManagedSwitch(ItemStack stack) {
        return !stack.isEmpty() && stack.is(CDItems.MANAGED_SWITCH_1U.get());
    }

    public static boolean isRackSwitch(ItemStack stack) {
        return isPlainSwitch(stack) || isManagedSwitch(stack);
    }

    public static Kind fiberKind(DeviceKind kind) {
        return switch (kind) {
            case CORE -> Kind.CORE_FIBER;
            case EDGE -> Kind.EDGE_FIBER;
            case OLT -> Kind.OLT_FIBER;
        };
    }

    @Nullable
    public static DeviceKind kindOfFiber(Kind kind) {
        return switch (kind) {
            case CORE_FIBER -> DeviceKind.CORE;
            case EDGE_FIBER -> DeviceKind.EDGE;
            case OLT_FIBER -> DeviceKind.OLT;
            default -> null;
        };
    }

    /** Encodes device index (slot*3+sub) and fiber port into a NetworkEndpoint port value. */
    public static int encodeFiberPort(int deviceIndex, int fiberPort) {
        return deviceIndex * RackLayout.RACK_DEVICE_FIBER_PORTS + fiberPort;
    }

    public static int deviceIndexFromPort(int port) {
        return Math.floorDiv(port, RackLayout.RACK_DEVICE_FIBER_PORTS);
    }

    public static int fiberPortFromPort(int port) {
        return Math.floorMod(port, RackLayout.RACK_DEVICE_FIBER_PORTS);
    }
}
