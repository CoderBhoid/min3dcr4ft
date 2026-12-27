package dev.mine3d.bridge.mcp;

import dev.mine3d.bridge.runtime.ChatSafetyGuard;

import java.net.InetAddress;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public record McpServerConfig(
    String host,
    int port,
    int maxRequestsPerSecond,
    int maxChatLength,
    int maxLidarRays,
    double maxLidarDistance,
    boolean autoDisablePauseOnLostFocus,
    boolean allowNonLoopback,
    long commandTimeoutMs,
    long sessionIdleSeconds,
    Set<String> allowedChatCommands,
    long minChatIntervalMs
) {
    public McpServerConfig {
        Objects.requireNonNull(host, "host");
        if (host.isBlank()) {
            throw new IllegalArgumentException("host must not be blank");
        }
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("port must be in [0, 65535], got " + port);
        }
        if (maxRequestsPerSecond <= 0) {
            throw new IllegalArgumentException("maxRequestsPerSecond must be > 0");
        }
        if (maxChatLength < 1 || maxChatLength > 256) {
            throw new IllegalArgumentException("maxChatLength must be in [1, 256], got " + maxChatLength);
        }
        if (maxLidarRays <= 0) {
            throw new IllegalArgumentException("maxLidarRays must be > 0");
        }
        if (!Double.isFinite(maxLidarDistance) || maxLidarDistance <= 0.0) {
            throw new IllegalArgumentException("maxLidarDistance must be finite and > 0");
        }
        if (commandTimeoutMs <= 0L) {
            throw new IllegalArgumentException("commandTimeoutMs must be > 0");
        }
        if (sessionIdleSeconds <= 0L) {
            throw new IllegalArgumentException("sessionIdleSeconds must be > 0");
        }
        if (minChatIntervalMs < 0L) {
            throw new IllegalArgumentException("minChatIntervalMs must be >= 0");
        }
        if (!allowNonLoopback && !isLoopbackHost(host)) {
            throw new IllegalArgumentException("Non-loopback host rejected unless allowNonLoopback is true: " + host);
        }
        Objects.requireNonNull(allowedChatCommands, "allowedChatCommands");
        Set<String> normalized = new HashSet<>();
        for (String command : allowedChatCommands) {
            normalized.add(ChatSafetyGuard.normalizeCommand(command));
        }
        allowedChatCommands = Set.copyOf(normalized);
    }

    public static McpServerConfig defaults() {
        return new McpServerConfig(
            "127.0.0.1",
            8080,
            30,
            120,
            128,
            64.0,
            true,
            false,
            2000L,
            300L,
            Set.of(),
            1500L
        );
    }

    static boolean isLoopbackHost(String host) {
        String candidate = host.trim();
        if (candidate.equalsIgnoreCase("localhost")) {
            return true;
        }
        if (candidate.startsWith("[") && candidate.endsWith("]")) {
            candidate = candidate.substring(1, candidate.length() - 1);
        }
        try {
            return InetAddress.ofLiteral(candidate).isLoopbackAddress();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
