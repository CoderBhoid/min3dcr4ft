package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class CastleMacro {
    private CastleMacro() {
    }

    public static Blueprint generate(CastleSpec spec) {
        Objects.requireNonNull(spec, "spec");
        if (spec.style() == null || spec.style().isBlank()) {
            throw new IllegalArgumentException("style must not be blank");
        }
        if (spec.width() < 11 || spec.depth() < 11) {
            throw new IllegalArgumentException("Castle footprint must be at least 11x11");
        }
        if (spec.wallHeight() < 4) {
            throw new IllegalArgumentException("wallHeight must be >= 4");
        }
        if (spec.towerCount() < 0 || spec.keepFloors() < 1) {
            throw new IllegalArgumentException("Invalid towerCount or keepFloors");
        }

        Map<String, String> pal = spec.palette();
        BlockStateSpec foundation = BlockStateSpec.of(pal.getOrDefault("foundation", "minecraft:cobblestone"));
        BlockStateSpec wall = BlockStateSpec.of(pal.getOrDefault("wall", "minecraft:stone_bricks"));
        BlockStateSpec trim = BlockStateSpec.of(pal.getOrDefault("trim", "minecraft:polished_andesite"));
        BlockStateSpec roof = BlockStateSpec.of(pal.getOrDefault("roof", "minecraft:dark_oak_planks"));
        BlockStateSpec floor = BlockStateSpec.of(pal.getOrDefault("floor", "minecraft:oak_planks"));
        BlockStateSpec stair = BlockStateSpec.of(pal.getOrDefault("stair", "minecraft:oak_stairs"));
        BlockStateSpec door = BlockStateSpec.of(pal.getOrDefault("door", "minecraft:oak_door"));
        BlockStateSpec window = BlockStateSpec.of(pal.getOrDefault("window", "minecraft:glass_pane"));
        BlockStateSpec torch = BlockStateSpec.of(pal.getOrDefault("torch", "minecraft:torch"));

        int w = spec.width();
        int d = spec.depth();
        int wh = spec.wallHeight();
        List<GeometryOp> ops = new ArrayList<>();

        ops.add(new GeometryOp.GradeTerrain(new BlockPos3i(0, 0, 0), new BlockPos3i(w - 1, 0, d - 1), foundation, wall));

        ops.add(new GeometryOp.BattlementWall(new BlockPos3i(0, 1, 0), new BlockPos3i(w - 1, 1, 0), wh, wall, trim));
        ops.add(new GeometryOp.BattlementWall(new BlockPos3i(0, 1, d - 1), new BlockPos3i(w - 1, 1, d - 1), wh, wall, trim));
        ops.add(new GeometryOp.BattlementWall(new BlockPos3i(0, 1, 0), new BlockPos3i(0, 1, d - 1), wh, wall, trim));
        ops.add(new GeometryOp.BattlementWall(new BlockPos3i(w - 1, 1, 0), new BlockPos3i(w - 1, 1, d - 1), wh, wall, trim));

        List<BlockPos3i> towerCenters = List.of(
            new BlockPos3i(2, 1, 2),
            new BlockPos3i(w - 3, 1, 2),
            new BlockPos3i(2, 1, d - 3),
            new BlockPos3i(w - 3, 1, d - 3),
            new BlockPos3i(w / 2, 1, 2),
            new BlockPos3i(2, 1, d / 2),
            new BlockPos3i(w - 3, 1, d / 2)
        );
        int towers = Math.min(spec.towerCount(), towerCenters.size());
        int towerHeight = wh + 2;
        for (int i = 0; i < towers; i++) {
            BlockPos3i center = towerCenters.get(i);
            ops.add(new GeometryOp.Cylinder(center, 2, towerHeight, wall, true));
            ops.add(new GeometryOp.Cylinder(center.add(0, towerHeight, 0), 2, 1, trim, false));
            ops.add(new GeometryOp.Cone(center.add(0, towerHeight + 1, 0), 2, 3, roof, false));
        }

        int gateX = w / 2;
        ops.add(new GeometryOp.Arch(new BlockPos3i(gateX, 1, d - 1), Facing.NORTH, 5, Math.min(4, wh), 1, trim));
        ops.add(new GeometryOp.Doorway(new BlockPos3i(gateX, 1, d - 1), Facing.NORTH, door, trim));

        int keepSizeX = Math.max(5, Math.min(9, w - 10));
        int keepSizeZ = Math.max(5, Math.min(9, d - 10));
        int kx0 = (w - keepSizeX) / 2;
        int kz0 = (d - keepSizeZ) / 2;
        int kx1 = kx0 + keepSizeX - 1;
        int kz1 = kz0 + keepSizeZ - 1;
        int floorHeight = 4;
        int keepTopY = spec.keepFloors() * floorHeight;

        ops.add(new GeometryOp.HollowBox(
            new BlockPos3i(kx0, 1, kz0),
            new BlockPos3i(kx1, keepTopY, kz1),
            wall,
            1
        ));
        ops.add(new GeometryOp.Box(
            new BlockPos3i(kx0 + 1, 1, kz0 + 1),
            new BlockPos3i(kx1 - 1, keepTopY - 1, kz1 - 1),
            BlockStateSpec.of("minecraft:air")
        ));
        for (int f = 1; f < spec.keepFloors(); f++) {
            int fy = f * floorHeight;
            ops.add(new GeometryOp.InteriorFloor(
                new BlockPos3i(kx0 + 1, fy, kz0 + 1),
                new BlockPos3i(kx1 - 1, fy, kz1 - 1),
                floor
            ));
        }
        for (int f = 0; f < spec.keepFloors(); f++) {
            int wy = f * floorHeight + 2;
            int midX = (kx0 + kx1) / 2;
            int midZ = (kz0 + kz1) / 2;
            ops.add(new GeometryOp.WindowCutout(new BlockPos3i(midX, wy, kz0), new BlockPos3i(midX, wy, kz0), window));
            ops.add(new GeometryOp.WindowCutout(new BlockPos3i(kx0, wy, midZ), new BlockPos3i(kx0, wy, midZ), window));
            ops.add(new GeometryOp.WindowCutout(new BlockPos3i(kx1, wy, midZ), new BlockPos3i(kx1, wy, midZ), window));
        }
        ops.add(new GeometryOp.BattlementWall(new BlockPos3i(kx0, keepTopY + 1, kz0), new BlockPos3i(kx1, keepTopY + 1, kz0), 1, wall, trim));
        ops.add(new GeometryOp.BattlementWall(new BlockPos3i(kx0, keepTopY + 1, kz1), new BlockPos3i(kx1, keepTopY + 1, kz1), 1, wall, trim));
        ops.add(new GeometryOp.BattlementWall(new BlockPos3i(kx0, keepTopY + 1, kz0), new BlockPos3i(kx0, keepTopY + 1, kz1), 1, wall, trim));
        ops.add(new GeometryOp.BattlementWall(new BlockPos3i(kx1, keepTopY + 1, kz0), new BlockPos3i(kx1, keepTopY + 1, kz1), 1, wall, trim));

        ops.add(new GeometryOp.Doorway(new BlockPos3i((kx0 + kx1) / 2, 1, kz1), Facing.NORTH, door, trim));
        ops.add(new GeometryOp.SpiralStair(
            new BlockPos3i(kx0 + 2, 1, kz0 + 2),
            1,
            Math.max(1, keepTopY - 1),
            stair,
            trim
        ));
        ops.add(new GeometryOp.TorchGrid(
            new BlockPos3i(kx1 - 1, 1, kz0 + 1),
            new BlockPos3i(kx1 - 1, 1, kz1 - 1),
            Math.max(1, keepSizeZ - 3),
            torch
        ));
        ops.add(new GeometryOp.TorchGrid(
            new BlockPos3i(gateX - 1, 1, d - 2),
            new BlockPos3i(gateX + 1, 1, d - 2),
            2,
            torch
        ));

        String id = "castle-" + spec.style() + "-" + w + "x" + d;
        String name = spec.style() + " Castle (" + w + "x" + d + ")";
        return BlueprintCompiler.compile(id, name, ops);
    }
}
