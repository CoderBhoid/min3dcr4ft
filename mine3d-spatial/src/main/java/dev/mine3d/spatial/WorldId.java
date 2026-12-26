package dev.mine3d.spatial;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

public record WorldId(String value) {
    private static final int MAX_SLUG_PREFIX_LENGTH = 48;
    private static final int HASH_HEX_LENGTH = 12;

    public WorldId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("WorldId must not be blank");
        }
    }

    public String storageKey() {
        String normalized = value.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9_-]+", "_")
            .replaceAll("_+", "_")
            .replaceAll("^_+|_+$", "");
        if (normalized.isEmpty()) {
            normalized = "world";
        }
        if (normalized.length() > MAX_SLUG_PREFIX_LENGTH) {
            normalized = normalized.substring(0, MAX_SLUG_PREFIX_LENGTH).replaceAll("_+$", "");
            if (normalized.isEmpty()) {
                normalized = "world";
            }
        }
        // Suffix with a content hash so distinct IDs that sanitize identically never collide.
        return normalized + "-" + shortSha256(value);
    }

    private static String shortSha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, HASH_HEX_LENGTH);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
