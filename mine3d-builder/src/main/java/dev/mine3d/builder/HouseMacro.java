package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class HouseMacro {
    private HouseMacro() {
    }

    public static Blueprint generate(HouseSpec spec) {
        Objects.requireNonNull(spec, "spec");
        if (spec.width() < 5 || spec.depth() < 5) {
            throw new IllegalArgumentException("House footprint must be at least 5x5");
        }
        if (spec.wallHeight() < 3) {
            throw new IllegalArgumentException("wallHeight must be >= 3");
        }
        if (spec.roofPitch() < 1) {
            throw new IllegalArgumentException("roofPitch must be >= 1");
        }

        Map<String, String> pal = spec.palette();
        BlockStateSpec foundation = BlockStateSpec.of(pal.getOrDefault("foundation", "minecraft:cobblestone"));
        BlockStateSpec wall = BlockStateSpec.of(pal.getOrDefault("wall", "minecraft:oak_planks"));
        BlockStateSpec corner = BlockStateSpec.of(pal.getOrDefault("corner", "minecraft:oak_log"), Map.of("axis", "y"));
        BlockStateSpec roof = BlockStateSpec.of(pal.getOrDefault("roof", "minecraft:spruce_stairs"));
        BlockStateSpec roofFill = BlockStateSpec.of(pal.getOrDefault("roof_fill", "minecraft:spruce_planks"));
        BlockStateSpec floor = BlockStateSpec.of(pal.getOrDefault("floor", "minecraft:oak_planks"));
        BlockStateSpec door = BlockStateSpec.of(pal.getOrDefault("door", "minecraft:oak_door"));
        BlockStateSpec bed = BlockStateSpec.of(pal.getOrDefault("bed", "minecraft:red_bed"));
        BlockStateSpec window = BlockStateSpec.of(pal.getOrDefault("window", "minecraft:glass_pane"));
        BlockStateSpec torch = BlockStateSpec.of(pal.getOrDefault("torch", "minecraft:torch"));

        int w = spec.width();
        int d = spec.depth();
        int wh = spec.wallHeight();
        List<GeometryOp> ops = new ArrayList<>();

        ops.add(new GeometryOp.GradeTerrain(new BlockPos3i(0, 0, 0), new BlockPos3i(w - 1, 0, d - 1), foundation, floor));
        ops.add(new GeometryOp.HollowBox(new BlockPos3i(0, 1, 0), new BlockPos3i(w - 1, wh, d - 1), wall, 1));
        ops.add(new GeometryOp.Box(
            new BlockPos3i(1, 1, 1),
            new BlockPos3i(w - 2, wh - 1, d - 2),
            BlockStateSpec.of("minecraft:air")
        ));
        ops.add(new GeometryOp.Box(new BlockPos3i(0, 1, 0), new BlockPos3i(0, wh, 0), corner));
        ops.add(new GeometryOp.Box(new BlockPos3i(w - 1, 1, 0), new BlockPos3i(w - 1, wh, 0), corner));
        ops.add(new GeometryOp.Box(new BlockPos3i(0, 1, d - 1), new BlockPos3i(0, wh, d - 1), corner));
        ops.add(new GeometryOp.Box(new BlockPos3i(w - 1, 1, d - 1), new BlockPos3i(w - 1, wh, d - 1), corner));
        ops.add(new GeometryOp.Doorway(new BlockPos3i(w / 2, 1, d - 1), Facing.NORTH, door, wall));
        ops.add(new GeometryOp.WindowCutout(new BlockPos3i(0, 2, d / 2), new BlockPos3i(0, 2, d / 2), window));
        ops.add(new GeometryOp.WindowCutout(new BlockPos3i(w - 1, 2, d / 2), new BlockPos3i(w - 1, 2, d / 2), window));
        ops.add(new GeometryOp.WindowCutout(new BlockPos3i(w / 2, 2, 0), new BlockPos3i(w / 2, 2, 0), window));
        ops.add(new GeometryOp.PitchedRoof(
            new BlockPos3i(0, wh + 1, 0),
            new BlockPos3i(w - 1, wh + spec.roofPitch(), d - 1),
            Facing.NORTH,
            roof,
            roofFill
        ));
        ops.add(new GeometryOp.TorchGrid(
            new BlockPos3i(w - 2, 1, 1),
            new BlockPos3i(w - 2, 1, d - 2),
            Math.max(1, d - 3),
            torch
        ));

        Blueprint base = BlueprintCompiler.compile("house-" + w + "x" + d, "House (" + w + "x" + d + ")", ops);
        Map<BlockPos3i, BlockStateSpec> blocks = new HashMap<>(base.blocks());
        BlockPos3i bedFoot = new BlockPos3i(1, 1, 2);
        BlockPos3i bedHead = new BlockPos3i(1, 1, 1);
        blocks.put(bedFoot, bed.withProperty("part", "foot").withProperty("facing", "north"));
        blocks.put(bedHead, bed.withProperty("part", "head").withProperty("facing", "north"));
        return new Blueprint(base.id(), base.name(), BoundingBox3i.fromPositions(blocks.keySet()), blocks, base.supportAnchors());
    }
}
