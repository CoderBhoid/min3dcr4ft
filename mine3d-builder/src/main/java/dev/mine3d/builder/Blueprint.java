package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public record Blueprint(
    String id,
    String name,
    BoundingBox3i bounds,
    Map<BlockPos3i, BlockStateSpec> blocks,
    List<BlockPos3i> supportAnchors
) {
    public static final Comparator<BlockPos3i> POS_ORDER =
        Comparator.comparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::y)
            .thenComparingInt(BlockPos3i::z);

    public Blueprint {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        if (id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
        if (name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        Objects.requireNonNull(bounds, "bounds");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(supportAnchors, "supportAnchors");
        TreeMap<BlockPos3i, BlockStateSpec> sorted = new TreeMap<>(POS_ORDER);
        for (Map.Entry<BlockPos3i, BlockStateSpec> entry : blocks.entrySet()) {
            BlockPos3i pos = Objects.requireNonNull(entry.getKey(), "block pos");
            BlockStateSpec state = Objects.requireNonNull(entry.getValue(), "block state");
            if (!bounds.contains(pos)) {
                throw new IllegalArgumentException("Block position outside bounds: " + pos);
            }
            sorted.put(pos, state);
        }
        blocks = Collections.unmodifiableMap(sorted);
        supportAnchors = List.copyOf(supportAnchors);
    }
}
