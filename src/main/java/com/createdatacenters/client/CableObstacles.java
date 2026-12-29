package com.createdatacenters.client;

import com.createdatacenters.content.laptop.LaptopBlock;
import com.createdatacenters.content.pc.KeyboardBlock;
import com.createdatacenters.content.pc.MonitorBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.util.PcLayout;
import com.createdatacenters.content.network.CableHolderBlock;
import com.createdatacenters.content.network.RouterBlock;
import com.createdatacenters.content.power.EnergyConverterBlock;
import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.util.RackLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects the solid geometry a cable must not pass through around a link.
 *
 * Modded blocks are described with their actual visual boxes instead of their (often simpler) collision
 * shapes: the rack is an open shell at the back and a full-block shape would make cabling impossible,
 * and the server/router/generator have internal cavities that cables can legitimately run beside.
 * Any other block contributes its vanilla collision shape boxes.
 */
public final class CableObstacles {
    private CableObstacles() {}

    /** Extra search distance around the two cable endpoints, in blocks (matches CableRouter.GRID_MARGIN). */
    private static final double MARGIN = 4.0;

    /** Model-space boxes {x0,y0,z0,x1,y1,z1} in pixels; rack y spans both halves (0..32). */
    private static final float[][] RACK_BOXES = {
            {0, 0, 0, 16, 2, 16},            // plinth
            {2, 2, 1, 14, 3, 15},            // interior floor shelf
            {0, 2, 0, 2, 31, 2},             // corner posts
            {14, 2, 0, 16, 31, 2},
            {0, 2, 14, 2, 31, 16},
            {14, 2, 14, 16, 31, 16},
            {0, 3, 2, 1, 30, 14},            // side panels
            {15, 3, 2, 16, 30, 14},
            {0, 31, 0, 16, 32, 16},          // top cap
            {2, 29.05f, 1, 14, 29.35f, 15},  // switch shelf
            {3, 29.45f, 0.3f, 13, 31.2f, 1.7f}, // switch head
            {1, 3, 1.02f, 15, 29.05f, 15.4f} // busbars, clamps, mounted servers / bays
    };

    private static final float[][] SERVER_BOXES = {
            {2, 0, 1.5f, 14, 0.3f, 14.4f},                 // base plate
            {2, 0.3f, 1.5f, 2.35f, RackLayout.SERVER_HEIGHT_PX, 14.4f},        // left wall
            {13.65f, 0.3f, 1.5f, 14, RackLayout.SERVER_HEIGHT_PX, 14.4f},      // right wall
            {2.35f, 0.3f, 1.5f, 13.65f, RackLayout.SERVER_HEIGHT_PX, 1.85f},   // rear wall
            {2, 0, 14.4f, 14, RackLayout.SERVER_HEIGHT_PX, 15},               // front bezel
            {2.35f, 0.3f, 1.85f, 13.65f, RackLayout.SERVER_HEIGHT_PX, 14.4f}   // internals
    };

    private static final float[][] SERVER_LID = {
            {1.95f, RackLayout.SERVER_HEIGHT_PX, 1.45f, 14.05f, RackLayout.LID_TOP_PX, 15.05f}
    };

    private static final float[][] PC_CASE_BOXES = {
            {PcLayout.CASE_X0_PX, 0f, PcLayout.CASE_Z0_PX, PcLayout.CASE_X1_PX, PcLayout.CASE_HEIGHT_PX, PcLayout.CASE_Z1_PX}
    };

    private static final float[][] PC_CASE_PANEL = {
            {PcLayout.CASE_X0_PX, PcLayout.CASE_HEIGHT_PX, PcLayout.CASE_Z0_PX,
                    PcLayout.CASE_X1_PX, PcLayout.CASE_HEIGHT_PX + 0.35f, PcLayout.CASE_Z1_PX}
    };

    private static final float[][] MONITOR_BOXES = {
            {PcLayout.MONITOR_X0_PX, 0f, PcLayout.MONITOR_Z0_PX,
                    PcLayout.MONITOR_X1_PX, PcLayout.MONITOR_HEIGHT_PX, PcLayout.MONITOR_Z1_PX}
    };

