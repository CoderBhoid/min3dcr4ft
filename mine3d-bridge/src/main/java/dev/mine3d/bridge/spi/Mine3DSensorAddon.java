package dev.mine3d.bridge.spi;

import java.util.List;

public interface Mine3DSensorAddon {
    String id();

    List<ToolDescriptor> tools();

    ToolResult invoke(String toolName, String argsJson);
}
