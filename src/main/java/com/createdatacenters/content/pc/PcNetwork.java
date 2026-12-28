package com.createdatacenters.content.pc;

import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Server-side helpers for the PC <-> monitor HDMI link, monitor power state and keyboard lookup.
 * All methods here that touch {@link NetworkData} are server-side only; client code uses
 * {@code ClientPcHooks} with the synced link list instead.
 */
public final class PcNetwork {
    private PcNetwork() {}

    /** Keyboard has to be placed within this many blocks of the monitor to be usable. */
    public static final int KEYBOARD_RANGE = 8;

    /** A resolved HDMI link between one PC and one monitor. */
    public record HdmiLink(BlockPos pcPos, BlockPos monitorPos) {}

    public static boolean isHdmiKind(Kind kind) {
        return kind == Kind.PC_HDMI || kind == Kind.MONITOR_HDMI;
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

    /** Turns a monitor's screen on iff it is linked by HDMI to a closed, powered-on PC. */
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

    public static boolean hasKeyboardNear(Level level, BlockPos monitorPos) {
        int r = KEYBOARD_RANGE;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = monitorPos.getX() - r; x <= monitorPos.getX() + r; x++) {
            for (int y = monitorPos.getY() - r; y <= monitorPos.getY() + r; y++) {
                for (int z = monitorPos.getZ() - r; z <= monitorPos.getZ() + r; z++) {
                    p.set(x, y, z);
                    if (!level.isLoaded(p)) continue;
                    if (level.getBlockState(p).getBlock() instanceof KeyboardBlock) return true;
                }
            }
        }
        return false;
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
        if (!hasKeyboardNear(level, monitor)) return "message.create_datacenters.pc_no_keyboard";
        return null;
    }

    public static boolean canUseTerminal(Level level, BlockPos pcPos) {
        return terminalErrorKey(level, pcPos) == null;
    }

    /**
     * Picks the PC whose HDMI-connected monitor is nearest to the keyboard (deterministic order:
     * distance, then block coordinates) so client and server agree on the same machine.
     */
    @Nullable
    public static BlockPos findPcForKeyboard(Level level, BlockPos keyPos, List<HdmiLink> links) {
        double maxSq = (double) KEYBOARD_RANGE * KEYBOARD_RANGE;
        HdmiLink best = null;
        double bestDist = Double.MAX_VALUE;
        for (HdmiLink link : links) {
            BlockPos monitor = link.monitorPos();
            if (!level.isLoaded(monitor) || !(level.getBlockState(monitor).getBlock() instanceof MonitorBlock)) continue;
            double d = monitor.distSqr(keyPos);
            if (d > maxSq) continue;
            BlockPos pcPos = link.pcPos();
            BlockState pcState = level.getBlockState(pcPos);
            if (!(pcState.getBlock() instanceof PcBlock) || !pcState.getValue(PcBlock.CLOSED)) continue;
            PcBlockEntity be = PcBlock.getBlockEntity(level, pcPos);
            if (be == null || !be.getData().isOn()) continue;
            if (best == null || d < bestDist || (d == bestDist && comparePos(monitor, best.monitorPos()) < 0)) {
                best = link;
                bestDist = d;
            }
        }
        return best == null ? null : best.pcPos();
    }

    private static int comparePos(BlockPos a, BlockPos b) {
        if (a.getX() != b.getX()) return Integer.compare(a.getX(), b.getX());
        if (a.getY() != b.getY()) return Integer.compare(a.getY(), b.getY());
        return Integer.compare(a.getZ(), b.getZ());
    }
}
