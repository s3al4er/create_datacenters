package com.createdatacenters.dcos;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Server-side configuration for the hidden simulated host resource budget shared by all
 * powered-on servers. Limits are never shown in player-facing GUIs or tooltips.
 *
 * Consumption model (per powered-on server):
 *   1 x 64 GB RAM module  -> 1024 MiB of the real host budget
 *   1 x EPYC 9754 socket  ->  500 millicores (0.5 core) of the real host budget
 */
public final class DcosConfig {
    private DcosConfig() {}

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue MAX_TOTAL_RAM_MB;
    public static final ModConfigSpec.IntValue MAX_TOTAL_CORES;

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
}
