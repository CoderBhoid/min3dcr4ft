package dev.mine3d.bridge.runtime;

import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;

public final class ChatSafetyGuard {
    public record ValidationResult(boolean allowed, String sanitized, String reason) {
    }

    private final int maxLength;
    private final Set<String> allowedCommands;
    private final long minIntervalMs;
    private final LongSupplier clockMs;
    private boolean hasSentChat;
    private long lastChatSentMs;

    public ChatSafetyGuard(int maxLength, Set<String> allowedCommands) {
        this(maxLength, allowedCommands, 0L, System::currentTimeMillis);
    }

    public ChatSafetyGuard(int maxLength, Set<String> allowedCommands, long minIntervalMs) {
        this(maxLength, allowedCommands, minIntervalMs, System::currentTimeMillis);
    }

    public ChatSafetyGuard(int maxLength, Set<String> allowedCommands, long minIntervalMs, LongSupplier clockMs) {
        if (maxLength <= 0) {
            throw new IllegalArgumentException("maxLength must be > 0");
        }
        if (minIntervalMs < 0L) {
            throw new IllegalArgumentException("minIntervalMs must be >= 0");
        }
        Objects.requireNonNull(allowedCommands, "allowedCommands");
        Objects.requireNonNull(clockMs, "clockMs");
        this.maxLength = maxLength;
        this.minIntervalMs = minIntervalMs;
        this.clockMs = clockMs;
        Set<String> normalized = new HashSet<>();
        for (String cmd : allowedCommands) {
            String clean = normalizeCommand(cmd);
            if (!clean.isEmpty()) {
                normalized.add(clean);
            }
        }
        this.allowedCommands = Set.copyOf(normalized);
    }

    public synchronized ValidationResult validate(String rawMessage) {
        if (rawMessage == null) {
            return new ValidationResult(false, "", "Message must not be null");
        }
        for (int i = 0; i < rawMessage.length(); i++) {
            if (Character.isISOControl(rawMessage.charAt(i))) {
                return new ValidationResult(false, "", "Message contains disallowed control character");
            }
        }
        String sanitized = rawMessage.trim();
        if (sanitized.isEmpty()) {
            return new ValidationResult(false, "", "Message must not be blank");
        }
        if (sanitized.length() > maxLength) {
            return new ValidationResult(false, "", "Message exceeds max length " + maxLength);
        }
        if (sanitized.startsWith("/")) {
            int spaceIdx = sanitized.indexOf(' ');
            String word = spaceIdx >= 0 ? sanitized.substring(1, spaceIdx) : sanitized.substring(1);
            String normalized = word.toLowerCase(Locale.ROOT);
            if (normalized.isEmpty() || !allowedCommands.contains(normalized)) {
                return new ValidationResult(false, "", "Slash command not allowed: /" + normalized);
            }
            return new ValidationResult(true, sanitized, null);
        }
        if (minIntervalMs > 0L) {
            long now = clockMs.getAsLong();
            if (hasSentChat) {
                long elapsed = now - lastChatSentMs;
                if (elapsed < minIntervalMs) {
                    long remainingMs = minIntervalMs - elapsed;
                    return new ValidationResult(false, "", "Chat cooldown active (" + remainingMs + "ms remaining)");
                }
            }
            hasSentChat = true;
            lastChatSentMs = now;
        }
        return new ValidationResult(true, sanitized, null);
    }

    public static String normalizeCommand(String command) {
        Objects.requireNonNull(command, "command");
        String trimmed = command.trim();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Allowed command must not be blank");
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }
}
