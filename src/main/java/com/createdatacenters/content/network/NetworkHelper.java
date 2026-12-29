package com.createdatacenters.content.network;

import com.createdatacenters.content.isp.RackDevices;
import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.power.PowerPanelBlock;
import com.createdatacenters.content.laptop.LaptopBlock;
import com.createdatacenters.content.pc.KeyboardBlock;
import com.createdatacenters.content.pc.MonitorBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.util.RackLayout;
import net.minecraft.world.item.ItemStack;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/** Shared logic for cable endpoints, link validation and messages. */
public final class NetworkHelper {
    private NetworkHelper() {}

    /** LAN cable segment limit in blocks; each cable holder starts a new segment with a fresh limit. */
    public static final int MAX_LAN_SEGMENT_DISTANCE = 100;
    public static final int MAX_HDMI_SEGMENT_DISTANCE = 64;
    public static final int MAX_USB_SEGMENT_DISTANCE = 32;
    private static final String PENDING_TAG = "PendingLink";
    private static final String PENDING_VIA_TAG = "PendingVia";

    public static boolean isNetworkCable(ItemStack stack) {
        return stack.getItem() instanceof LanCableItem || stack.getItem() instanceof PowerCableItem
                || stack.getItem() instanceof FiberCableItem || stack.getItem() instanceof HdmiCableItem
                || stack.getItem() instanceof UsbCableItem;
    }

    // --- pending endpoint stored on the cable item ---------------------------------------------

