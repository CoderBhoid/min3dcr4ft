package dev.mine3d.bridge.spi;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public final class AddonRegistry {
    private final CopyOnWriteArrayList<Mine3DSensorAddon> sensors = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Mine3DActionAddon> actions = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Mine3DMemoryListener> memoryListeners = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Mine3DDecisionHook> decisionHooks = new CopyOnWriteArrayList<>();

    private final ConcurrentHashMap<String, Mine3DSensorAddon> sensorById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Mine3DActionAddon> actionById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Mine3DMemoryListener> listenerById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Mine3DDecisionHook> hookById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Mine3DSensorAddon> sensorByTool = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Mine3DActionAddon> actionByTool = new ConcurrentHashMap<>();

    public void registerSensor(Mine3DSensorAddon addon) {
        Objects.requireNonNull(addon, "addon");
        String id = requireNonBlank(addon.id(), "sensor id");
        if (sensorById.putIfAbsent(id, addon) != null) {
            throw new IllegalArgumentException("Duplicate sensor addon id: " + id);
        }
        List<String> registeredTools = new ArrayList<>();
        try {
            for (ToolDescriptor tool : addon.tools()) {
                Objects.requireNonNull(tool, "tool descriptor");
                if (actionByTool.containsKey(tool.name())
                    || sensorByTool.putIfAbsent(tool.name(), addon) != null) {
                    throw new IllegalArgumentException("Duplicate tool name: " + tool.name());
                }
                registeredTools.add(tool.name());
            }
            sensors.add(addon);
        } catch (RuntimeException e) {
            registeredTools.forEach(name -> sensorByTool.remove(name, addon));
            sensorById.remove(id, addon);
            throw e;
        }
    }

    public void registerAction(Mine3DActionAddon addon) {
        Objects.requireNonNull(addon, "addon");
        String id = requireNonBlank(addon.id(), "action id");
        if (actionById.putIfAbsent(id, addon) != null) {
            throw new IllegalArgumentException("Duplicate action addon id: " + id);
        }
        List<String> registeredTools = new ArrayList<>();
        try {
            for (ToolDescriptor tool : addon.tools()) {
                Objects.requireNonNull(tool, "tool descriptor");
                if (sensorByTool.containsKey(tool.name())
                    || actionByTool.putIfAbsent(tool.name(), addon) != null) {
                    throw new IllegalArgumentException("Duplicate tool name: " + tool.name());
                }
                registeredTools.add(tool.name());
            }
            actions.add(addon);
        } catch (RuntimeException e) {
            registeredTools.forEach(name -> actionByTool.remove(name, addon));
            actionById.remove(id, addon);
            throw e;
        }
    }

    public void registerMemoryListener(Mine3DMemoryListener listener) {
        Objects.requireNonNull(listener, "listener");
        String id = requireNonBlank(listener.id(), "memory listener id");
        if (listenerById.putIfAbsent(id, listener) != null) {
            throw new IllegalArgumentException("Duplicate memory listener id: " + id);
        }
        memoryListeners.add(listener);
    }

    public void registerDecisionHook(Mine3DDecisionHook hook) {
        Objects.requireNonNull(hook, "hook");
        String id = requireNonBlank(hook.id(), "decision hook id");
        if (hookById.putIfAbsent(id, hook) != null) {
            throw new IllegalArgumentException("Duplicate decision hook id: " + id);
        }
        decisionHooks.add(hook);
    }

    public List<Mine3DSensorAddon> sensors() {
        return List.copyOf(sensors);
    }

    public List<Mine3DActionAddon> actions() {
        return List.copyOf(actions);
    }

    public List<Mine3DMemoryListener> memoryListeners() {
        return List.copyOf(memoryListeners);
    }

    public List<Mine3DDecisionHook> decisionHooks() {
        return List.copyOf(decisionHooks);
    }

    public List<ToolDescriptor> allTools() {
        List<ToolDescriptor> tools = new ArrayList<>();
        for (Mine3DSensorAddon sensor : sensors) {
            tools.addAll(sensor.tools());
        }
        for (Mine3DActionAddon action : actions) {
            tools.addAll(action.tools());
        }
        return List.copyOf(tools);
    }

    public Optional<Mine3DSensorAddon> findSensorTool(String toolName) {
        Objects.requireNonNull(toolName, "toolName");
        return Optional.ofNullable(sensorByTool.get(toolName));
    }

    public Optional<Mine3DActionAddon> findActionTool(String toolName) {
        Objects.requireNonNull(toolName, "toolName");
        return Optional.ofNullable(actionByTool.get(toolName));
    }

    private static String requireNonBlank(String value, String label) {
        Objects.requireNonNull(value, label);
        if (value.isBlank()) {
            throw new IllegalArgumentException(label + " must not be blank");
        }
        return value;
    }
}
