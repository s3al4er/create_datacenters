package com.createdatacenters.client;

import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.content.pc.KeyboardBlock;
import com.createdatacenters.content.pc.MonitorBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.pc.PcBlockEntity;
import com.createdatacenters.content.pc.PcNetwork;
import com.createdatacenters.content.pc.PcPart;
import com.createdatacenters.content.pc.PcNetwork.HdmiLink;
import com.createdatacenters.content.pc.PcNetwork.UsbLink;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.List;

/** Client-only entry point used by monitor/keyboard blocks to open a PC's DCOS terminal. */
@OnlyIn(Dist.CLIENT)
public final class ClientPcHooks {
    private ClientPcHooks() {}

    public static void openFromMonitor(BlockPos monitorPos) {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) return;
        BlockPos pcPos = pcForMonitor(level, monitorPos);
        if (pcPos != null && canOpen(level, pcPos)) {
            DcosSessions.openLaptop(pcPos);
        }
    }

    public static void openFromKeyboard(BlockPos keyPos) {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) return;
        BlockPos pcPos = PcNetwork.findPcForKeyboard(level, keyPos, usbLinks());
        if (pcPos != null && canOpen(level, pcPos)) {
            DcosSessions.openLaptop(pcPos);
        }
    }

    private static List<HdmiLink> hdmiLinks() {
        List<HdmiLink> out = new ArrayList<>();
        for (ClientNetwork.LinkView link : ClientNetwork.links()) {
            NetworkEndpoint a = link.a();
            NetworkEndpoint b = link.b();
            if (a.kind() == Kind.PC_HDMI && b.kind() == Kind.MONITOR_HDMI) {
                out.add(new HdmiLink(a.pos(), b.pos()));
            } else if (a.kind() == Kind.MONITOR_HDMI && b.kind() == Kind.PC_HDMI) {
                out.add(new HdmiLink(b.pos(), a.pos()));
            }
        }
        return out;
    }

    private static List<UsbLink> usbLinks() {
        List<UsbLink> out = new ArrayList<>();
        for (ClientNetwork.LinkView link : ClientNetwork.links()) {
            NetworkEndpoint a = link.a();
            NetworkEndpoint b = link.b();
            if (a.kind() == Kind.PC_USB && b.kind() == Kind.KEYBOARD_USB) {
                out.add(new UsbLink(a.pos(), b.pos()));
            } else if (a.kind() == Kind.KEYBOARD_USB && b.kind() == Kind.PC_USB) {
                out.add(new UsbLink(b.pos(), a.pos()));
            }
        }
        return out;
    }

    private static BlockPos pcForMonitor(Level level, BlockPos monitorPos) {
        for (HdmiLink link : hdmiLinks()) {
            if (link.monitorPos().equals(monitorPos)) return link.pcPos();
        }
        return null;
    }

    private static boolean canOpen(Level level, BlockPos pcPos) {
        BlockState state = level.getBlockState(pcPos);
        if (!(state.getBlock() instanceof PcBlock) || !state.getValue(PcBlock.CLOSED)) return false;
        PcBlockEntity be = PcBlock.getBlockEntity(level, pcPos);
        if (be == null || !be.getData().isOn() || !be.getData().has(PcPart.GPU)) return false;
        BlockPos monitor = null;
        for (HdmiLink link : hdmiLinks()) {
            if (link.pcPos().equals(pcPos)) {
                monitor = link.monitorPos();
                break;
            }
        }
        if (monitor == null || !(level.getBlockState(monitor).getBlock() instanceof MonitorBlock)) return false;
        for (UsbLink link : usbLinks()) {
            if (link.pcPos().equals(pcPos)
                    && level.getBlockState(link.keyboardPos()).getBlock() instanceof KeyboardBlock) {
                return true;
            }
        }
        return false;
    }
}
