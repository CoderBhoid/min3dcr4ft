package dev.mine3d.builder;

import java.util.Map;

public record CastleSpec(
    String style,
    int width,
    int depth,
    int wallHeight,
    int towerCount,
    int keepFloors,
    Map<String, String> palette
) {
    public CastleSpec {
        palette = Map.copyOf(palette);
    }
}
