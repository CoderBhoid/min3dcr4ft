package dev.mine3d.bridge.spi;

import java.util.Objects;

public record ToolResult(boolean ok, String summary, String payloadJson, String errorCode) {
    public ToolResult {
        Objects.requireNonNull(summary, "summary");
    }

    public static ToolResult success(String summary, String payloadJson) {
        return new ToolResult(true, summary, payloadJson, null);
    }

    public static ToolResult failure(String summary, String errorCode) {
        return new ToolResult(false, summary, null, errorCode);
    }
}
