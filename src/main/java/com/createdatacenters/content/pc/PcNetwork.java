package com.createdatacenters.content.pc;

import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.dcos.DcosServerSessions;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Server-side helpers for PC cables (HDMI monitor link, USB keyboard link, power state) and
 * terminal validation. All methods here that touch {@link NetworkData} are server-side only;
 * client code uses {@code ClientPcHooks} with the synced link list instead.
 */
public final class PcNetwork {
    private PcNetwork() {}

    /** A resolved HDMI link between one PC and one monitor. */
    public record HdmiLink(BlockPos pcPos, BlockPos monitorPos) {}

    /** A resolved USB link between one PC and one keyboard. */
    public record UsbLink(BlockPos pcPos, BlockPos keyboardPos) {}

    public static boolean isHdmiKind(Kind kind) {
        return kind == Kind.PC_HDMI || kind == Kind.MONITOR_HDMI;
    }

    public static boolean isUsbKind(Kind kind) {
        return kind == Kind.PC_USB || kind == Kind.KEYBOARD_USB;
    }

    public static List<HdmiLink> hdmiLinks(NetworkData data) {
        List<HdmiLink> out = new ArrayList<>();
        for (NetworkData.Link link : data.links()) {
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

    public static List<UsbLink> usbLinks(NetworkData data) {
        List<UsbLink> out = new ArrayList<>();
        for (NetworkData.Link link : data.links()) {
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

    @Nullable
    public static BlockPos monitorLinkedTo(Level level, BlockPos pcPos) {
        NetworkEndpoint pcHdmi = new NetworkEndpoint(Kind.PC_HDMI, pcPos, 0);
        for (NetworkEndpoint partner : NetworkData.get(level).partnersOf(pcHdmi)) {
            if (partner.kind() == Kind.MONITOR_HDMI) return partner.pos();
        }
        return null;
    }

    public static List<BlockPos> monitorsLinkedTo(Level level, BlockPos pcPos) {
        List<BlockPos> out = new ArrayList<>();
        NetworkEndpoint pcHdmi = new NetworkEndpoint(Kind.PC_HDMI, pcPos, 0);
        for (NetworkEndpoint partner : NetworkData.get(level).partnersOf(pcHdmi)) {
            if (partner.kind() == Kind.MONITOR_HDMI) out.add(partner.pos());
        }
        return out;
    }

    @Nullable
    public static BlockPos pcLinkedToMonitor(Level level, BlockPos monitorPos) {
        NetworkEndpoint monitorHdmi = new NetworkEndpoint(Kind.MONITOR_HDMI, monitorPos, 0);
        for (NetworkEndpoint partner : NetworkData.get(level).partnersOf(monitorHdmi)) {
            if (partner.kind() == Kind.PC_HDMI) return partner.pos();
        }
        return null;
    }

    @Nullable
    public static BlockPos keyboardLinkedTo(Level level, BlockPos pcPos) {
        NetworkEndpoint pcUsb = new NetworkEndpoint(Kind.PC_USB, pcPos, 0);
        for (NetworkEndpoint partner : NetworkData.get(level).partnersOf(pcUsb)) {
            if (partner.kind() == Kind.KEYBOARD_USB
                    && level.getBlockState(partner.pos()).getBlock() instanceof KeyboardBlock) return partner.pos();
        }
        return null;
    }

    @Nullable
    public static BlockPos pcLinkedToKeyboard(Level level, BlockPos keyboardPos) {
        NetworkEndpoint keyboardUsb = new NetworkEndpoint(Kind.KEYBOARD_USB, keyboardPos, 0);
        for (NetworkEndpoint partner : NetworkData.get(level).partnersOf(keyboardUsb)) {
            if (partner.kind() == Kind.PC_USB
                    && level.getBlockState(partner.pos()).getBlock() instanceof PcBlock) return partner.pos();
        }
        return null;
    }

    /** Turns a monitor's screen on iff it is linked by HDMI to a closed, powered-on PC with a display GPU. */
    public static void refreshMonitor(Level level, BlockPos monitorPos) {
        if (level == null || level.isClientSide) return;
        BlockState state = level.getBlockState(monitorPos);
        if (!(state.getBlock() instanceof MonitorBlock)) return;
        boolean on = false;
        BlockPos pcPos = pcLinkedToMonitor(level, monitorPos);
        if (pcPos != null) {
            BlockState pcState = level.getBlockState(pcPos);
            PcBlockEntity be = PcBlock.getBlockEntity(level, pcPos);
            on = pcState.getBlock() instanceof PcBlock
                    && pcState.getValue(PcBlock.CLOSED)
                    && be != null && be.getData().isOn() && be.getData().has(PcPart.GPU);
        }
        if (state.getValue(MonitorBlock.ON) != on) {
            level.setBlock(monitorPos, state.setValue(MonitorBlock.ON, on), Block.UPDATE_ALL);
        }
    }

    public static void refreshMonitorForPc(Level level, BlockPos pcPos) {
        if (level == null || level.isClientSide) return;
        for (BlockPos monitorPos : monitorsLinkedTo(level, pcPos)) refreshMonitor(level, monitorPos);
    }

    public static void refreshMonitors(Level level, List<BlockPos> monitorPositions) {
        if (level == null || level.isClientSide) return;
        for (BlockPos monitorPos : monitorPositions) refreshMonitor(level, monitorPos);
    }

    /** Immediately powers off the PC and resets its terminal session (used when its power cable is cut). */
    public static void powerOff(Level level, BlockPos pcPos) {
        if (level == null || level.isClientSide) return;
        PcBlockEntity be = PcBlock.getBlockEntity(level, pcPos);
        if (be != null && be.getData().isOn()) {
            be.getData().setOn(false);
            be.dataChanged();
        }
        if (level instanceof ServerLevel sl) DcosServerSessions.reset(sl, pcPos);
        refreshMonitorForPc(level, pcPos);
    }

    /** Resets only the terminal session (used when HDMI/USB cables are unplugged or the monitor/keyboard breaks). */
    public static void resetTerminal(Level level, BlockPos pcPos) {
        if (level instanceof ServerLevel sl) DcosServerSessions.reset(sl, pcPos);
    }

    /** Returns the lang key explaining why the PC cannot show a terminal, or null when it can. */
    @Nullable
    public static String terminalErrorKey(Level level, BlockPos pcPos) {
        BlockState state = level.getBlockState(pcPos);
        if (!(state.getBlock() instanceof PcBlock)) return "message.create_datacenters.pc_not_assembled";
        if (!state.getValue(PcBlock.CLOSED)) return "message.create_datacenters.pc_case_open";
        PcBlockEntity be = PcBlock.getBlockEntity(level, pcPos);
        if (be == null || !be.getData().isOn()) return "message.create_datacenters.pc_powered_off";
        BlockPos monitor = monitorLinkedTo(level, pcPos);
        if (monitor == null || !(level.getBlockState(monitor).getBlock() instanceof MonitorBlock)) {
            return "message.create_datacenters.pc_no_monitor";
        }
        if (!be.getData().has(PcPart.GPU)) return "message.create_datacenters.pc_no_display_gpu";
        if (keyboardLinkedTo(level, pcPos) == null) return "message.create_datacenters.pc_no_keyboard";
        return null;
    }

    public static boolean canUseTerminal(Level level, BlockPos pcPos) {
        return terminalErrorKey(level, pcPos) == null;
    }

    /**
     * Picks the PC whose USB link is attached to the keyboard. Each keyboard has one USB port, so
     * the result is deterministic and identical on the client and the server.
     */
    @Nullable
    public static BlockPos findPcForKeyboard(Level level, BlockPos keyPos, List<UsbLink> links) {
        for (UsbLink link : links) {
            if (!link.keyboardPos().equals(keyPos)) continue;
            BlockPos pcPos = link.pcPos();
            BlockState pcState = level.getBlockState(pcPos);
            if (!(pcState.getBlock() instanceof PcBlock) || !pcState.getValue(PcBlock.CLOSED)) continue;
            PcBlockEntity be = PcBlock.getBlockEntity(level, pcPos);
            if (be == null || !be.getData().isOn()) continue;
            return pcPos;
        }
        return null;
    }
}