    private static final float[][] KEYBOARD_BOXES = {
            {PcLayout.KEYBOARD_X0_PX, 0f, PcLayout.KEYBOARD_Z0_PX,
                    PcLayout.KEYBOARD_X1_PX, PcLayout.KEYBOARD_HEIGHT_PX, PcLayout.KEYBOARD_Z1_PX}
    };

    private static final float[][] ROUTER_BOXES = {
            {3.2f, 0, 4.0f, 12.8f, 2.6f, 12.4f}
    };

    /**
     * Laptop obstacle envelope is fixed and independent of the lid OPEN state: the route must never
     * change (and the cable must never jump) when the player opens or closes the lid.
     */
    private static final float[][] LAPTOP_BOXES = {
            {2.0f, 0f, 3.3f, 14.0f, 10.2f, 13.9f}
    };

    private static final float[][] GENERATOR_BOXES = {
            {1.5f, 0, 2.5f, 14.5f, 1.6f, 13.5f},      // skid
            {2.8f, 1.6f, 3.8f, 13.2f, 10.4f, 12.2f},  // housing
            {6, 6.0f, 0, 10, 10.0f, 16},              // shaft
            {2.4f, 1.3f, 5.1f, 13.6f, 10.7f, 6.5f},   // coil rings
            {2.4f, 1.3f, 9.5f, 13.6f, 10.7f, 10.9f},
            {5.4f, 5.5f, 3.0f, 10.6f, 10.5f, 3.8f},    // shaft collars
            {5.4f, 5.5f, 12.2f, 10.6f, 10.5f, 13},
            {10.2f, 10.4f, 5.6f, 12.6f, 11.5f, 10.2f} // terminal box
    };

    private static final float[][] CONVERTER_BOXES = {
            {1.5f, 0, 2.5f, 14.5f, 1.5f, 13.5f},
            {2.5f, 1.5f, 3.5f, 13.5f, 10.5f, 13.5f},
            {3.0f, 2.0f, 13.5f, 13.0f, 9.5f, 14.5f},
            {7.3f, 5.3f, 14.5f, 8.7f, 6.7f, 15.5f}
    };

