package com.createdatacenters.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/** Argon2id password hashing with a random salt, encoded in a PHC-style string. */
public final class PasswordHasher {
    private PasswordHasher() {}

    private static final int MEMORY_KB = 19456; // 19 MiB
    private static final int ITERATIONS = 2;
    private static final int LANES = 1;
    private static final int TAG_LENGTH = 32;
    private static final int SALT_LENGTH = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Hashes a plaintext password with a fresh random salt: $argon2id$v=19$m=...$salt$hash. */
    public static String hash(String password) {
        byte[] salt = new byte[SALT_LENGTH];
        RANDOM.nextBytes(salt);
        byte[] hash = Argon2.hash(Argon2.TYPE_ID, password.getBytes(StandardCharsets.UTF_8), salt, null, null,
                ITERATIONS, MEMORY_KB, LANES, TAG_LENGTH);
        Base64.Encoder enc = Base64.getEncoder().withoutPadding();
        return "$argon2id$v=19$m=" + MEMORY_KB + ",t=" + ITERATIONS + ",p=" + LANES + "$"
                + enc.encodeToString(salt) + "$" + enc.encodeToString(hash);
    }

    public static boolean verify(String password, String encoded) {
        if (password == null || encoded == null || !encoded.startsWith("$argon2id$")) return false;
        String[] parts = encoded.split("\\$");
        if (parts.length != 6) return false;
        try {
            int m = 0, t = 0, p = 0;
            for (String kv : parts[3].split(",")) {
                String[] pair = kv.split("=", 2);
                if (pair.length != 2) continue;
                int v = Integer.parseInt(pair[1]);
                switch (pair[0]) {
                    case "m" -> m = v;
                    case "t" -> t = v;
                    case "p" -> p = v;
                }
            }
            if (m < 8 || t < 1 || p < 1) return false;
            Base64.Decoder dec = Base64.getDecoder();
            byte[] salt = dec.decode(parts[4]);
            byte[] expected = dec.decode(parts[5]);
            byte[] actual = Argon2.hash(Argon2.TYPE_ID, password.getBytes(StandardCharsets.UTF_8), salt, null, null,
                    t, m, p, expected.length);
            return MessageDigest.isEqual(expected, actual);
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static String algorithmLabel() {
        return "Argon2id v=19 m=" + MEMORY_KB + "KiB t=" + ITERATIONS + " p=" + LANES;
    }
}
