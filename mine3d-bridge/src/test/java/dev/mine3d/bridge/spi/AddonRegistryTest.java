package dev.mine3d.bridge.spi;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AddonRegistryTest {
    @Test
    void registersAndResolvesToolsWhileRejectingDuplicates() {
        AddonRegistry registry = new AddonRegistry();
        ToolDescriptor sensorTool = new ToolDescriptor("scan_cell", "Reads a cell", "{}");
        ToolDescriptor actionTool = new ToolDescriptor("place_block", "Places a block", "{}");

        Mine3DSensorAddon sensor = new Mine3DSensorAddon() {
            @Override
            public String id() {
                return "sensor-1";
            }

            @Override
            public List<ToolDescriptor> tools() {
                return List.of(sensorTool);
            }

            @Override
            public ToolResult invoke(String toolName, String argsJson) {
                return ToolResult.success("ok", "{}");
            }
        };

        Mine3DActionAddon action = new Mine3DActionAddon() {
            @Override
            public String id() {
                return "action-1";
            }

            @Override
            public List<ToolDescriptor> tools() {
                return List.of(actionTool);
            }

            @Override
            public ToolResult invoke(String toolName, String argsJson) {
                return ToolResult.failure("nope", "ERR");
            }
        };

        registry.registerSensor(sensor);
        registry.registerAction(action);
        registry.registerDecisionHook(new Mine3DDecisionHook() {
            @Override
            public String id() {
                return "hook-1";
            }

            @Override
            public Optional<String> beforeAction(String toolName, String argsJson) {
                return Optional.empty();
            }
        });

        assertEquals(2, registry.allTools().size());
        assertTrue(registry.findSensorTool("scan_cell").isPresent());
        assertTrue(registry.findActionTool("place_block").isPresent());
        assertThrows(IllegalArgumentException.class, () -> registry.registerSensor(sensor));
        assertThrows(IllegalArgumentException.class, () -> registry.registerAction(new Mine3DActionAddon() {
            @Override
            public String id() {
                return "action-dup-tool";
            }

            @Override
            public List<ToolDescriptor> tools() {
                return List.of(sensorTool);
            }

            @Override
            public ToolResult invoke(String toolName, String argsJson) {
                return ToolResult.success("ok", "{}");
            }
        }));
    }
}
