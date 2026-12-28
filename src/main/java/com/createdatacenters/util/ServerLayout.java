package com.createdatacenters.util;

import com.createdatacenters.content.server.ServerPart;

/**
 * Where each installed component is drawn inside a chassis, in chassis model pixels (1/16 block).
 * The values are the centres of the component model's bounding box; the generated item/part models
 * are centred at (8, 8, 8) and positioned by these anchors at render time.
 */
public final class ServerLayout {
    private ServerLayout() {}

    /** Centre of component {@code index} of the given part, in chassis model pixels. */
    public static float[] anchor(ServerPart part, int index) {
        return switch (part) {
            case MOTHERBOARD -> new float[]{7.975f, 0.69f, 7.375f};
            case CPU -> new float[]{5.05f, 0.69f, 8.3f};
            case COOLER -> new float[]{5.05f, 2.0f, 8.3f};
            // two hot-swap modules side by side in the rear bay
            case PSU -> new float[]{3.675f + 2.7f * index, 1.85f, 3.2f};
            // 4 sticks on each side of the CPU cooler
            case RAM -> new float[]{index < 4 ? 2.8f + 0.3f * index : 6.4f + 0.3f * (index - 4), 1.375f, 8.3f};
            // 8 PCIe x16 cards (H100 NVL / desktop RTX 4090) standing in the slots, left to right
            case GPU, DESKTOP_GPU -> new float[]{8.2f + 0.65f * index, 2.375f, 6.475f};
            // 2 drives mounted on the front panel
            case SSD -> new float[]{3.3f + 1.7f * index, 2.425f, 14.15f};
        };
    }
}
