package com.createdatacenters.util;

import java.util.List;

/**
 * Result of a simulated network ping: resolved IPv4 address, TTL and one RTT per packet in
 * milliseconds (a negative value means the packet timed out / host unreachable). When
 * {@link #error()} is non-null the ping could not even be sent.
 */
public record PingResult(String ip, int ttl, List<Double> rtts, String error) {
    public static PingResult error(String error) {
        return new PingResult("", 0, List.of(), error);
    }

    public static PingResult ok(String ip, int ttl, List<Double> rtts) {
        return new PingResult(ip, ttl, List.copyOf(rtts), null);
    }

    public static PingResult loss(String ip, int ttl, int count) {
        Double[] values = new Double[Math.max(1, count)];
        java.util.Arrays.fill(values, -1.0);
        return new PingResult(ip, ttl, List.of(values), null);
    }
}
