package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeometryAndMacroTest {
    private static final BlockStateSpec STONE = BlockStateSpec.of("minecraft:stone");
    private static final BlockStateSpec BRICK = BlockStateSpec.of("minecraft:stone_bricks");
    private static final BlockStateSpec PLANKS = BlockStateSpec.of("minecraft:oak_planks");
    private static final BlockStateSpec STAIR = BlockStateSpec.of("minecraft:oak_stairs");
    private static final BlockStateSpec GLASS = BlockStateSpec.of("minecraft:glass_pane");
    private static final BlockStateSpec DOOR = BlockStateSpec.of("minecraft:oak_door");
    private static final BlockStateSpec TORCH = BlockStateSpec.of("minecraft:torch");
    private static final BlockStateSpec COBBLESTONE = BlockStateSpec.of("minecraft:cobblestone");

    @Test
    void blockStateSpecAndBoundingBoxAreImmutableAndCanonical() {
        BlockStateSpec stair = BlockStateSpec.of(
            "minecraft:oak_stairs",
            Map.of("half", "bottom", "facing", "north")
        );
        assertEquals("minecraft:oak_stairs[facing=north,half=bottom]", stair.toCanonicalString());
        assertThrows(UnsupportedOperationException.class, () -> stair.properties().put("waterlogged", "true"));

        assertEquals("minecraft:torch", BlockStateSpec.of("minecraft:wall_torch").baseItemId());
        assertEquals("minecraft:soul_torch", BlockStateSpec.of("minecraft:soul_wall_torch").baseItemId());
        assertTrue(BlockStateSpec.of("minecraft:air").isAir());
        assertTrue(BlockStateSpec.of("minecraft:water").isFluid());
        assertTrue(BlockStateSpec.of("minecraft:sand").isGravityBlock());
        assertTrue(BlockStateSpec.of("minecraft:gravel").isGravityBlock());
        assertTrue(BlockStateSpec.of("minecraft:white_concrete_powder").isGravityBlock());
        assertTrue(BlockStateSpec.of("minecraft:anvil").isGravityBlock());
        assertTrue(BlockStateSpec.of("minecraft:wall_torch").isAttachmentBlock());
        assertTrue(BlockStateSpec.of("minecraft:oak_door", Map.of("half", "upper")).isSecondaryHalf());
        assertEquals(
            new BlockPos3i(0, 1, 0),
            BlockStateSpec.of("minecraft:oak_door", Map.of("half", "lower")).secondaryHalfOffset().orElseThrow()
        );
        assertEquals(
            new BlockPos3i(0, 0, -1),
            BlockStateSpec.of("minecraft:red_bed", Map.of("part", "foot", "facing", "north")).secondaryHalfOffset().orElseThrow()
        );
        assertEquals(
            new BlockPos3i(0, 1, 0),
            BlockStateSpec.of("minecraft:tall_grass", Map.of("half", "lower")).secondaryHalfOffset().orElseThrow()
        );

        BoundingBox3i box = new BoundingBox3i(new BlockPos3i(0, 0, 0), new BlockPos3i(2, 3, 4));
        assertEquals(3, box.sizeX());
        assertEquals(4, box.sizeY());
        assertEquals(5, box.sizeZ());
        assertEquals(60L, box.volume());
        assertTrue(box.contains(new BlockPos3i(1, 2, 3)));
        assertFalse(box.contains(new BlockPos3i(3, 0, 0)));
        assertThrows(
            IllegalArgumentException.class,
            () -> new BoundingBox3i(new BlockPos3i(2, 0, 0), new BlockPos3i(1, 0, 0))
        );
    }

    @Test
    void allEighteenGeometryOpsCompileDeterministically() {
        Blueprint box = BlueprintCompiler.compile("b1", "Box", List.of(
            new GeometryOp.Box(new BlockPos3i(0, 0, 0), new BlockPos3i(2, 1, 2), STONE)
        ));
        assertEquals(18, box.blocks().size());
        assertEquals(new BoundingBox3i(new BlockPos3i(0, 0, 0), new BlockPos3i(2, 1, 2)), box.bounds());

        Blueprint hollow = BlueprintCompiler.compile("b2", "HollowBox", List.of(
            new GeometryOp.HollowBox(new BlockPos3i(0, 0, 0), new BlockPos3i(4, 3, 4), BRICK, 1)
        ));
        assertFalse(hollow.blocks().containsKey(new BlockPos3i(2, 1, 2)));
        assertTrue(hollow.blocks().containsKey(new BlockPos3i(0, 1, 0)));

        Blueprint cyl = BlueprintCompiler.compile("b3", "Cylinder", List.of(
            new GeometryOp.Cylinder(new BlockPos3i(0, 0, 0), 2, 3, STONE, true)
        ));
        assertFalse(cyl.blocks().containsKey(new BlockPos3i(0, 1, 0)));
        assertTrue(cyl.blocks().containsKey(new BlockPos3i(2, 2, 0)));

        Blueprint cone = BlueprintCompiler.compile("b4", "Cone", List.of(
            new GeometryOp.Cone(new BlockPos3i(0, 0, 0), 2, 3, BRICK, false)
        ));
        assertTrue(cone.blocks().containsKey(new BlockPos3i(0, 2, 0)));
        assertTrue(cone.blocks().containsKey(new BlockPos3i(2, 0, 0)));

        Blueprint dome = BlueprintCompiler.compile("b5", "Dome", List.of(
            new GeometryOp.Dome(new BlockPos3i(0, 0, 0), 3, STONE, true)
        ));
        assertTrue(dome.blocks().containsKey(new BlockPos3i(0, 3, 0)));
        assertFalse(dome.blocks().containsKey(new BlockPos3i(0, 1, 0)));

        Blueprint arch = BlueprintCompiler.compile("b6", "Arch", List.of(
            new GeometryOp.Arch(new BlockPos3i(0, 0, 0), Facing.NORTH, 5, 4, 2, BRICK)
        ));
        assertFalse(arch.blocks().containsKey(new BlockPos3i(0, 0, 0)));
        assertTrue(arch.blocks().containsKey(new BlockPos3i(2, 0, 0)));
        assertTrue(arch.blocks().containsKey(new BlockPos3i(0, 3, 0)));

        Blueprint roof = BlueprintCompiler.compile("b7", "Roof", List.of(
            new GeometryOp.PitchedRoof(new BlockPos3i(0, 0, 0), new BlockPos3i(4, 2, 3), Facing.NORTH, STAIR, PLANKS)
        ));
        assertEquals("east", roof.blocks().get(new BlockPos3i(0, 0, 0)).properties().get("facing"));
        assertEquals("west", roof.blocks().get(new BlockPos3i(4, 0, 0)).properties().get("facing"));
        assertEquals(PLANKS, roof.blocks().get(new BlockPos3i(2, 2, 0)));

        Blueprint stairs = BlueprintCompiler.compile("b8", "Stairs", List.of(
            new GeometryOp.Staircase(new BlockPos3i(0, 0, 0), Facing.EAST, 2, 3, STAIR, COBBLESTONE)
        ));
        assertEquals("minecraft:oak_stairs", stairs.blocks().get(new BlockPos3i(2, 2, 0)).blockId());
        assertEquals(COBBLESTONE, stairs.blocks().get(new BlockPos3i(2, 0, 0)));

        Blueprint spiral = BlueprintCompiler.compile("b9", "Spiral", List.of(
            new GeometryOp.SpiralStair(new BlockPos3i(0, 0, 0), 1, 5, STAIR, STONE)
        ));
        assertEquals(STONE, spiral.blocks().get(new BlockPos3i(0, 4, 0)));
        assertTrue(spiral.blocks().size() > 5);

        Blueprint wall = BlueprintCompiler.compile("b10", "Wall", List.of(
            new GeometryOp.BattlementWall(new BlockPos3i(0, 0, 0), new BlockPos3i(6, 0, 0), 3, BRICK, STONE)
        ));
        assertEquals(STONE, wall.blocks().get(new BlockPos3i(0, 3, 0)));
        assertFalse(wall.blocks().containsKey(new BlockPos3i(1, 3, 0)));

        Blueprint window = BlueprintCompiler.compile("b11", "Window", List.of(
            new GeometryOp.Box(new BlockPos3i(0, 0, 0), new BlockPos3i(4, 3, 0), BRICK),
            new GeometryOp.WindowCutout(new BlockPos3i(1, 1, 0), new BlockPos3i(3, 2, 0), GLASS)
        ));
        assertEquals(GLASS, window.blocks().get(new BlockPos3i(2, 1, 0)));
        assertEquals(BRICK, window.blocks().get(new BlockPos3i(0, 1, 0)));

        Blueprint doorway = BlueprintCompiler.compile("b12", "Doorway", List.of(
            new GeometryOp.Box(new BlockPos3i(0, 0, 0), new BlockPos3i(4, 3, 0), BRICK),
            new GeometryOp.Doorway(new BlockPos3i(2, 0, 0), Facing.NORTH, DOOR, STONE)
        ));
        assertEquals("lower", doorway.blocks().get(new BlockPos3i(2, 0, 0)).properties().get("half"));
        assertEquals("upper", doorway.blocks().get(new BlockPos3i(2, 1, 0)).properties().get("half"));
        assertEquals(STONE, doorway.blocks().get(new BlockPos3i(2, 2, 0)));

        Blueprint floor = BlueprintCompiler.compile("b13", "Floor", List.of(
            new GeometryOp.InteriorFloor(new BlockPos3i(1, 0, 1), new BlockPos3i(3, 0, 3), PLANKS)
        ));
        assertEquals(9, floor.blocks().size());

        Blueprint torches = BlueprintCompiler.compile("b14", "Torches", List.of(
            new GeometryOp.TorchGrid(new BlockPos3i(0, 0, 0), new BlockPos3i(4, 0, 4), 2, TORCH)
        ));
        assertEquals(9, torches.blocks().size());

        Blueprint grade = BlueprintCompiler.compile("b15", "Grade", List.of(
            new GeometryOp.GradeTerrain(new BlockPos3i(0, 0, 0), new BlockPos3i(2, 1, 2), COBBLESTONE, STONE)
        ));
        assertEquals(COBBLESTONE, grade.blocks().get(new BlockPos3i(1, 0, 1)));
        assertEquals(STONE, grade.blocks().get(new BlockPos3i(1, 1, 1)));

        Blueprint mirrored = BlueprintCompiler.compile("b16", "Mirror", List.of(
            new GeometryOp.Mirror(
                new BlockPos3i(0, 0, 0),
                "x",
                List.of(new GeometryOp.Box(
                    new BlockPos3i(1, 0, 0),
                    new BlockPos3i(1, 0, 0),
                    BlockStateSpec.of("minecraft:oak_stairs", Map.of("facing", "east", "half", "bottom"))
                ))
            )
        ));
        assertEquals(2, mirrored.blocks().size());
        assertEquals("west", mirrored.blocks().get(new BlockPos3i(-1, 0, 0)).properties().get("facing"));

        Blueprint repeated = BlueprintCompiler.compile("b17", "Repeat", List.of(
            new GeometryOp.RepeatPattern(
                new BlockPos3i(2, 0, 0),
                3,
                List.of(new GeometryOp.Box(new BlockPos3i(0, 0, 0), new BlockPos3i(0, 0, 0), STONE))
            )
        ));
        assertEquals(3, repeated.blocks().size());
        assertTrue(repeated.blocks().containsKey(new BlockPos3i(4, 0, 0)));

        Blueprint swapped = BlueprintCompiler.compile("b18", "Swap", List.of(
            new GeometryOp.PaletteSwap(
                Map.of("minecraft:stone", "minecraft:deepslate_bricks"),
                List.of(new GeometryOp.Box(new BlockPos3i(0, 0, 0), new BlockPos3i(1, 0, 0), STONE))
            )
        ));
        assertEquals("minecraft:deepslate_bricks", swapped.blocks().get(new BlockPos3i(0, 0, 0)).blockId());
        assertEquals(swapped, BlueprintCompiler.compile("b18", "Swap", List.of(
            new GeometryOp.PaletteSwap(
                Map.of("minecraft:stone", "minecraft:deepslate_bricks"),
                List.of(new GeometryOp.Box(new BlockPos3i(0, 0, 0), new BlockPos3i(1, 0, 0), STONE))
            )
        )));
    }

    @Test
    void castleMacroProducesEnclosedFortressWithKeyFeatures() {
        CastleSpec spec = new CastleSpec("medieval", 17, 17, 5, 4, 2, Map.of());
        Blueprint castle = CastleMacro.generate(spec);

        assertTrue(castle.bounds().sizeX() >= 17);
        assertTrue(castle.bounds().sizeZ() >= 17);
        assertTrue(castle.blocks().values().stream().anyMatch(BlockStateSpec::isDoor));
        assertTrue(castle.blocks().values().stream().anyMatch(s -> "lower".equals(s.properties().get("half")) && s.isDoor()));
        assertTrue(castle.blocks().values().stream().anyMatch(s -> "upper".equals(s.properties().get("half")) && s.isDoor()));
        assertTrue(castle.blocks().values().stream().anyMatch(s -> s.blockId().endsWith("torch")));
        assertTrue(castle.blocks().values().stream().anyMatch(s -> s.blockId().endsWith("stairs")));
        assertTrue(castle.blocks().values().stream().anyMatch(s -> s.blockId().endsWith("glass_pane")));
        assertTrue(castle.bounds().max().y() > spec.wallHeight() + 2);
        assertFalse(castle.supportAnchors().isEmpty());
        assertEquals(castle, CastleMacro.generate(spec));
    }

    @Test
    void houseMacroProducesCompleteHouseWithDoorAndBed() {
        HouseSpec spec = new HouseSpec(7, 7, 4, 3, Map.of());
        Blueprint house = HouseMacro.generate(spec);

        assertTrue(house.blocks().values().stream().anyMatch(s -> s.isDoor() && "lower".equals(s.properties().get("half"))));
        assertTrue(house.blocks().values().stream().anyMatch(s -> s.isDoor() && "upper".equals(s.properties().get("half"))));
        assertTrue(house.blocks().values().stream().anyMatch(s -> s.isBed() && "foot".equals(s.properties().get("part"))));
        assertTrue(house.blocks().values().stream().anyMatch(s -> s.isBed() && "head".equals(s.properties().get("part"))));
        assertTrue(house.blocks().values().stream().anyMatch(s -> s.blockId().endsWith("glass_pane")));
        assertTrue(house.blocks().values().stream().anyMatch(s -> s.blockId().endsWith("stairs")));
        assertTrue(house.blocks().values().stream().anyMatch(s -> s.blockId().endsWith("torch")));
        assertNotEquals(0, house.supportAnchors().size());
    }
}
