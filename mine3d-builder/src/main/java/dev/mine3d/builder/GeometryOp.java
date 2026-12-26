package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;

import java.util.List;
import java.util.Map;

public sealed interface GeometryOp permits
    GeometryOp.Box,
    GeometryOp.HollowBox,
    GeometryOp.Cylinder,
    GeometryOp.Cone,
    GeometryOp.Dome,
    GeometryOp.Arch,
    GeometryOp.PitchedRoof,
    GeometryOp.Staircase,
    GeometryOp.SpiralStair,
    GeometryOp.BattlementWall,
    GeometryOp.WindowCutout,
    GeometryOp.Doorway,
    GeometryOp.InteriorFloor,
    GeometryOp.TorchGrid,
    GeometryOp.GradeTerrain,
    GeometryOp.Mirror,
    GeometryOp.RepeatPattern,
    GeometryOp.PaletteSwap {

    record Box(BlockPos3i min, BlockPos3i max, BlockStateSpec material) implements GeometryOp {
    }

    record HollowBox(BlockPos3i min, BlockPos3i max, BlockStateSpec material, int thickness) implements GeometryOp {
    }

    record Cylinder(BlockPos3i centerBase, int radius, int height, BlockStateSpec material, boolean hollow) implements GeometryOp {
    }

    record Cone(BlockPos3i centerBase, int radius, int height, BlockStateSpec material, boolean hollow) implements GeometryOp {
    }

    record Dome(BlockPos3i center, int radius, BlockStateSpec material, boolean hollow) implements GeometryOp {
    }

    record Arch(BlockPos3i centerBase, Facing facing, int span, int height, int depth, BlockStateSpec material) implements GeometryOp {
    }

    record PitchedRoof(
        BlockPos3i min,
        BlockPos3i max,
        Facing ridgeAxis,
        BlockStateSpec stairMaterial,
        BlockStateSpec fillMaterial
    ) implements GeometryOp {
    }

    record Staircase(
        BlockPos3i start,
        Facing direction,
        int width,
        int steps,
        BlockStateSpec stairMaterial,
        BlockStateSpec supportMaterial
    ) implements GeometryOp {
    }

    record SpiralStair(
        BlockPos3i centerBase,
        int radius,
        int height,
        BlockStateSpec stepMaterial,
        BlockStateSpec pillarMaterial
    ) implements GeometryOp {
    }

    record BattlementWall(
        BlockPos3i start,
        BlockPos3i end,
        int height,
        BlockStateSpec wallMaterial,
        BlockStateSpec merlonMaterial
    ) implements GeometryOp {
    }

    record WindowCutout(BlockPos3i min, BlockPos3i max, BlockStateSpec paneMaterial) implements GeometryOp {
    }

    record Doorway(
        BlockPos3i pos,
        Facing facing,
        BlockStateSpec doorMaterial,
        BlockStateSpec frameMaterial
    ) implements GeometryOp {
    }

    record InteriorFloor(BlockPos3i min, BlockPos3i max, BlockStateSpec material) implements GeometryOp {
    }

    record TorchGrid(BlockPos3i min, BlockPos3i max, int spacing, BlockStateSpec torchMaterial) implements GeometryOp {
    }

    record GradeTerrain(
        BlockPos3i min,
        BlockPos3i max,
        BlockStateSpec fillMaterial,
        BlockStateSpec topMaterial
    ) implements GeometryOp {
    }

    record Mirror(BlockPos3i pivot, String axis, List<GeometryOp> ops) implements GeometryOp {
        public Mirror {
            ops = List.copyOf(ops);
        }
    }

    record RepeatPattern(BlockPos3i step, int count, List<GeometryOp> ops) implements GeometryOp {
        public RepeatPattern {
            ops = List.copyOf(ops);
        }
    }

    record PaletteSwap(Map<String, String> replacements, List<GeometryOp> ops) implements GeometryOp {
        public PaletteSwap {
            replacements = Map.copyOf(replacements);
            ops = List.copyOf(ops);
        }
    }
}
