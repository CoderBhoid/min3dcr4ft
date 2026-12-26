package dev.mine3d.builder;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import dev.mine3d.builder.json.BuilderJson;
import dev.mine3d.builder.json.JsonBlueprintCodec;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonBlueprintCodecTest {
    @Test
    void blueprintRoundTripsWithCompactBlockPosKeys() {
        Blueprint original = HouseMacro.generate(new HouseSpec(7, 7, 4, 3, Map.of()));
        JsonBlueprintCodec codec = new JsonBlueprintCodec();
        assertEquals("json", codec.formatId());

        byte[] encoded = codec.encode(original);
        String json = new String(encoded, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"0,0,0\""));
        assertTrue(json.contains("\"blocks\""));

        Blueprint decoded = codec.decode(encoded);
        assertEquals(original, decoded);
    }

    @Test
    void allEighteenGeometryOpsRoundTripWithTypeDiscriminators() {
        Gson gson = BuilderJson.createGson();
        BlockStateSpec stone = BlockStateSpec.of("minecraft:stone");
        BlockStateSpec stair = BlockStateSpec.of("minecraft:oak_stairs", Map.of("facing", "north", "half", "bottom"));
        BlockStateSpec door = BlockStateSpec.of("minecraft:oak_door");
        BlockStateSpec torch = BlockStateSpec.of("minecraft:torch");
        BlockStateSpec glass = BlockStateSpec.of("minecraft:glass_pane");

        List<GeometryOp> ops = List.of(
            new GeometryOp.Box(new BlockPos3i(0, 0, 0), new BlockPos3i(2, 2, 2), stone),
            new GeometryOp.HollowBox(new BlockPos3i(0, 0, 0), new BlockPos3i(4, 4, 4), stone, 1),
            new GeometryOp.Cylinder(new BlockPos3i(0, 0, 0), 3, 5, stone, true),
            new GeometryOp.Cone(new BlockPos3i(0, 0, 0), 3, 4, stone, false),
            new GeometryOp.Dome(new BlockPos3i(0, 0, 0), 3, stone, true),
            new GeometryOp.Arch(new BlockPos3i(0, 0, 0), Facing.NORTH, 5, 4, 2, stone),
            new GeometryOp.PitchedRoof(new BlockPos3i(0, 0, 0), new BlockPos3i(6, 3, 6), Facing.NORTH, stair, stone),
            new GeometryOp.Staircase(new BlockPos3i(0, 0, 0), Facing.EAST, 2, 4, stair, stone),
            new GeometryOp.SpiralStair(new BlockPos3i(0, 0, 0), 1, 6, stair, stone),
            new GeometryOp.BattlementWall(new BlockPos3i(0, 0, 0), new BlockPos3i(8, 0, 0), 4, stone, stone),
            new GeometryOp.WindowCutout(new BlockPos3i(1, 1, 0), new BlockPos3i(2, 2, 0), glass),
            new GeometryOp.Doorway(new BlockPos3i(2, 0, 0), Facing.SOUTH, door, stone),
            new GeometryOp.InteriorFloor(new BlockPos3i(1, 0, 1), new BlockPos3i(5, 0, 5), stone),
            new GeometryOp.TorchGrid(new BlockPos3i(1, 1, 1), new BlockPos3i(5, 1, 5), 2, torch),
            new GeometryOp.GradeTerrain(new BlockPos3i(0, 0, 0), new BlockPos3i(6, 1, 6), stone, stone),
            new GeometryOp.Mirror(new BlockPos3i(0, 0, 0), "x", List.of(
                new GeometryOp.Box(new BlockPos3i(1, 0, 0), new BlockPos3i(1, 1, 0), stone)
            )),
            new GeometryOp.RepeatPattern(new BlockPos3i(2, 0, 0), 3, List.of(
                new GeometryOp.TorchGrid(new BlockPos3i(0, 0, 0), new BlockPos3i(0, 0, 0), 1, torch)
            )),
            new GeometryOp.PaletteSwap(Map.of("minecraft:stone", "minecraft:cobblestone"), List.of(
                new GeometryOp.Box(new BlockPos3i(0, 0, 0), new BlockPos3i(1, 0, 0), stone)
            ))
        );

        for (GeometryOp op : ops) {
            String json = gson.toJson(op, GeometryOp.class);
            assertTrue(json.contains("\"type\":\""), "Missing type discriminator in: " + json);
            GeometryOp decoded = gson.fromJson(json, GeometryOp.class);
            assertEquals(op, decoded);
        }

        assertThrows(JsonParseException.class, () -> gson.fromJson("{\"type\":\"bogus\"}", GeometryOp.class));
    }
}