    public static List<AABB> collect(Level level, Vec3 a, Vec3 b) {
        // Scan only the capsule/corridor around the straight cable segment instead of the entire
        // axis-aligned bounding box between the endpoints. A long diagonal cable used to scan
        // millions of blocks (O(dx*dy*dz)); the corridor is O(length * radius^2).
        List<AABB> out = new ArrayList<>();
        double r = MARGIN + 1.0;
        double r2 = r * r;
        int x0 = (int) Math.floor(Math.min(a.x, b.x) - r);
        int x1 = (int) Math.ceil(Math.max(a.x, b.x) + r);
        int z0 = (int) Math.floor(Math.min(a.z, b.z) - r);
        int z1 = (int) Math.ceil(Math.max(a.z, b.z) + r);
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double len2 = dx * dx + dz * dz;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                double cx = x + 0.5;
                double cz = z + 0.5;
                double t0 = 0.0;
                double t1 = 1.0;
                if (len2 > 1e-9) {
                    double fx = a.x - cx;
                    double fz = a.z - cz;
                    double qa = len2;
                    double qb = 2.0 * (fx * dx + fz * dz);
                    double qc = fx * fx + fz * fz - r2;
                    double disc = qb * qb - 4.0 * qa * qc;
                    if (disc < 0.0) continue;
                    double sq = Math.sqrt(disc);
                    double ta = (-qb - sq) / (2.0 * qa);
                    double tb = (-qb + sq) / (2.0 * qa);
                    t0 = Math.max(0.0, ta);
                    t1 = Math.min(1.0, tb);
                    if (t0 > t1) continue;
                } else {
                    double fx = a.x - cx;
                    double fz = a.z - cz;
                    if (fx * fx + fz * fz > r2) continue;
                }
                double y0 = a.y + (b.y - a.y) * t0;
                double y1 = a.y + (b.y - a.y) * t1;
                int ya = (int) Math.floor(Math.min(y0, y1) - MARGIN - 1.0);
                int yb = (int) Math.ceil(Math.max(y0, y1) + MARGIN + 1.0);
                for (int y = ya; y <= yb; y++) {
                    pos.set(x, y, z);
                    collectAt(level, pos, out);
                }
            }
        }
        return out;
    }

    private static void collectAt(Level level, BlockPos pos, List<AABB> out) {
        if (!level.isLoaded(pos)) return;
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) return;
        // Cable holders are clips the cable is routed through, never an obstacle.
        if (CableHolderBlock.isHolder(state)) return;
        if (state.getBlock() instanceof ServerRackBlock) {
            if (state.getValue(ServerRackBlock.HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER) {
                Direction facing = state.getValue(ServerRackBlock.FACING);
                addModelBoxes(out, pos, facing, RACK_BOXES);
            }
            return;
        }
        if (state.getBlock() instanceof ServerBlock) {
            Direction facing = state.getValue(ServerBlock.FACING);
            addModelBoxes(out, pos, facing, SERVER_BOXES);
            if (state.getValue(ServerBlock.CLOSED)) addModelBoxes(out, pos, facing, SERVER_LID);
            return;
        }
        if (state.getBlock() instanceof LaptopBlock) {
            Direction facing = state.getValue(LaptopBlock.FACING);
            addModelBoxes(out, pos, facing, LAPTOP_BOXES);
            return;
        }
        if (state.getBlock() instanceof PcBlock) {
            Direction facing = state.getValue(PcBlock.FACING);
            addModelBoxes(out, pos, facing, PC_CASE_BOXES);
            if (state.getValue(PcBlock.CLOSED)) addModelBoxes(out, pos, facing, PC_CASE_PANEL);
            return;
        }
        if (state.getBlock() instanceof MonitorBlock) {
            addModelBoxes(out, pos, state.getValue(MonitorBlock.FACING), MONITOR_BOXES);
            return;
        }
        if (state.getBlock() instanceof KeyboardBlock) {
            addModelBoxes(out, pos, state.getValue(KeyboardBlock.FACING), KEYBOARD_BOXES);
            return;
        }
        if (state.getBlock() instanceof RouterBlock) {
            addModelBoxes(out, pos, state.getValue(RouterBlock.FACING), ROUTER_BOXES);
            return;
        }
        if (state.getBlock() instanceof PowerGeneratorBlock) {
            addModelBoxes(out, pos, state.getValue(PowerGeneratorBlock.FACING), GENERATOR_BOXES);
            return;
        }
        if (state.getBlock() instanceof EnergyConverterBlock) {
            addModelBoxes(out, pos, state.getValue(EnergyConverterBlock.FACING), CONVERTER_BOXES);
            return;
        }
        VoxelShape shape = state.getCollisionShape(level, pos, CollisionContext.empty());
        if (shape.isEmpty()) return;
        for (AABB box : shape.toAabbs()) {
            out.add(new AABB(
                    box.minX + pos.getX(), box.minY + pos.getY(), box.minZ + pos.getZ(),
                    box.maxX + pos.getX(), box.maxY + pos.getY(), box.maxZ + pos.getZ()));
        }
    }

    private static void addModelBoxes(List<AABB> out, BlockPos pos, Direction facing, float[][] boxes) {
        for (float[] b : boxes) {
            float[] p0 = RackLayout.rotateXZ(b[0] / 16f, b[2] / 16f, facing);
            float[] p1 = RackLayout.rotateXZ(b[3] / 16f, b[5] / 16f, facing);
            double x0 = Math.min(p0[0], p1[0]);
            double x1 = Math.max(p0[0], p1[0]);
            double z0 = Math.min(p0[1], p1[1]);
            double z1 = Math.max(p0[1], p1[1]);
            out.add(new AABB(
                    pos.getX() + x0, pos.getY() + b[1] / 16.0, pos.getZ() + z0,
                    pos.getX() + x1, pos.getY() + b[4] / 16.0, pos.getZ() + z1));
        }
    }
}
