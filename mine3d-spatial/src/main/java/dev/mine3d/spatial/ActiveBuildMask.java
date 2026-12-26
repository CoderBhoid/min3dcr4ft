package dev.mine3d.spatial;

import java.util.Map;

public record ActiveBuildMask(Map<BlockPos3i, String> expectedBlocks) {
    public ActiveBuildMask {
        expectedBlocks = Map.copyOf(expectedBlocks);
    }

    public boolean isEmpty() {
        return expectedBlocks.isEmpty();
    }
}
