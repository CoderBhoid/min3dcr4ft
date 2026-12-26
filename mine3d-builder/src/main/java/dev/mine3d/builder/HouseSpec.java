package dev.mine3d.builder;

import java.util.Map;

public record HouseSpec(
    int width,
    int depth,
    int wallHeight,
    int roofPitch,
    Map<String, String> palette
) {
    public HouseSpec {
        palette = Map.copyOf(palette);
    }
}
