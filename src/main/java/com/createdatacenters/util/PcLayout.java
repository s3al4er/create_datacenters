package com.createdatacenters.util;

import com.createdatacenters.content.pc.PcPart;

/**
 * Geometry constants and component anchors for the desktop PC case (all values in model pixels).
 * The anchors are the centres of the part models and must match tools/gen_assets.py.
 */
public final class PcLayout {
    private PcLayout() {}

    /** Desktop tower footprint in the block. */
    public static final float CASE_X0_PX = 4.0f;
    public static final float CASE_X1_PX = 12.0f;
    public static final float CASE_Z0_PX = 2.5f;
    public static final float CASE_Z1_PX = 14.8f;
    public static final float CASE_HEIGHT_PX = 14.9f;

    /** Rear-panel I/O anchors (model coordinates relative to the block, south-facing). */
    public static final float PC_HDMI_X_PX = 6.3f;
    public static final float PC_HDMI_Y_PX = 4.2f;
    public static final float PC_HDMI_Z_PX = 2.5f;
    public static final float PC_LAN_X_PX = 9.1f;
    public static final float PC_LAN_Y_PX = 10.6f;
    public static final float PC_LAN_Z_PX = 2.5f;

    /** Monitor geometry and HDMI port (rear face). */
    public static final float MONITOR_X0_PX = 3.0f;
    public static final float MONITOR_X1_PX = 13.0f;
    public static final float MONITOR_Z0_PX = 5.0f;
    public static final float MONITOR_Z1_PX = 11.0f;
    public static final float MONITOR_HEIGHT_PX = 12.6f;
    public static final float MONITOR_HDMI_X_PX = 10.6f;
    public static final float MONITOR_HDMI_Y_PX = 5.8f;
    public static final float MONITOR_HDMI_Z_PX = 7.4f;

    /** Keyboard block footprint. */
    public static final float KEYBOARD_X0_PX = 1.5f;
    public static final float KEYBOARD_X1_PX = 14.5f;
    public static final float KEYBOARD_Z0_PX = 5.0f;
    public static final float KEYBOARD_Z1_PX = 12.0f;
    public static final float KEYBOARD_HEIGHT_PX = 1.2f;

    /** Centre of component {@code index} of the given part inside the tower, in model pixels. */
    public static float[] anchor(PcPart part, int index) {
        return switch (part) {
            case MOTHERBOARD -> new float[]{4.775f, 6.55f, 8.0f};
            case CPU -> new float[]{4.86f, 8.7f, 7.4f};
            case COOLER -> new float[]{5.86f, 8.6f, 7.4f};
            case PSU -> new float[]{8.05f, 1.6f, 5.2f};
            case RAM -> new float[]{5.2f, 9.0f, 9.15f + 0.4f * index};
            case GPU -> new float[]{6.2f, 4.2f, 7.425f};
            case SSD -> new float[]{4.85f, 1.75f + 0.8f * index, 10.5f};
        };
    }
}
