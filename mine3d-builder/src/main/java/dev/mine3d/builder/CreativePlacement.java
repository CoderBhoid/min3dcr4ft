package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Objects;

public record CreativePlacement(BlockPos3i worldPos, BlockStateSpec state) {
    public CreativePlacement {
        Objects.requireNonNull(worldPos, "worldPos");
        Objects.requireNonNull(state, "state");
    }
}
