package dev.mine3d.bridge.spi;

import java.util.Optional;

public interface Mine3DDecisionHook {
    String id();

    Optional<String> beforeAction(String toolName, String argsJson);

    default void afterAction(String toolName, String argsJson, ToolResult result) {
    }
}