    @Nullable
    public static NetworkEndpoint getPending(ItemStack stack) {
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom == null) return null;
        CompoundTag root = custom.copyTag();
        if (!root.contains(PENDING_TAG, Tag.TAG_COMPOUND)) return null;
        return NetworkEndpoint.load(root.getCompound(PENDING_TAG));
    }

    public static void setPending(ItemStack stack, @Nullable NetworkEndpoint endpoint) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, root -> {
            if (endpoint == null) {
                root.remove(PENDING_TAG);
                root.remove(PENDING_VIA_TAG);
            } else {
                root.put(PENDING_TAG, endpoint.save());
                root.remove(PENDING_VIA_TAG);
            }
        });
    }

    /** Cable-holder waypoints collected so far while laying this cable (in click order). */
    public static List<BlockPos> getPendingWaypoints(ItemStack stack) {
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom == null) return List.of();
        CompoundTag root = custom.copyTag();
        if (!root.contains(PENDING_VIA_TAG, Tag.TAG_LIST)) return List.of();
        ListTag list = root.getList(PENDING_VIA_TAG, Tag.TAG_COMPOUND);
        List<BlockPos> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            out.add(new BlockPos(c.getInt("x"), c.getInt("y"), c.getInt("z")));
        }
        return out;
    }

    private static void setPendingWaypoints(ItemStack stack, List<BlockPos> waypoints) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, root -> {
            if (waypoints.isEmpty()) {
                root.remove(PENDING_VIA_TAG);
            } else {
                ListTag list = new ListTag();
                for (BlockPos pos : waypoints) {
                    CompoundTag c = new CompoundTag();
                    c.putInt("x", pos.getX());
                    c.putInt("y", pos.getY());
                    c.putInt("z", pos.getZ());
                    list.add(c);
                }
                root.put(PENDING_VIA_TAG, list);
            }
        });
    }

    /** Adds a holder waypoint to the pending cable route. Returns null on success or an error key. */
    @Nullable
    public static String addPendingWaypoint(ItemStack stack, BlockPos pos) {
        List<BlockPos> current = new ArrayList<>(getPendingWaypoints(stack));
        BlockPos immutable = pos.immutable();
        if (!current.isEmpty() && current.get(current.size() - 1).equals(immutable)) {
            return "message.create_datacenters.holder_duplicate";
        }
        if (current.contains(immutable)) return "message.create_datacenters.holder_duplicate";
        current.add(immutable);
        setPendingWaypoints(stack, current);
        return null;
    }

    /** Handles a click on a cable holder while holding a network cable; returns true when handled. */
    public static boolean tryHolderClick(Level level, Player player, ItemStack stack, BlockState state, BlockPos pos) {
        if (!CableHolderBlock.isHolder(state)) return false;
        if (getPending(stack) == null) {
            error(player, "message.create_datacenters.holder_need_port");
            return true;
        }
        String err = addPendingWaypoint(stack, pos);
        if (err != null) {
            error(player, err);
            return true;
        }
        message(player, "message.create_datacenters.holder_added", getPendingWaypoints(stack).size());
        playClick(level, pos);
        return true;
    }

    // --- resolving what the player clicked ------------------------------------------------------

    /**
     * Turns a click into a LAN endpoint: router port (back face), rack switch port (rear top) or the LAN port of a
     * server (mounted in a rack slot or placed standalone).
     */
    @Nullable
    public static NetworkEndpoint resolveLanEndpoint(Level level, BlockState state, BlockPos pos, Direction clickedFace, Vec3 hitLocation) {
        if (state.getBlock() instanceof StandaloneSwitchBlock) {
            Direction facing = state.getValue(StandaloneSwitchBlock.FACING);
            if (clickedFace != facing && clickedFace != facing.getOpposite()) return null;
            float[] m = RackLayout.toModelPx(pos, hitLocation, facing);
            int port = Mth.clamp(Math.round((m[0] - 3.5f) / 1.25f), 0, RackLayout.PLAIN_SWITCH_PORTS - 1);
            return new NetworkEndpoint(Kind.STANDALONE_SWITCH_PORT, pos, port);
        }
        if (state.getBlock() instanceof ManagedSwitchBlock) {
            Direction facing = state.getValue(ManagedSwitchBlock.FACING);
            if (clickedFace != facing && clickedFace != facing.getOpposite()) return null;
            float[] m = RackLayout.toModelPx(pos, hitLocation, facing);
            int port = Mth.clamp(Math.round((m[0] - 3.5f) / 1.25f), 0, RackLayout.PLAIN_SWITCH_PORTS - 1);
            return new NetworkEndpoint(Kind.MANAGED_SWITCH_PORT, pos, port);
        }
        if (state.getBlock() instanceof PcBlock) {
            if (!state.getValue(PcBlock.CLOSED)) return null;
            Direction facing = state.getValue(PcBlock.FACING);
            if (clickedFace != facing.getOpposite()) return null;
            return new NetworkEndpoint(Kind.PC, pos, 0);
        }
        BlockKind kind = kindOf(state);
        switch (kind) {
            case ROUTER -> {
                Direction facing = state.getValue(RouterBlock.FACING);
                if (clickedFace != facing && clickedFace != facing.getOpposite()) return null;
                float[] m = RackLayout.toModelPx(pos, hitLocation, facing);
                if (m[0] < RackLayout.ROUTER_PORT_X0_PX - 0.65f) {
                    return new NetworkEndpoint(Kind.ROUTER_WAN, pos, 0);
                }
                int port = Mth.clamp(Math.round((m[0] - RackLayout.ROUTER_PORT_X0_PX) / RackLayout.ROUTER_PORT_STEP_PX), 0, RouterBlock.PORT_COUNT - 1);
                return new NetworkEndpoint(Kind.ROUTER_PORT, pos, port);
            }
            case RACK -> {
                BlockPos lowerPos = ServerRackBlock.lowerPos(state, pos);
                BlockState lowerState = level.getBlockState(lowerPos);
                if (!(lowerState.getBlock() instanceof ServerRackBlock)) return null;
                Direction facing = lowerState.getValue(ServerRackBlock.FACING);
                if (clickedFace != facing && clickedFace != facing.getOpposite()) return null;
                float[] m = RackLayout.toModelPx(lowerPos, hitLocation, facing);
                ServerRackBlock rackBlock = (ServerRackBlock) lowerState.getBlock();
                if (rackBlock.hasBuiltInSwitch() && m[1] >= RackLayout.SWITCH_PORT_Y_MIN_PX) {
                    return new NetworkEndpoint(Kind.SWITCH_PORT, lowerPos, RackLayout.switchPortAt(m[0]));
                }
                ServerRackBlockEntity rack = ServerRackBlock.getRack(level, lowerPos);
                if (rack == null) return null;
                int unit = RackLayout.rackUnitAtPx(m[1]);
                if (!rack.getSwitch(unit).isEmpty()) {
                    float uBottom = RackLayout.rackPlainSwitchBottomPx(unit);
                    if (m[1] >= uBottom && m[1] <= uBottom + RackLayout.PLAIN_SWITCH_HEIGHT_PX) {
                        int port = Mth.clamp(Math.round((m[0] - 3.5f) / 1.25f), 0, RackLayout.PLAIN_SWITCH_PORTS - 1);
                        Kind switchKind = com.createdatacenters.content.isp.RackDevices.isManagedSwitch(rack.getSwitch(unit))
                                ? Kind.MANAGED_SWITCH_PORT : Kind.PLAIN_SWITCH_PORT;
                        return new NetworkEndpoint(switchKind, lowerPos, RackLayout.plainSwitchPort(unit, port));
                    }
                }
                int slot = RackLayout.slotAt(m[1] / 16.0);
                if (rack.getServer(slot).isEmpty()) return null;
                return new NetworkEndpoint(Kind.SERVER, lowerPos, slot);
            }
            case SERVER -> {
                if (!state.getValue(ServerBlock.CLOSED)) return null;
                Direction facing = state.getValue(ServerBlock.FACING);
                if (clickedFace != facing && clickedFace != facing.getOpposite()) return null;
                return new NetworkEndpoint(Kind.SERVER, pos, -1);
            }
            case LAPTOP -> {
                return new NetworkEndpoint(Kind.LAPTOP, pos, 0);
            }
            case ONT -> {
                // ONT is a tiny tabletop box: accept the click on any face so the highlighted
                // port works regardless of whether the ray hits the model's top or front face.
                return new NetworkEndpoint(Kind.ONT_LAN, pos, 0);
            }
            default -> {
                return null;
            }
        }
    }

    private enum BlockKind {ROUTER, RACK, SERVER, LAPTOP, PC, ONT, OTHER}

    private static BlockKind kindOf(BlockState state) {
        if (state.getBlock() instanceof RouterBlock) return BlockKind.ROUTER;
        if (state.getBlock() instanceof ServerRackBlock) return BlockKind.RACK;
        if (state.getBlock() instanceof ServerBlock) return BlockKind.SERVER;
        if (state.getBlock() instanceof LaptopBlock) return BlockKind.LAPTOP;
        if (state.getBlock() instanceof PcBlock) return BlockKind.PC;
        if (state.getBlock() instanceof com.createdatacenters.content.isp.OntBlock) return BlockKind.ONT;
        return BlockKind.OTHER;
    }

    /** Which link types are valid with a LAN (Ethernet) cable. */
    public static boolean canLinkLan(NetworkEndpoint a, NetworkEndpoint b) {
        Kind ka = a.kind();
        Kind kb = b.kind();
        boolean rackSwitchA = ka == Kind.SWITCH_PORT || ka == Kind.PLAIN_SWITCH_PORT;
        boolean rackSwitchB = kb == Kind.SWITCH_PORT || kb == Kind.PLAIN_SWITCH_PORT;
        boolean switchKindA = rackSwitchA || ka == Kind.STANDALONE_SWITCH_PORT || ka == Kind.MANAGED_SWITCH_PORT;
        boolean switchKindB = rackSwitchB || kb == Kind.STANDALONE_SWITCH_PORT || kb == Kind.MANAGED_SWITCH_PORT;
        boolean clientA = ka == Kind.SERVER || ka == Kind.LAPTOP || ka == Kind.PC;
        boolean clientB = kb == Kind.SERVER || kb == Kind.LAPTOP || kb == Kind.PC;
        boolean pair = (ka == Kind.ROUTER_PORT && (switchKindB || clientB))
                || (kb == Kind.ROUTER_PORT && (switchKindA || clientA))
                || (switchKindA && (clientB || switchKindB))
                || (switchKindB && (clientA || switchKindA))
                || (ka == Kind.ROUTER_WAN && kb == Kind.ONT_LAN)
                || (kb == Kind.ROUTER_WAN && ka == Kind.ONT_LAN);
        if (!pair) return false;
        // the rack switches can only be patched to a server mounted in the same rack
        if (rackSwitchA && kb == Kind.SERVER) return a.pos().equals(b.pos());
        if (rackSwitchB && ka == Kind.SERVER) return b.pos().equals(a.pos());
        return true;
    }

    /** Direct LAN distance check (no holders): max 100 blocks. */
    public static boolean tooFar(NetworkEndpoint a, NetworkEndpoint b) {
        return a.pos().distSqr(b.pos()) > (double) MAX_LAN_SEGMENT_DISTANCE * MAX_LAN_SEGMENT_DISTANCE;
    }

    /**
     * LAN route check: each holder starts a new cable segment, so port -> holder, holder -> holder
     * and last holder -> port are each independently limited to 100 blocks. The total route length
     * and the number of holders are unlimited.
     */
    public static boolean lanRouteTooFar(NetworkEndpoint a, NetworkEndpoint b, List<BlockPos> via) {
        return routeTooFar(a, b, via, MAX_LAN_SEGMENT_DISTANCE);
    }

    private static boolean routeTooFar(NetworkEndpoint a, NetworkEndpoint b, List<BlockPos> via, int maxDistance) {
        double maxSq = (double) maxDistance * maxDistance;
        if (via == null || via.isEmpty()) return a.pos().distSqr(b.pos()) > maxSq;
        BlockPos prev = a.pos();
        for (BlockPos p : via) {
            if (prev.distSqr(p) > maxSq) return true;
            prev = p;
        }
        return prev.distSqr(b.pos()) > maxSq;
    }

    /** Resolves an HDMI port: the back of a PC tower or the back of a monitor. */
    @Nullable
    public static NetworkEndpoint resolveHdmiEndpoint(Level level, BlockState state, BlockPos pos, Direction clickedFace, Vec3 hitLocation) {
        if (state.getBlock() instanceof PcBlock) {
            Direction facing = state.getValue(PcBlock.FACING);
            if (clickedFace != facing.getOpposite()) return null;
            float[] m = RackLayout.toModelPx(pos, hitLocation, facing);
            if (m[0] < 4.2f || m[0] > 8.6f || m[1] < 2.2f || m[1] > 6.6f) return null;
            return new NetworkEndpoint(Kind.PC_HDMI, pos, 0);
        }
        if (state.getBlock() instanceof MonitorBlock) {
            Direction facing = state.getValue(MonitorBlock.FACING);
            if (clickedFace != facing.getOpposite()) return null;
            return new NetworkEndpoint(Kind.MONITOR_HDMI, pos, 0);
        }
        return null;
    }

    public static boolean canLinkHdmi(NetworkEndpoint a, NetworkEndpoint b) {
        if (a.equals(b)) return false;
        return (a.kind() == Kind.PC_HDMI && b.kind() == Kind.MONITOR_HDMI)
                || (a.kind() == Kind.MONITOR_HDMI && b.kind() == Kind.PC_HDMI);
    }

    public static boolean hdmiRouteTooFar(NetworkEndpoint a, NetworkEndpoint b, List<BlockPos> via) {
        return routeTooFar(a, b, via, MAX_HDMI_SEGMENT_DISTANCE);
    }

    /** Resolves a USB port: the back of a PC tower or the rear edge of a keyboard. */
    @Nullable
    public static NetworkEndpoint resolveUsbEndpoint(Level level, BlockState state, BlockPos pos, Direction clickedFace, Vec3 hitLocation) {
        if (state.getBlock() instanceof KeyboardBlock) {
            return new NetworkEndpoint(Kind.KEYBOARD_USB, pos, 0);
        }
        if (state.getBlock() instanceof PcBlock) {
            Direction facing = state.getValue(PcBlock.FACING);
            if (clickedFace != facing.getOpposite()) return null;
            return new NetworkEndpoint(Kind.PC_USB, pos, 0);
        }
        return null;
    }

    public static boolean canLinkUsb(NetworkEndpoint a, NetworkEndpoint b) {
        if (a.equals(b)) return false;
        return (a.kind() == Kind.PC_USB && b.kind() == Kind.KEYBOARD_USB)
                || (a.kind() == Kind.KEYBOARD_USB && b.kind() == Kind.PC_USB);
    }

    public static boolean usbRouteTooFar(NetworkEndpoint a, NetworkEndpoint b, List<BlockPos> via) {
        return routeTooFar(a, b, via, MAX_USB_SEGMENT_DISTANCE);
    }

    /** Resolves a power cable endpoint: generator, rack power inlet or panel input/output port. */
    @Nullable
    public static NetworkEndpoint resolvePowerEndpoint(Level level, BlockState state, BlockPos pos,
                                                       Direction clickedFace, Vec3 hitLocation) {
        if (state.getBlock() instanceof PowerGeneratorBlock) {
            return new NetworkEndpoint(Kind.GENERATOR, pos, 0);
        }
        if (state.getBlock() instanceof com.createdatacenters.content.power.EnergyConverterBlock) {
            return new NetworkEndpoint(Kind.CONVERTER, pos, 0);
        }
        if (state.getBlock() instanceof ServerRackBlock) {
            return new NetworkEndpoint(Kind.RACK_POWER, ServerRackBlock.lowerPos(state, pos), 0);
        }
        if (state.getBlock() instanceof PcBlock) {
            return new NetworkEndpoint(Kind.PC_POWER, pos, 0);
        }
        if (state.getBlock() instanceof PowerPanelBlock) {
            Direction facing = state.getValue(PowerPanelBlock.FACING);
            if (clickedFace == Direction.UP) {
                return new NetworkEndpoint(Kind.PANEL_INPUT, pos, 0);
            }
            if (clickedFace == facing) {
                float[] m = RackLayout.toModelPx(pos, hitLocation, facing);
                int out = PowerPanelBlock.outputAtModelPx(m[0], m[1]);
                if (out >= 0) return new NetworkEndpoint(Kind.PANEL_OUTPUT, pos, out);
            }
            return null;
        }
        return null;
    }

    public static boolean canLinkPower(NetworkEndpoint a, NetworkEndpoint b) {
        Kind ka = a.kind();
        Kind kb = b.kind();
        boolean sourceA = ka == Kind.GENERATOR || ka == Kind.CONVERTER || ka == Kind.PANEL_OUTPUT;
        boolean sourceB = kb == Kind.GENERATOR || kb == Kind.CONVERTER || kb == Kind.PANEL_OUTPUT;
        boolean targetA = ka == Kind.RACK_POWER || ka == Kind.PC_POWER || ka == Kind.PANEL_INPUT;
        boolean targetB = kb == Kind.RACK_POWER || kb == Kind.PC_POWER || kb == Kind.PANEL_INPUT;
        return (sourceA && targetB) || (sourceB && targetA);
    }

    /** True when the kind is a fiber port (connected with the fiber optic cable). */
    public static boolean isFiberKind(Kind kind) {
        return kind == Kind.ONT_FIBER || kind == Kind.CORE_FIBER || kind == Kind.EDGE_FIBER || kind == Kind.OLT_FIBER;
    }

    /** Which link types are valid with a fiber optic cable: Core <-> Core (BGP peer), Core -> Edge -> OLT -> ONT. */
    public static boolean canLinkFiber(NetworkEndpoint a, NetworkEndpoint b) {
        Kind ka = a.kind();
        Kind kb = b.kind();
        if (a.equals(b)) return false;
        if (ka == Kind.CORE_FIBER && kb == Kind.CORE_FIBER) {
            // two different Core Routers (or two different device bays) establish an eBGP peering link
            return !(a.pos().equals(b.pos())
                    && RackDevices.deviceIndexFromPort(a.port()) == RackDevices.deviceIndexFromPort(b.port()));
        }
        return (ka == Kind.CORE_FIBER && kb == Kind.EDGE_FIBER)
                || (ka == Kind.EDGE_FIBER && kb == Kind.CORE_FIBER)
                || (ka == Kind.EDGE_FIBER && kb == Kind.OLT_FIBER)
                || (ka == Kind.OLT_FIBER && kb == Kind.EDGE_FIBER)
                || (ka == Kind.OLT_FIBER && kb == Kind.ONT_FIBER)
                || (ka == Kind.ONT_FIBER && kb == Kind.OLT_FIBER);
    }

    /** Resolves a fiber port under the crosshair (rack-mounted Core/Edge/OLT or ONT block). */
    @Nullable
    public static NetworkEndpoint resolveFiberEndpoint(Level level, BlockState state, BlockPos pos, Direction clickedFace, Vec3 hitLocation) {
        if (state.getBlock() instanceof com.createdatacenters.content.isp.OntBlock) {
            // Clicking any face of the ONT (its model is a low flat box, so the ray usually hits
            // the top face) must plug the fiber port shown by the green port highlight.
            return new NetworkEndpoint(Kind.ONT_FIBER, pos, 0);
        }
        if (!(state.getBlock() instanceof ServerRackBlock)) return null;
        BlockPos lowerPos = ServerRackBlock.lowerPos(state, pos);
        BlockState lowerState = level.getBlockState(lowerPos);
        if (!(lowerState.getBlock() instanceof ServerRackBlock)) return null;
        Direction facing = lowerState.getValue(ServerRackBlock.FACING);
        if (clickedFace != facing && clickedFace != facing.getOpposite()) return null;
        float[] m = RackLayout.toModelPx(lowerPos, hitLocation, facing);
        int slot = RackLayout.slotAt(m[1] / 16.0);
        float localY = m[1] - RackLayout.slotBottomPx(slot);
        float deviceZone = RackLayout.RACK_DEVICES_PER_SLOT * RackLayout.RACK_DEVICE_HEIGHT_PX;
        if (localY < 0 || localY > deviceZone) return null;
        int sub = Mth.clamp((int) Math.floor(localY / RackLayout.RACK_DEVICE_HEIGHT_PX), 0, RackLayout.RACK_DEVICES_PER_SLOT - 1);
        ServerRackBlockEntity rack = ServerRackBlock.getRack(level, lowerPos);
        if (rack == null) return null;
        int deviceIndex = RackLayout.deviceIndex(slot, sub);
        ItemStack device = rack.getDevice(deviceIndex);
        RackDevices.DeviceKind deviceKind = RackDevices.kindOf(device);
        if (deviceKind == null) return null;
        int fiberPort = Mth.clamp(Math.round((m[0] - 5.0f) / 2.0f), 0, RackLayout.RACK_DEVICE_FIBER_PORTS - 1);
        return new NetworkEndpoint(RackDevices.fiberKind(deviceKind), lowerPos, RackDevices.encodeFiberPort(deviceIndex, fiberPort));
    }

    // --- messages / sounds ---------------------------------------------------------------------

    public static void message(Player player, String key, Object... args) {
        player.displayClientMessage(Component.translatable(key, args), true);
    }

    public static void error(Player player, String key, Object... args) {
        player.displayClientMessage(Component.translatable(key, args).withStyle(ChatFormatting.RED), true);
    }

    public static void playClick(Level level, BlockPos pos) {
        level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6f, 1.1f);
    }

    public static void playFail(Level level, BlockPos pos) {
        level.playSound(null, pos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
    }
}
