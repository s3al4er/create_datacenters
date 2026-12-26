package com.createdatacenters.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * Immediate-mode quads for the parts that are animated at render time (the rack door).
 * Vertices use the NEW_ENTITY format (position, color, uv0, overlay, light, normal) so they can be
 * drawn with {@code RenderType.entityCutoutNoCull(texture)}.
 *
 * All coordinates are in blocks, local to the pose. Normals are rotated around Y by {@code yawDeg}
 * (the accumulated Y rotation of the pose) because they cannot be taken from the PoseStack here.
 */
public final class QuadBoxes {
    private QuadBoxes() {}

    private static void vertex(PoseStack.Pose pose, VertexConsumer vc, float x, float y, float z, float u, float v,
                               float nx, float ny, float nz, float yawDeg, int light, int overlay) {
        double rad = Math.toRadians(yawDeg);
        float c = (float) Math.cos(rad);
        float s = (float) Math.sin(rad);
        float rnx = nx * c + nz * s;
        float rnz = -nx * s + nz * c;
        vc.addVertex(pose, x, y, z)
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(overlay)
                .setLight(light)
                .setNormal(rnx, ny, rnz);
    }

    /** Axis-aligned box, every face mapped to the whole 0..1 texture. */
    public static void box(PoseStack pose, VertexConsumer vc, float x0, float y0, float z0, float x1, float y1, float z1,
                           float yawDeg, int light, int overlay) {
        PoseStack.Pose p = pose.last();
        // north (-Z)
        vertex(p, vc, x1, y0, z0, 0, 1, 0, 0, -1, yawDeg, light, overlay);
        vertex(p, vc, x0, y0, z0, 1, 1, 0, 0, -1, yawDeg, light, overlay);
        vertex(p, vc, x0, y1, z0, 1, 0, 0, 0, -1, yawDeg, light, overlay);
        vertex(p, vc, x1, y1, z0, 0, 0, 0, 0, -1, yawDeg, light, overlay);
        // south (+Z)
        vertex(p, vc, x0, y0, z1, 0, 1, 0, 0, 1, yawDeg, light, overlay);
        vertex(p, vc, x1, y0, z1, 1, 1, 0, 0, 1, yawDeg, light, overlay);
        vertex(p, vc, x1, y1, z1, 1, 0, 0, 0, 1, yawDeg, light, overlay);
        vertex(p, vc, x0, y1, z1, 0, 0, 0, 0, 1, yawDeg, light, overlay);
        // west (-X)
        vertex(p, vc, x0, y0, z0, 0, 1, -1, 0, 0, yawDeg, light, overlay);
        vertex(p, vc, x0, y0, z1, 1, 1, -1, 0, 0, yawDeg, light, overlay);
        vertex(p, vc, x0, y1, z1, 1, 0, -1, 0, 0, yawDeg, light, overlay);
        vertex(p, vc, x0, y1, z0, 0, 0, -1, 0, 0, yawDeg, light, overlay);
        // east (+X)
        vertex(p, vc, x1, y0, z1, 0, 1, 1, 0, 0, yawDeg, light, overlay);
        vertex(p, vc, x1, y0, z0, 1, 1, 1, 0, 0, yawDeg, light, overlay);
        vertex(p, vc, x1, y1, z0, 1, 0, 1, 0, 0, yawDeg, light, overlay);
        vertex(p, vc, x1, y1, z1, 0, 0, 1, 0, 0, yawDeg, light, overlay);
        // up (+Y)
        vertex(p, vc, x0, y1, z1, 0, 1, 0, 1, 0, yawDeg, light, overlay);
        vertex(p, vc, x1, y1, z1, 1, 1, 0, 1, 0, yawDeg, light, overlay);
        vertex(p, vc, x1, y1, z0, 1, 0, 0, 1, 0, yawDeg, light, overlay);
        vertex(p, vc, x0, y1, z0, 0, 0, 0, 1, 0, yawDeg, light, overlay);
        // down (-Y)
        vertex(p, vc, x0, y0, z0, 0, 0, 0, -1, 0, yawDeg, light, overlay);
        vertex(p, vc, x1, y0, z0, 1, 0, 0, -1, 0, yawDeg, light, overlay);
        vertex(p, vc, x1, y0, z1, 1, 1, 0, -1, 0, yawDeg, light, overlay);
        vertex(p, vc, x0, y0, z1, 0, 1, 0, -1, 0, yawDeg, light, overlay);
    }

    /**
     * Vertical quad in the XY plane. Texture (0,0) is the top-left corner, (1,1) the bottom-right.
     *
     * @param front true to face +Z, false to face -Z
     */
    public static void verticalQuadZ(PoseStack pose, VertexConsumer vc, float x0, float y0, float x1, float y1, float z,
                                     boolean front, float yawDeg, int light, int overlay) {
        PoseStack.Pose p = pose.last();
        if (front) {
            vertex(p, vc, x0, y0, z, 0, 1, 0, 0, 1, yawDeg, light, overlay);
            vertex(p, vc, x1, y0, z, 1, 1, 0, 0, 1, yawDeg, light, overlay);
            vertex(p, vc, x1, y1, z, 1, 0, 0, 0, 1, yawDeg, light, overlay);
            vertex(p, vc, x0, y1, z, 0, 0, 0, 0, 1, yawDeg, light, overlay);
        } else {
            vertex(p, vc, x1, y0, z, 0, 1, 0, 0, -1, yawDeg, light, overlay);
            vertex(p, vc, x0, y0, z, 1, 1, 0, 0, -1, yawDeg, light, overlay);
            vertex(p, vc, x0, y1, z, 1, 0, 0, 0, -1, yawDeg, light, overlay);
            vertex(p, vc, x1, y1, z, 0, 0, 0, 0, -1, yawDeg, light, overlay);
        }
    }
}
