package com.createdatacenters.util;

import com.createdatacenters.content.pc.PcData;
import com.createdatacenters.content.pc.PcPart;
import com.createdatacenters.content.server.ServerData;
import com.createdatacenters.content.server.ServerPart;

/**
 * Hardware description of a DCOS machine (laptop or assembled server). Used by the shell to render
 * {@code /proc/*}, {@code free}, {@code lspci}, {@code dmesg} and friends from the actually installed
 * components instead of hardcoded values.
 */
public record HardwareProfile(String hostname, String cpuModel, int cpuSockets, int coresPerSocket, double cpuMhz,
                              long memTotalKb, int gpuCount, String gpuModel, int ssdCount, int psuCount,
                              boolean motherboard, boolean cooler, boolean server) {

    public static HardwareProfile laptop() {
        return new HardwareProfile("dcos", "DCOS Virtual CPU @ 3.20GHz", 1, 1, 3200.0,
                2048000L, 0, "", 1, 1, true, true, false);
    }

    public static HardwareProfile pc(PcData data) {
        int ramModules = data.get(PcPart.RAM);
        int desktopGpus = data.get(PcPart.GPU);
        int h100s = data.get(PcPart.H100);
        String gpuModel;
        if (desktopGpus > 0 && h100s > 0) gpuModel = "NVIDIA GeForce RTX 4090 + NVIDIA H100 NVL 94GB";
        else if (h100s > 0) gpuModel = "NVIDIA H100 NVL 94GB";
        else gpuModel = "NVIDIA GeForce RTX 4090";
        return new HardwareProfile("pc", "Intel Core i9-14900K", 1, 24, 3200.0,
                (long) ramModules * 32L * 1024L * 1024L,
                desktopGpus + h100s, gpuModel,
                data.get(PcPart.SSD), data.get(PcPart.PSU),
                data.has(PcPart.MOTHERBOARD), data.has(PcPart.COOLER), false);
    }

    public static HardwareProfile server(ServerData data) {
        int sockets = data.get(ServerPart.CPU);
        int ramModules = data.get(ServerPart.RAM);
        int h100s = data.get(ServerPart.GPU);
        int desktopGpus = data.get(ServerPart.DESKTOP_GPU);
        String gpuModel;
        if (h100s > 0 && desktopGpus > 0) gpuModel = "NVIDIA H100 NVL 94GB + NVIDIA GeForce RTX 4090";
        else if (desktopGpus > 0) gpuModel = "NVIDIA GeForce RTX 4090";
        else gpuModel = "NVIDIA H100 NVL 94GB";
        return new HardwareProfile("server", "AMD EPYC 9754 128-Core Processor", sockets, 128, 2250.0,
                (long) ramModules * 64L * 1024L * 1024L,
                h100s + desktopGpus, gpuModel,
                data.get(ServerPart.SSD), data.get(ServerPart.PSU),
                data.has(ServerPart.MOTHERBOARD), data.has(ServerPart.COOLER), true);
    }

    public int totalThreads() {
        return Math.max(1, cpuSockets * Math.max(1, coresPerSocket));
    }

    public long memFreeKb() {
        return Math.max(0, memTotalKb * 72 / 100);
    }

    public long memAvailableKb() {
        return Math.max(0, memTotalKb * 84 / 100);
    }

    public long memBuffersKb() {
        return memTotalKb / 50;
    }

    public long memCachedKb() {
        return memTotalKb / 10;
    }

    public long memUsedKb() {
        return Math.max(0, memTotalKb - memAvailableKb());
    }

    /** Compact single-line representation for the SSH result payload. */
    public String toWire() {
        return String.join("|",
                hostname == null ? "dcos" : hostname,
                cpuModel == null ? "" : cpuModel,
                Integer.toString(cpuSockets),
                Integer.toString(coresPerSocket),
                Double.toString(cpuMhz),
                Long.toString(memTotalKb),
                Integer.toString(gpuCount),
                gpuModel == null ? "" : gpuModel,
                Integer.toString(ssdCount),
                Integer.toString(psuCount),
                motherboard ? "1" : "0",
                cooler ? "1" : "0",
                server ? "1" : "0");
    }

    public static HardwareProfile fromWire(String wire) {
        if (wire == null || wire.isEmpty()) return laptop();
        String[] p = wire.split("\\|", -1);
        if (p.length < 13) return laptop();
        try {
            return new HardwareProfile(
                    p[0], p[1], Integer.parseInt(p[2]), Integer.parseInt(p[3]), Double.parseDouble(p[4]),
                    Long.parseLong(p[5]), Integer.parseInt(p[6]), p[7], Integer.parseInt(p[8]),
                    Integer.parseInt(p[9]), "1".equals(p[10]), "1".equals(p[11]), "1".equals(p[12]));
        } catch (NumberFormatException e) {
            return laptop();
        }
    }
}
