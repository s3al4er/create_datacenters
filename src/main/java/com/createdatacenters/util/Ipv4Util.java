package com.createdatacenters.util;

/** Small IPv4 helpers shared by the ISP registry, edge pools and GUIs. */
public final class Ipv4Util {
    private Ipv4Util() {}

    /** Parsed IPv4 CIDR block (addresses are kept as unsigned 32-bit values in a long). */
    public record Cidr(long network, int prefix, long firstHost, long lastHost) {
        public boolean contains(long ip) {
            return ip >= firstHost && ip <= lastHost;
        }

        /** Last address of the block including the broadcast address. */
        public long lastAddress() {
            long hostBits = prefix == 0 ? 0xFFFFFFFFL : ((1L << (32 - prefix)) - 1L);
            return network | hostBits;
        }

        /** True when the whole {@code other} block is inside this block. */
        public boolean contains(Cidr other) {
            if (other == null) return false;
            return other.network >= network && other.lastAddress() <= lastAddress();
        }
    }

    public static Cidr parseCidr(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (t.isEmpty()) return null;
        String[] parts = t.split("/", -1);
        if (parts.length > 2) return null;
        long ip = parseIp(parts[0]);
        if (ip < 0) return null;
        int prefix = 24;
        if (parts.length == 2) {
            try {
                prefix = Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (prefix < 0 || prefix > 32) return null;
        long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        long network = ip & mask;
        long broadcast = network | (~mask & 0xFFFFFFFFL);
        long first = network;
        long last = broadcast;
        if (prefix <= 30) {
            first = network + 1;
            last = broadcast - 1;
        }
        return new Cidr(network, prefix, first, last);
    }

    public static long parseIp(String text) {
        if (text == null) return -1;
        String[] parts = text.trim().split("\\.", -1);
        if (parts.length != 4) return -1;
        long out = 0;
        for (String p : parts) {
            int v;
            try {
                v = Integer.parseInt(p);
            } catch (NumberFormatException e) {
                return -1;
            }
            if (v < 0 || v > 255) return -1;
            out = (out << 8) | v;
        }
        return out & 0xFFFFFFFFL;
    }

    public static String formatIp(long ip) {
        return ((ip >>> 24) & 255) + "." + ((ip >>> 16) & 255) + "." + ((ip >>> 8) & 255) + "." + (ip & 255);
    }

    public static boolean isValidCidr(String text) {
        return parseCidr(text) != null;
    }

    public static long nthAddress(Cidr cidr, int index) {
        long size = cidr.lastHost() - cidr.firstHost() + 1;
        if (size <= 0) return -1;
        long offset = Math.floorMod(index, size);
        return cidr.firstHost() + offset;
    }
}
