package dev.mine3d.spatial;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import dev.mine3d.spatial.json.BlockPos3iKeyAdapter;
import dev.mine3d.spatial.json.BlockPos3iMapTypeAdapterFactory;
import dev.mine3d.spatial.json.SealedTypeAdapterFactory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpatialTypesTest {
    sealed interface SampleNode permits LeafNode, BranchNode {
    }

    record LeafNode(String label) implements SampleNode {
    }

    record BranchNode(int weight) implements SampleNode {
    }

    @Test
    void blockPosHandlesNegativeChunkCoordinatesAndDistance() {
        BlockPos3i pos = new BlockPos3i(-1, -17, 32);
        assertEquals(-1, pos.chunkX());
        assertEquals(-2, pos.chunkY());
        assertEquals(2, pos.chunkZ());
        assertEquals(15, pos.localX());
        assertEquals(15, pos.localY());
        assertEquals(0, pos.localZ());
        assertEquals(pos, BlockPos3i.fromKeyString(pos.toKeyString()));
        assertEquals(25L, new BlockPos3i(0, 0, 0).distanceSquared(new BlockPos3i(3, 4, 0)));
        assertEquals(5.0, new BlockPos3i(0, 0, 0).distanceTo(new BlockPos3i(3, 4, 0)), 1e-9);
    }

    @Test
    void facingRoundTripsRelativeCoordinates() {
        BlockPos3i origin = new BlockPos3i(10, 64, -20);
        RelativeVec3 rel = new RelativeVec3(3, 2, -1);
        for (Facing facing : Facing.values()) {
            BlockPos3i abs = facing.toAbsolute(origin, rel);
            assertEquals(rel, facing.toRelative(origin, abs));
            assertEquals(facing, facing.opposite().opposite());
            assertEquals(facing, facing.rotateLeft().rotateRight());
        }
        assertEquals(new BlockPos3i(12, 63, -23), Facing.NORTH.toAbsolute(origin, rel));
    }

    @Test
    void worldIdStorageKeyIsSafeAndCollisionResistant() {
        WorldId a = new WorldId("play.example.com:25565");
        WorldId b = new WorldId("play_example_com_25565");
        assertTrue(a.storageKey().matches("[a-z0-9_-]+"));
        assertEquals(a.storageKey(), new WorldId("play.example.com:25565").storageKey());
        assertNotEquals(a.storageKey(), b.storageKey());
    }

    @Test
    void spatialCellCopiesArrayAndUsesContentEquality() {
        int[] heights = new int[SpatialCell.HEIGHTMAP_LENGTH];
        Arrays.fill(heights, SpatialCell.EMPTY_TOP_Y);
        heights[2 * 16 + 3] = 72;

        CellKey key = CellKey.fromBlockPos(new DimensionId("minecraft:overworld"), new BlockPos3i(3, 72, 2));
        Map<BlockPos3i, HazardMarker> hazards = new HashMap<>();
        hazards.put(new BlockPos3i(3, 70, 2), new HazardMarker(new BlockPos3i(3, 70, 2), HazardKind.LAVA, 3, 100L));

        SpatialCell cell1 = new SpatialCell(
            key, heights, List.of(), Set.of(new FeatureTag("cave")),
            Map.of(), hazards, Map.of(), 100L, "agent-1"
        );
        SpatialCell cell2 = new SpatialCell(
            key, heights.clone(), List.of(), Set.of(new FeatureTag("cave")),
            Map.of(), hazards, Map.of(), 100L, "agent-1"
        );

        heights[2 * 16 + 3] = 99;
        assertEquals(72, cell1.topYAt(3, 2));
        assertEquals(SpatialCell.EMPTY_TOP_Y, cell1.topYAt(0, 0));
        assertEquals(cell1, cell2);
        assertEquals(cell1.hashCode(), cell2.hashCode());

        int[] copy = cell1.sectionTopYCopy();
        copy[0] = 5;
        assertEquals(SpatialCell.EMPTY_TOP_Y, cell1.topYAt(0, 0));
        assertThrows(UnsupportedOperationException.class, () -> cell1.features().add(new FeatureTag("x")));
    }

    @Test
    void entitySightingExpirationChecksTtl() {
        EntitySighting sighting = new EntitySighting("e1", "minecraft:cow", new BlockPos3i(0, 64, 0), 10L, 20L);
        assertFalse(sighting.isExpired(29L));
        assertTrue(sighting.isExpired(30L));
    }

    @Test
    void gsonAdaptersSerializeBlockPosMapsAndSealedTypesDeterministically() {
        SealedTypeAdapterFactory<SampleNode> sealedFactory = SealedTypeAdapterFactory.of(SampleNode.class)
            .register(
                "leaf",
                LeafNode.class,
                (node, obj) -> obj.addProperty("label", node.label()),
                obj -> new LeafNode(obj.get("label").getAsString())
            )
            .register(
                "branch",
                BranchNode.class,
                (node, obj) -> obj.addProperty("weight", node.weight()),
                obj -> new BranchNode(obj.get("weight").getAsInt())
            )
            .build();

        Gson gson = new GsonBuilder()
            .registerTypeAdapter(BlockPos3i.class, new BlockPos3iKeyAdapter())
            .registerTypeAdapterFactory(new BlockPos3iMapTypeAdapterFactory())
            .registerTypeAdapterFactory(sealedFactory)
            .create();

        Type mapType = new TypeToken<Map<BlockPos3i, SampleNode>>() {}.getType();
        Map<BlockPos3i, SampleNode> original = Map.of(
            new BlockPos3i(2, 64, 0), new BranchNode(7),
            new BlockPos3i(-1, 63, 4), new LeafNode("oak")
        );

        String json = gson.toJson(original, mapType);
        assertEquals(
            "{\"-1,63,4\":{\"type\":\"leaf\",\"label\":\"oak\"},\"2,64,0\":{\"type\":\"branch\",\"weight\":7}}",
            json
        );
        Map<BlockPos3i, SampleNode> decoded = gson.fromJson(json, mapType);
        assertEquals(original, decoded);

        assertThrows(JsonParseException.class, () -> gson.fromJson("{\"type\":\"unknown\"}", SampleNode.class));
        assertThrows(JsonParseException.class, () -> gson.fromJson("{\"label\":\"x\"}", SampleNode.class));
    }
}
