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

    /**
     * IANA special-purpose IPv4 ranges that are not publicly routable on the Internet
     * (RFC 6890 / bogon space): private, loopback, link-local, CGNAT, documentation, multicast,
     * reserved/broadcast and the 0.0.0.0/8 "this network" block.
     */
    private static final Cidr[] SPECIAL_USE = {
            parseCidr("0.0.0.0/8"),
            parseCidr("10.0.0.0/8"),
            parseCidr("100.64.0.0/10"),
            parseCidr("127.0.0.0/8"),
            parseCidr("169.254.0.0/16"),
            parseCidr("172.16.0.0/12"),
            parseCidr("192.0.0.0/24"),
            parseCidr("192.0.2.0/24"),
            parseCidr("192.88.99.0/24"),
            parseCidr("192.168.0.0/16"),
            parseCidr("198.18.0.0/15"),
            parseCidr("198.51.100.0/24"),
            parseCidr("203.0.113.0/24"),
            parseCidr("224.0.0.0/4"),
            parseCidr("240.0.0.0/4")
    };

    /** True when the whole block lies inside a special-use (non-Internet) range. */
    public static boolean isSpecialUse(Cidr cidr) {
        if (cidr == null) return true;
        for (Cidr special : SPECIAL_USE) {
            if (special.contains(cidr)) return true;
        }
        return false;
    }

    /** True when the block intersects any special-use (non-Internet) range. */
    public static boolean overlapsSpecialUse(Cidr cidr) {
        if (cidr == null) return true;
        for (Cidr special : SPECIAL_USE) {
            if (special.contains(cidr) || cidr.contains(special)) return true;
        }
        return false;
    }

    /**
     * Whether a prefix may be registered in RIR and announced via BGP: no 0.0.0.0/prefix,
     * no /0 or 0.0.0.0 supernets, and no public announcement overlapping special-use space.
     */
    public static boolean isAnnounceable(Cidr cidr) {
        if (cidr == null) return false;
        if (cidr.prefix() == 0) return false;
        if (cidr.network() == 0L) return false;
        return !overlapsSpecialUse(cidr);
    }

    public static boolean isAnnounceable(String text) {
        return isAnnounceable(parseCidr(text));
    }

    public static long nthAddress(Cidr cidr, int index) {
        long size = cidr.lastHost() - cidr.firstHost() + 1;
        if (size <= 0) return -1;
        long offset = Math.floorMod(index, size);
        return cidr.firstHost() + offset;
    }
}
