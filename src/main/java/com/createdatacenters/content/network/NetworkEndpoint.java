package com.createdatacenters.content.network;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/** One end of a cable: what kind of device, where it is and which port. */
public record NetworkEndpoint(Kind kind, BlockPos pos, int port) {
    public enum Kind {
        ROUTER_PORT, SWITCH_PORT, SERVER, GENERATOR, RACK_POWER,
        ROUTER_WAN, LAPTOP, ONT_FIBER, ONT_LAN,
        CORE_FIBER, EDGE_FIBER, OLT_FIBER, PLAIN_SWITCH_PORT, STANDALONE_SWITCH_PORT,
        PANEL_INPUT, PANEL_OUTPUT, PC, PC_HDMI, MONITOR_HDMI,
        PC_USB, KEYBOARD_USB, PC_POWER, MANAGED_SWITCH_PORT, CONVERTER
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("kind", kind.name());
        tag.putInt("x", pos.getX());
        tag.putInt("y", pos.getY());
        tag.putInt("z", pos.getZ());
        tag.putInt("port", port);
        return tag;
    }

    public static NetworkEndpoint load(CompoundTag tag) {
        Kind kind;
        try {
            kind = Kind.valueOf(tag.getString("kind"));
        } catch (IllegalArgumentException e) {
            kind = Kind.SERVER;
        }
        return new NetworkEndpoint(kind, new BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z")), tag.getInt("port"));
    }

    public Component describe() {
        return switch (kind) {
            case ROUTER_PORT -> Component.translatable("endpoint.create_datacenters.router", port + 1);
            case SWITCH_PORT -> Component.translatable("endpoint.create_datacenters.switch", port + 1);
            case SERVER -> Component.translatable("endpoint.create_datacenters.server");
            case GENERATOR -> Component.translatable("endpoint.create_datacenters.generator");
            case RACK_POWER -> Component.translatable("endpoint.create_datacenters.rack");
            case ROUTER_WAN -> Component.translatable("endpoint.create_datacenters.router_wan");
            case LAPTOP -> Component.translatable("endpoint.create_datacenters.laptop");
            case ONT_FIBER -> Component.translatable("endpoint.create_datacenters.ont_fiber");
            case ONT_LAN -> Component.translatable("endpoint.create_datacenters.ont_lan");
            case CORE_FIBER -> Component.translatable("endpoint.create_datacenters.core_fiber");
            case EDGE_FIBER -> Component.translatable("endpoint.create_datacenters.edge_fiber");
            case OLT_FIBER -> Component.translatable("endpoint.create_datacenters.olt_fiber");
            case PLAIN_SWITCH_PORT -> Component.translatable("endpoint.create_datacenters.plain_switch", port % 8 + 1);
            case STANDALONE_SWITCH_PORT -> Component.translatable("endpoint.create_datacenters.standalone_switch", port + 1);
            case PANEL_INPUT -> Component.translatable("endpoint.create_datacenters.panel_input");
            case PANEL_OUTPUT -> Component.translatable("endpoint.create_datacenters.panel_output", port + 1);
            case PC -> Component.translatable("endpoint.create_datacenters.pc");
            case PC_HDMI -> Component.translatable("endpoint.create_datacenters.pc_hdmi");
            case MONITOR_HDMI -> Component.translatable("endpoint.create_datacenters.monitor_hdmi");
            case PC_USB -> Component.translatable("endpoint.create_datacenters.pc_usb");
            case KEYBOARD_USB -> Component.translatable("endpoint.create_datacenters.keyboard_usb");
            case PC_POWER -> Component.translatable("endpoint.create_datacenters.pc_power");
            case MANAGED_SWITCH_PORT -> Component.translatable("endpoint.create_datacenters.managed_switch", port + 1);
            case CONVERTER -> Component.translatable("endpoint.create_datacenters.converter");
        };
    }

    @Override
    public String toString() {
        return kind.name().toLowerCase(Locale.ROOT) + "@" + pos.toShortString() + ":" + port;
    }
}
