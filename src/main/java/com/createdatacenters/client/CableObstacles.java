package com.createdatacenters.client;

import com.createdatacenters.content.network.CableHolderBlock;
import com.createdatacenters.content.network.RouterBlock;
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

    private static final float[][] ROUTER_BOXES = {
            {3.2f, 0, 4.0f, 12.8f, 2.6f, 12.4f}
    };

    private static final float[][] GENERATOR_BOXES = {
            {1.5f, 0, 2.5f, 14.5f, 1.6f, 13.5f},      // skid
            {2.8f, 1.6f, 3.8f, 13.2f, 10.4f, 12.2f},  // housing
            {6, 4.6f, 0, 10, 8.6f, 16},               // shaft
            {2.4f, 1.3f, 5.1f, 13.6f, 10.7f, 6.5f},   // coil rings
            {2.4f, 1.3f, 9.5f, 13.6f, 10.7f, 10.9f},
            {5.4f, 4, 3.0f, 10.6f, 9.2f, 3.8f},       // shaft collars
            {5.4f, 4, 12.2f, 10.6f, 9.2f, 13},
            {10.2f, 10.4f, 5.6f, 12.6f, 11.5f, 10.2f} // terminal box
    };

    public static List<AABB> collect(Level level, Vec3 a, Vec3 b) {
        double minX = Math.floor(Math.min(a.x, b.x) - MARGIN);
        double minY = Math.floor(Math.min(a.y, b.y) - MARGIN);
        double minZ = Math.floor(Math.min(a.z, b.z) - MARGIN);
        double maxX = Math.floor(Math.max(a.x, b.x) + MARGIN);
        double maxY = Math.floor(Math.max(a.y, b.y) + MARGIN);
        double maxZ = Math.floor(Math.max(a.z, b.z) + MARGIN);

        List<AABB> out = new ArrayList<>();
        for (int x = (int) minX; x <= (int) maxX; x++) {
            for (int y = (int) minY; y <= (int) maxY; y++) {
                for (int z = (int) minZ; z <= (int) maxZ; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.isLoaded(pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) continue;
                    // Cable holders are clips the cable is routed through, never an obstacle.
                    if (state.getBlock() instanceof CableHolderBlock) continue;
                    if (state.getBlock() instanceof ServerRackBlock) {
                        if (state.getValue(ServerRackBlock.HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER) {
                            Direction facing = state.getValue(ServerRackBlock.FACING);
                            addModelBoxes(out, pos, facing, RACK_BOXES);
                        }
                        continue;
                    }
                    if (state.getBlock() instanceof ServerBlock) {
                        Direction facing = state.getValue(ServerBlock.FACING);
                        addModelBoxes(out, pos, facing, SERVER_BOXES);
                        if (state.getValue(ServerBlock.CLOSED)) addModelBoxes(out, pos, facing, SERVER_LID);
                        continue;
                    }
                    if (state.getBlock() instanceof RouterBlock) {
                        addModelBoxes(out, pos, state.getValue(RouterBlock.FACING), ROUTER_BOXES);
                        continue;
                    }
                    if (state.getBlock() instanceof PowerGeneratorBlock) {
                        addModelBoxes(out, pos, state.getValue(PowerGeneratorBlock.FACING), GENERATOR_BOXES);
                        continue;
                    }
                    VoxelShape shape = state.getCollisionShape(level, pos, CollisionContext.empty());
                    if (shape.isEmpty()) continue;
                    for (AABB box : shape.toAabbs()) {
                        out.add(new AABB(
                                box.minX + pos.getX(), box.minY + pos.getY(), box.minZ + pos.getZ(),
                                box.maxX + pos.getX(), box.maxY + pos.getY(), box.maxZ + pos.getZ()));
                    }
                }
            }
        }
        return out;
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
