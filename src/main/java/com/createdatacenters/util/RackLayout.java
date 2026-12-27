package com.createdatacenters.util;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * Shared geometry constants for the 42U rack and the servers mounted in it.
 *
 * All model geometry is authored in "model pixels" (1/16 of a block) so the numbers here can be
 * compared directly with the JSON models in {@code assets/create_datacenters/models} and with the
 * model generation script in {@code tools/gen_assets.py}.
 *
 * Rack interior spans y = 3px .. 31px (28px). It is divided into 42 units of 1U = 28/42 px.
 * A server occupies {@link #SERVER_U} units, which yields exactly {@link #SLOT_COUNT} servers per rack.
 */
public final class RackLayout {
    private RackLayout() {}

    /** Rack units (the "42U" of the rack). */
    public static final int U_COUNT = 42;
    /** Height of one server in rack units. 42 / 7 = 6 servers per rack, no leftover U. */
    public static final int SERVER_U = 7;
    /** Number of servers that fit into one rack. */
    public static final int SLOT_COUNT = U_COUNT / SERVER_U;

    /** Rack-mounted ISP equipment is 2U high; up to 3 devices fit into one 7U server slot. */
    public static final int RACK_DEVICE_U = 2;
    public static final int RACK_DEVICES_PER_SLOT = SERVER_U / RACK_DEVICE_U;
    /** Fiber ports exposed by each 2U network device in a rack. */
    public static final int RACK_DEVICE_FIBER_PORTS = 4;
    /** Z center of the 2U rack device model (x 2..14, z 1.5..15) in model pixels. */
    public static final float RACK_DEVICE_CENTER_Z_PX = 8.25f;
    /** Plain Ethernet switch is 1U; up to 42 fit in the 42U rack (one per rack unit). */
    public static final int PLAIN_SWITCH_U = 1;
    public static final int PLAIN_SWITCH_PORTS = 8;
    public static final float PLAIN_SWITCH_CENTER_Z_PX = 8.25f;

    /** Model pixels (1/16 block) */
    public static final float RACK_BOTTOM_PX = 3.0f;
    public static final float RACK_TOP_PX = 29.0f;
    public static final float RACK_INTERIOR_PX = RACK_TOP_PX - RACK_BOTTOM_PX;
    public static final float U_PX = RACK_INTERIOR_PX / U_COUNT;
    public static final float SERVER_HEIGHT_PX = SERVER_U * U_PX;
    public static final float RACK_DEVICE_HEIGHT_PX = RACK_DEVICE_U * U_PX;
    public static final float PLAIN_SWITCH_HEIGHT_PX = PLAIN_SWITCH_U * U_PX;

    /** Chassis footprint in the block (used by both the standalone block and the rack interior). */
    public static final float CHASSIS_X0_PX = 2.0f;
    public static final float CHASSIS_X1_PX = 14.0f;
    public static final float CHASSIS_Z0_PX = 1.5f;
    public static final float CHASSIS_Z1_PX = 15.0f;
    /** Height of the lid top above the chassis bottom, in model pixels (chassis walls + lid thickness). */
    public static final float LID_TOP_PX = SERVER_HEIGHT_PX + 0.2833f;

    /** Hinge of the rack door (model space, front = +Z). */
    public static final float DOOR_HINGE_X_PX = 2.05f;
    public static final float DOOR_HINGE_Z_PX = 15.4f;
    public static final float DOOR_OPEN_DEGREES = -112.0f;

    /** Bottom of a server slot in model pixels (slot 0 is the lowest). */
    public static float slotBottomPx(int slot) {
        return RACK_BOTTOM_PX + slot * SERVER_HEIGHT_PX;
    }

    /** Bottom of a server slot in blocks. */
    public static float slotBottom(int slot) {
        return slotBottomPx(slot) / 16.0f;
    }

    /** Bottom of a 2U network device inside a rack slot (model pixels). */
    public static float rackDeviceBottomPx(int slot, int sub) {
        return slotBottomPx(slot) + sub * RACK_DEVICE_U * U_PX;
    }

    /** Bottom of a 2U network device inside a rack slot (blocks). */
    public static float rackDeviceBottom(int slot, int sub) {
        return rackDeviceBottomPx(slot, sub) / 16.0f;
    }

    /** Bottom of the 1U plain switch in rack unit {@code unit} (0..41, model pixels). */
    public static float rackPlainSwitchBottomPx(int unit) {
        return RACK_BOTTOM_PX + unit * U_PX;
    }

    public static float rackPlainSwitchBottom(int unit) {
        return rackPlainSwitchBottomPx(unit) / 16.0f;
    }

    /** Rack unit (0..41) under a model-pixel Y coordinate relative to the lower rack half. */
    public static int rackUnitAtPx(float yPx) {
        return net.minecraft.util.Mth.clamp((int) Math.floor((yPx - RACK_BOTTOM_PX) / U_PX), 0, U_COUNT - 1);
    }

    /** Rack unit (0..41) under a height in blocks relative to the lower rack half. */
    public static int rackUnitAt(double yInRackBlocks) {
        return rackUnitAtPx((float) (yInRackBlocks * 16.0));
    }

    /** Encodes rack unit (0..41) and switch port into the endpoint port value. */
    public static int plainSwitchPort(int unit, int port) {
        return unit * PLAIN_SWITCH_PORTS + port;
    }

    public static int plainSwitchSlot(int port) {
        return Math.floorDiv(port, PLAIN_SWITCH_PORTS);
    }

    public static int plainSwitchPortIndex(int port) {
        return Math.floorMod(port, PLAIN_SWITCH_PORTS);
    }

    /** Flat index of a mounted 2U device: slot * 3 + subslot. */
    public static int deviceIndex(int slot, int sub) {
        return slot * RACK_DEVICES_PER_SLOT + sub;
    }

    public static int deviceSlot(int deviceIndex) {
        return deviceIndex / RACK_DEVICES_PER_SLOT;
    }

    public static int deviceSub(int deviceIndex) {
        return deviceIndex % RACK_DEVICES_PER_SLOT;
    }

    /**
     * Converts a hit location inside the rack block into a slot index.
     *
     * @param yInRackBlocks height relative to the lower half of the rack (0 .. 2)
     */
    public static int slotAt(double yInRackBlocks) {
        float yPx = (float) (yInRackBlocks * 16.0);
        int slot = (int) Math.floor((yPx - RACK_BOTTOM_PX) / SERVER_HEIGHT_PX);
        return net.minecraft.util.Mth.clamp(slot, 0, SLOT_COUNT - 1);
    }

    public static float px(float modelPixels) {
        return modelPixels / 16.0f;
    }

    /** Rotates a point of the south-facing model (front = +Z) to the given horizontal facing. */
    public static float[] rotateXZ(float x, float z, Direction facing) {
        return switch (facing) {
            case WEST -> new float[]{1.0f - z, x};
            case NORTH -> new float[]{1.0f - x, 1.0f - z};
            case EAST -> new float[]{z, 1.0f - x};
            default -> new float[]{x, z};
        };
    }

    /** Rotates a direction vector of the south-facing model (no translation) to the given horizontal facing. */
    public static float[] rotateDirXZ(float dx, float dz, Direction facing) {
        return switch (facing) {
            case WEST -> new float[]{-dz, dx};
            case NORTH -> new float[]{-dx, -dz};
            case EAST -> new float[]{dz, -dx};
            default -> new float[]{dx, dz};
        };
    }

    /** Blockstate y-rotation (degrees) for a model whose front faces south (matches Direction#toYRot). */
    public static int blockstateY(Direction facing) {
        return (int) facing.toYRot();
    }

    /** Built-in rack switch (rear, top): port panel band and port spacing in model pixels. */
    public static final float SWITCH_PORT_Y_MIN_PX = 29.4f;
    /** Anchor height of the switch LAN ports on the rear face. */
    public static final float SWITCH_ANCHOR_Y_PX = 30.2f;

    /** Mesh door rectangle on the front face (model pixels). */
    public static final float DOOR_X0_PX = 2.05f;
    public static final float DOOR_X1_PX = 13.95f;
    public static final float DOOR_Y0_PX = 2.6f;
    public static final float DOOR_Y1_PX = 30.6f;
    public static final float SWITCH_PORT_X0_PX = 3.625f;
    public static final float SWITCH_PORT_STEP_PX = 1.25f;
    public static final int SWITCH_PORT_COUNT = 8;

    /** Router LAN ports on its back face (four adjustable Ethernet ports). */
    public static final float ROUTER_PORT_X0_PX = 5.0f;
    public static final float ROUTER_PORT_STEP_PX = 2.0f;
    /** Router WAN uplink port on the back face (to the ONT LAN port). */
    public static final float ROUTER_WAN_X_PX = 3.7f;
    public static final float ROUTER_WAN_Y_PX = 1.6f;
    public static final float ROUTER_WAN_Z_PX = 4.0f;

    /** Laptop Ethernet port on its rear edge. */
    public static final float LAPTOP_PORT_X_PX = 12.4f;
    public static final float LAPTOP_PORT_Y_PX = 0.8f;
    public static final float LAPTOP_PORT_Z_PX = 4.2f;

    /** Small ONT block rear ports. */
    public static final float ONT_FIBER_X_PX = 5.8f;
    public static final float ONT_LAN_X_PX = 10.2f;
    public static final float ONT_PORT_Y_PX = 1.0f;
    public static final float ONT_PORT_Z_PX = 5.5f;

    /** Rack power inlet: on the rear face of the top cap (upper part of the rack). */
    public static final float RACK_POWER_X_PX = 8.0f;
    public static final float RACK_POWER_Y_PX = 31.5f;
    public static final float RACK_POWER_Z_PX = 0.0f;

    /**
     * Power button on the server front bezel (model pixels). The bezel texture is 32x16 mapped over the
     * 12px-wide face; the button is at texture rect (28,2)-(31,5), i.e. the upper-right corner of the face:
     * x = 2 + 12*28/32 .. 2 + 12*31/32, y = H*(1-5/16) .. H*(1-2/16).
     */
    public static final float POWER_BUTTON_X0_PX = 12.35f;
    public static final float POWER_BUTTON_X1_PX = 13.75f;
    public static final float POWER_BUTTON_Y0_PX = 2.85f;
    public static final float POWER_BUTTON_Y1_PX = 3.90f;

    public static int switchPortAt(float modelXPx) {
        return net.minecraft.util.Mth.clamp(Math.round((modelXPx - SWITCH_PORT_X0_PX) / SWITCH_PORT_STEP_PX), 0, SWITCH_PORT_COUNT - 1);
    }

    /** Converts a world hit location into model-space pixels {xPx, yPx, zPx} (inverse facing rotation, relative to blockPos). */
    public static float[] toModelPx(BlockPos blockPos, net.minecraft.world.phys.Vec3 hit, Direction facing) {
        float x = (float) ((hit.x - blockPos.getX()) * 16.0);
        float y = (float) ((hit.y - blockPos.getY()) * 16.0);
        float z = (float) ((hit.z - blockPos.getZ()) * 16.0);
        float[] r = switch (facing) {
            case WEST -> new float[]{z, 16.0f - x};
            case NORTH -> new float[]{16.0f - x, 16.0f - z};
            case EAST -> new float[]{16.0f - z, x};
            default -> new float[]{x, z};
        };
        return new float[]{r[0], y, r[1]};
    }

    /** Axis-aligned box given in model pixels, rotated by facing (south-facing base). */
    public static net.minecraft.world.phys.shapes.VoxelShape shapeFor(float x0, float y0, float z0, float x1, float y1, float z1, Direction facing) {
        float[] a = rotateXZ(x0 / 16.0f, z0 / 16.0f, facing);
        float[] b = rotateXZ(x1 / 16.0f, z1 / 16.0f, facing);
        return net.minecraft.world.phys.shapes.Shapes.box(Math.min(a[0], b[0]), y0 / 16.0, Math.min(a[1], b[1]),
                Math.max(a[0], b[0]), y1 / 16.0, Math.max(a[1], b[1]));
    }
}
