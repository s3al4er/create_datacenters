package com.createdatacenters.dcos;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Server-side configuration for the hidden simulated host resource budget shared by all
 * powered-on servers. Limits are never shown in player-facing GUIs or tooltips.
 *
 * Installed hardware never reserves any budget: powered-on servers are idle at 0 usage.
 * Only actually running DCOS scripts consume the hidden host budget: memory allocated by script
 * threads and CPU load measured from their thread CPU time. When the total exceeds a limit the
 * device that caused the overflow is powered off (or its terminal session reset for a laptop);
 * if still over, the devices with the largest usage are killed until the total fits.
 */
public final class DcosConfig {
    private DcosConfig() {}

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue MAX_TOTAL_RAM_MB;
    public static final ModConfigSpec.IntValue MAX_TOTAL_CORES;
    public static final ModConfigSpec.DoubleValue MAX_MODEL_SIZE_B;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.comment("Hidden simulated host resource limits shared by all powered-on servers. 0 disables a limit.").push("resources");
        MAX_TOTAL_RAM_MB = b
                .comment("Total real RAM budget in MiB for all powered-on servers. Default 4096 (4 GiB).")
                .defineInRange("maxTotalRamMb", 4096, 0, Integer.MAX_VALUE);
        MAX_TOTAL_CORES = b
                .comment("Total real CPU core budget for all powered-on servers. Default 2 cores.")
                .defineInRange("maxTotalCores", 2, 0, 100000);
        b.pop();
        b.comment("DCOS LLM runtimes (dcllm): model downloads and inference limits.").push("llm");
        MAX_MODEL_SIZE_B = b
                .comment("Maximum allowed model size in billions of parameters (default 1B). 0 disables the limit.")
                .defineInRange("maxModelSizeB", 1.0, 0.0, 100000.0);
        b.pop();
        SPEC = b.build();
    }

    public static int maxTotalRamMb() {
        try {
            return MAX_TOTAL_RAM_MB.get();
        } catch (Throwable t) {
            return 4096;
        }
    }

    public static int maxTotalCores() {
        try {
            return MAX_TOTAL_CORES.get();
        } catch (Throwable t) {
            return 2;
        }
    }

    /** Maximum allowed model size in billions of parameters (0 = unlimited). Default 1B. */
    public static double maxModelSizeB() {
        try {
            return MAX_MODEL_SIZE_B.get();
        } catch (Throwable t) {
            return 1.0;
        }
    }
}
