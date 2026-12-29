package com.createdatacenters.content.network;

import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.content.pc.PcNetwork;
import com.createdatacenters.dcos.DcosServerSessions;
import com.createdatacenters.registry.CDItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

/**
 * Server-side cable cutting: validates the cut request from the cutters item, removes the link,
 * drops the matching cable item and syncs clients.
 */
public final class CableCutting {
    private CableCutting() {}

    public static void handle(CutCablePayload payload, ServerPlayer player) {
        Level level = player.level();
        NetworkEndpoint a = payload.a();
        NetworkEndpoint b = payload.b();
        if (a == null || b == null) return;
        NetworkData net = NetworkData.get(level);
        NetworkData.Link target = null;
        for (NetworkData.Link link : net.links()) {
            if ((link.a().equals(a) && link.b().equals(b)) || (link.a().equals(b) && link.b().equals(a))) {
                target = link;
                break;
            }
        }
        if (target == null) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.no_cable_to_cut")
                    .withStyle(ChatFormatting.RED), true);
            return;
        }
        Vec3 hit = payload.hit();
        if (hit == null || hit.distanceToSqr(player.getEyePosition()) > 8.0 * 8.0 || !nearLink(target, hit)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.cable_too_far")
                    .withStyle(ChatFormatting.RED), true);
            return;
        }
        NetworkData.removeLink(level, target.a(), target.b());
        if (target.a().kind() == Kind.MONITOR_HDMI) PcNetwork.refreshMonitor(level, target.a().pos());
        if (target.b().kind() == Kind.MONITOR_HDMI) PcNetwork.refreshMonitor(level, target.b().pos());
        if (target.a().kind() == Kind.PC_HDMI || target.a().kind() == Kind.PC_USB) PcNetwork.resetTerminal(level, target.a().pos());
        if (target.b().kind() == Kind.PC_HDMI || target.b().kind() == Kind.PC_USB) PcNetwork.resetTerminal(level, target.b().pos());
        if (target.a().kind() == Kind.PC_POWER) PcNetwork.powerOff(level, target.a().pos());
        if (target.b().kind() == Kind.PC_POWER) PcNetwork.powerOff(level, target.b().pos());
        BlockPos dropPos = BlockPos.containing(hit);
        Block.popResource(level, dropPos, new ItemStack(dropItem(target)));
        level.playSound(null, dropPos, SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.5f, 1.5f);
        player.displayClientMessage(Component.translatable("message.create_datacenters.cable_cut"), true);
    }

    private static boolean nearLink(NetworkData.Link link, Vec3 hit) {
        BlockPos a = link.a().pos();
        BlockPos b = link.b().pos();
        double minX = Math.min(a.getX(), b.getX());
        double minY = Math.min(a.getY(), b.getY());
        double minZ = Math.min(a.getZ(), b.getZ());
        double maxX = Math.max(a.getX(), b.getX());
        double maxY = Math.max(a.getY(), b.getY());
        double maxZ = Math.max(a.getZ(), b.getZ());
        for (BlockPos wp : link.via()) {
            minX = Math.min(minX, wp.getX());
            minY = Math.min(minY, wp.getY());
            minZ = Math.min(minZ, wp.getZ());
            maxX = Math.max(maxX, wp.getX());
            maxY = Math.max(maxY, wp.getY());
            maxZ = Math.max(maxZ, wp.getZ());
        }
        return hit.x >= minX - 8 && hit.x <= maxX + 9
                && hit.y >= minY - 8 && hit.y <= maxY + 9
                && hit.z >= minZ - 8 && hit.z <= maxZ + 9;
    }

    private static Item dropItem(NetworkData.Link link) {
        Kind ka = link.a().kind();
        Kind kb = link.b().kind();
        if (ka == Kind.GENERATOR || ka == Kind.CONVERTER || ka == Kind.RACK_POWER || ka == Kind.PC_POWER
                || kb == Kind.GENERATOR || kb == Kind.CONVERTER || kb == Kind.RACK_POWER || kb == Kind.PC_POWER) {
            return CDItems.POWER_CABLE.get();
        }
        if (NetworkHelper.isFiberKind(ka) || NetworkHelper.isFiberKind(kb)) {
            return CDItems.FIBER_CABLE.get();
        }
        if (PcNetwork.isHdmiKind(ka) || PcNetwork.isHdmiKind(kb)) {
            return CDItems.HDMI_CABLE.get();
        }
        if (PcNetwork.isUsbKind(ka) || PcNetwork.isUsbKind(kb)) {
            return CDItems.USB_CABLE.get();
        }
        return CDItems.LAN_CABLE.get();
    }
}
