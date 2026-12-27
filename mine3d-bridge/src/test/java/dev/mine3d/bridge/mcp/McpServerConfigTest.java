package dev.mine3d.bridge.mcp;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class McpServerConfigTest {
    @Test
    void defaultsUseBoundedChatLengthAndInterval() {
        McpServerConfig defaults = McpServerConfig.defaults();
        assertEquals(120, defaults.maxChatLength());
        assertEquals(1500L, defaults.minChatIntervalMs());
    }

    @Test
    void validatesChatLengthAndIntervalBounds() {
        McpServerConfig custom = new McpServerConfig(
            "127.0.0.1", 8080, 30, 200, 128, 64.0, true, false, 2000L, 300L, Set.of(), 0L
        );
        assertEquals(200, custom.maxChatLength());
        assertEquals(0L, custom.minChatIntervalMs());

        McpServerConfig max = new McpServerConfig(
            "127.0.0.1", 8080, 30, 256, 128, 64.0, true, false, 2000L, 300L, Set.of(), 250L
        );
        assertEquals(256, max.maxChatLength());
        assertEquals(250L, max.minChatIntervalMs());

        assertThrows(IllegalArgumentException.class, () -> new McpServerConfig(
            "127.0.0.1", 8080, 30, 0, 128, 64.0, true, false, 2000L, 300L, Set.of(), 1500L
        ));
        assertThrows(IllegalArgumentException.class, () -> new McpServerConfig(
            "127.0.0.1", 8080, 30, 257, 128, 64.0, true, false, 2000L, 300L, Set.of(), 1500L
        ));
        assertThrows(IllegalArgumentException.class, () -> new McpServerConfig(
            "127.0.0.1", 8080, 30, 120, 128, 64.0, true, false, 2000L, 300L, Set.of(), -1L
        ));
    }
}
