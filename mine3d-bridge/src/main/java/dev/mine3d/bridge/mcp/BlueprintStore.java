package dev.mine3d.bridge.mcp;

import dev.mine3d.builder.Blueprint;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class BlueprintStore {
    private final ConcurrentHashMap<String, Blueprint> blueprints = new ConcurrentHashMap<>();

    public void put(Blueprint blueprint) {
        Objects.requireNonNull(blueprint, "blueprint");
        blueprints.put(blueprint.id(), blueprint);
    }

    public Optional<Blueprint> get(String blueprintId) {
        if (blueprintId == null || blueprintId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(blueprints.get(blueprintId));
    }

    public List<String> listIds() {
        return blueprints.keySet().stream().sorted().toList();
    }

    public int size() {
        return blueprints.size();
    }
}
