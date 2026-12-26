package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class BlueprintCompiler {
    private BlueprintCompiler() {
    }

    public static Blueprint compile(String id, String name, List<GeometryOp> ops) {
        Objects.requireNonNull(ops, "ops");
        Map<BlockPos3i, BlockStateSpec> canvas = new HashMap<>();
        for (GeometryOp op : ops) {
            applyOp(canvas, Objects.requireNonNull(op, "op"));
        }
        if (canvas.isEmpty()) {
            BlockPos3i origin = new BlockPos3i(0, 0, 0);
            return new Blueprint(id, name, new BoundingBox3i(origin, origin), Map.of(), List.of());
        }
        BoundingBox3i bounds = BoundingBox3i.fromPositions(canvas.keySet());
        int minY = bounds.min().y();
        List<BlockPos3i> anchors = new ArrayList<>();
        for (BlockPos3i pos : canvas.keySet()) {
            if (pos.y() == minY) {
                anchors.add(pos);
            }
        }
        anchors.sort(Blueprint.POS_ORDER);
        return new Blueprint(id, name, bounds, canvas, anchors);
    }

    private static void setBlock(Map<BlockPos3i, BlockStateSpec> canvas, BlockPos3i pos, BlockStateSpec state) {
        if (state.isAir()) {
            canvas.remove(pos);
        } else {
            canvas.put(pos, state);
        }
    }

    private static void applyOp(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp op) {
        switch (op) {
            case GeometryOp.Box box -> applyBox(canvas, box.min(), box.max(), box.material());
            case GeometryOp.HollowBox hollow -> applyHollowBox(canvas, hollow);
            case GeometryOp.Cylinder cylinder -> applyCylinder(canvas, cylinder);
            case GeometryOp.Cone cone -> applyCone(canvas, cone);
            case GeometryOp.Dome dome -> applyDome(canvas, dome);
            case GeometryOp.Arch arch -> applyArch(canvas, arch);
            case GeometryOp.PitchedRoof roof -> applyPitchedRoof(canvas, roof);
            case GeometryOp.Staircase staircase -> applyStaircase(canvas, staircase);
            case GeometryOp.SpiralStair spiral -> applySpiralStair(canvas, spiral);
            case GeometryOp.BattlementWall wall -> applyBattlementWall(canvas, wall);
            case GeometryOp.WindowCutout window -> applyBox(canvas, window.min(), window.max(), window.paneMaterial());
            case GeometryOp.Doorway doorway -> applyDoorway(canvas, doorway);
            case GeometryOp.InteriorFloor floor -> applyBox(canvas, floor.min(), floor.max(), floor.material());
            case GeometryOp.TorchGrid grid -> applyTorchGrid(canvas, grid);
            case GeometryOp.GradeTerrain grade -> applyGradeTerrain(canvas, grade);
            case GeometryOp.Mirror mirror -> applyMirror(canvas, mirror);
            case GeometryOp.RepeatPattern repeat -> applyRepeatPattern(canvas, repeat);
            case GeometryOp.PaletteSwap swap -> applyPaletteSwap(canvas, swap);
        }
    }

    private static void applyBox(
        Map<BlockPos3i, BlockStateSpec> canvas,
        BlockPos3i min,
        BlockPos3i max,
        BlockStateSpec material
    ) {
        new BoundingBox3i(min, max);
        for (int x = min.x(); x <= max.x(); x++) {
            for (int y = min.y(); y <= max.y(); y++) {
                for (int z = min.z(); z <= max.z(); z++) {
                    setBlock(canvas, new BlockPos3i(x, y, z), material);
                }
            }
        }
    }

    private static void applyHollowBox(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.HollowBox op) {
        if (op.thickness() < 1) {
            throw new IllegalArgumentException("thickness must be >= 1");
        }
        new BoundingBox3i(op.min(), op.max());
        int t = op.thickness();
        for (int x = op.min().x(); x <= op.max().x(); x++) {
            for (int y = op.min().y(); y <= op.max().y(); y++) {
                for (int z = op.min().z(); z <= op.max().z(); z++) {
                    boolean shell = x < op.min().x() + t || x > op.max().x() - t
                        || y < op.min().y() + t || y > op.max().y() - t
                        || z < op.min().z() + t || z > op.max().z() - t;
                    if (shell) {
                        setBlock(canvas, new BlockPos3i(x, y, z), op.material());
                    }
                }
            }
        }
    }

    private static boolean inDisk(int dx, int dz, double radius) {
        return dx * dx + dz * dz <= radius * radius + 0.5;
    }

    private static void applyCylinder(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.Cylinder op) {
        if (op.radius() < 0 || op.height() < 1) {
            throw new IllegalArgumentException("Invalid cylinder dimensions");
        }
        int r = op.radius();
        for (int dy = 0; dy < op.height(); dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (!inDisk(dx, dz, r)) {
                        continue;
                    }
                    if (op.hollow()) {
                        boolean edge = !inDisk(dx + 1, dz, r) || !inDisk(dx - 1, dz, r)
                            || !inDisk(dx, dz + 1, r) || !inDisk(dx, dz - 1, r);
                        if (!edge) {
                            continue;
                        }
                    }
                    setBlock(canvas, op.centerBase().add(dx, dy, dz), op.material());
                }
            }
        }
    }

    private static void applyCone(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.Cone op) {
        if (op.radius() < 0 || op.height() < 1) {
            throw new IllegalArgumentException("Invalid cone dimensions");
        }
        for (int dy = 0; dy < op.height(); dy++) {
            double layerRadius = op.height() == 1
                ? op.radius()
                : (double) op.radius() * (op.height() - 1 - dy) / (op.height() - 1);
            int bound = (int) Math.ceil(layerRadius);
            for (int dx = -bound; dx <= bound; dx++) {
                for (int dz = -bound; dz <= bound; dz++) {
                    if (!inDisk(dx, dz, layerRadius)) {
                        continue;
                    }
                    if (op.hollow() && dy < op.height() - 1) {
                        boolean edge = !inDisk(dx + 1, dz, layerRadius) || !inDisk(dx - 1, dz, layerRadius)
                            || !inDisk(dx, dz + 1, layerRadius) || !inDisk(dx, dz - 1, layerRadius);
                        if (!edge) {
                            continue;
                        }
                    }
                    setBlock(canvas, op.centerBase().add(dx, dy, dz), op.material());
                }
            }
        }
    }

    private static void applyDome(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.Dome op) {
        if (op.radius() < 0) {
            throw new IllegalArgumentException("radius must be >= 0");
        }
        int r = op.radius();
        double outer = r * r + 0.5;
        double inner = Math.max(0, r - 1) * Math.max(0, r - 1);
        for (int dy = 0; dy <= r; dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    double d2 = dx * dx + dy * dy + dz * dz;
                    if (d2 > outer) {
                        continue;
                    }
                    if (op.hollow() && r > 0 && d2 <= inner) {
                        continue;
                    }
                    setBlock(canvas, op.center().add(dx, dy, dz), op.material());
                }
            }
        }
    }

    private static void applyArch(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.Arch op) {
        if (op.span() < 3 || op.height() < 2 || op.depth() < 1) {
            throw new IllegalArgumentException("Invalid arch dimensions");
        }
        Facing right = op.facing().rotateRight();
        int halfSpan = op.span() / 2;
        int springY = Math.max(0, op.height() - halfSpan);
        double rx = Math.max(1.0, halfSpan - 0.5);
        double ry = Math.max(1.0, op.height() - 1 - springY);
        for (int d = 0; d < op.depth(); d++) {
            for (int s = -halfSpan; s <= halfSpan; s++) {
                for (int y = 0; y < op.height(); y++) {
                    boolean fill = Math.abs(s) == halfSpan || y == op.height() - 1;
                    if (!fill && y >= springY) {
                        double nx = s / rx;
                        double ny = (y - springY) / ry;
                        fill = nx * nx + ny * ny >= 1.0;
                    }
                    if (fill) {
                        BlockPos3i pos = op.centerBase().add(
                            right.dx() * s + op.facing().dx() * d,
                            y,
                            right.dz() * s + op.facing().dz() * d
                        );
                        setBlock(canvas, pos, op.material());
                    }
                }
            }
        }
    }

    private static void applyPitchedRoof(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.PitchedRoof op) {
        new BoundingBox3i(op.min(), op.max());
        boolean alongZ = op.ridgeAxis() == Facing.NORTH || op.ridgeAxis() == Facing.SOUTH;
        int maxLayer = op.max().y() - op.min().y();
        if (alongZ) {
            for (int x = op.min().x(); x <= op.max().x(); x++) {
                int distLeft = x - op.min().x();
                int distRight = op.max().x() - x;
                int layer = Math.min(Math.min(distLeft, distRight), maxLayer);
                BlockStateSpec top = distLeft < distRight
                    ? op.stairMaterial().withProperty("facing", "east").withProperty("half", "bottom")
                    : distRight < distLeft
                        ? op.stairMaterial().withProperty("facing", "west").withProperty("half", "bottom")
                        : op.fillMaterial();
                for (int z = op.min().z(); z <= op.max().z(); z++) {
                    for (int y = op.min().y(); y < op.min().y() + layer; y++) {
                        setBlock(canvas, new BlockPos3i(x, y, z), op.fillMaterial());
                    }
                    setBlock(canvas, new BlockPos3i(x, op.min().y() + layer, z), top);
                }
            }
        } else {
            for (int z = op.min().z(); z <= op.max().z(); z++) {
                int distNorth = z - op.min().z();
                int distSouth = op.max().z() - z;
                int layer = Math.min(Math.min(distNorth, distSouth), maxLayer);
                BlockStateSpec top = distNorth < distSouth
                    ? op.stairMaterial().withProperty("facing", "south").withProperty("half", "bottom")
                    : distSouth < distNorth
                        ? op.stairMaterial().withProperty("facing", "north").withProperty("half", "bottom")
                        : op.fillMaterial();
                for (int x = op.min().x(); x <= op.max().x(); x++) {
                    for (int y = op.min().y(); y < op.min().y() + layer; y++) {
                        setBlock(canvas, new BlockPos3i(x, y, z), op.fillMaterial());
                    }
                    setBlock(canvas, new BlockPos3i(x, op.min().y() + layer, z), top);
                }
            }
        }
    }

    private static void applyStaircase(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.Staircase op) {
        if (op.width() < 1 || op.steps() < 1) {
            throw new IllegalArgumentException("Invalid staircase dimensions");
        }
        Facing right = op.direction().rotateRight();
        String facingName = op.direction().name().toLowerCase(Locale.ROOT);
        BlockStateSpec stair = op.stairMaterial().withProperty("facing", facingName).withProperty("half", "bottom");
        for (int s = 0; s < op.steps(); s++) {
            for (int w = 0; w < op.width(); w++) {
                int x = op.start().x() + op.direction().dx() * s + right.dx() * w;
                int z = op.start().z() + op.direction().dz() * s + right.dz() * w;
                int topY = op.start().y() + s;
                if (!op.supportMaterial().isAir()) {
                    for (int y = op.start().y(); y < topY; y++) {
                        setBlock(canvas, new BlockPos3i(x, y, z), op.supportMaterial());
                    }
                }
                setBlock(canvas, new BlockPos3i(x, topY, z), stair);
            }
        }
    }

    private static void applySpiralStair(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.SpiralStair op) {
        if (op.radius() < 1 || op.height() < 1) {
            throw new IllegalArgumentException("Invalid spiral stair dimensions");
        }
        Facing[] dirs = {Facing.NORTH, Facing.EAST, Facing.SOUTH, Facing.WEST};
        for (int y = 0; y < op.height(); y++) {
            setBlock(canvas, op.centerBase().add(0, y, 0), op.pillarMaterial());
            Facing radial = dirs[y % dirs.length];
            Facing travel = radial.rotateRight();
            BlockStateSpec step = op.stepMaterial()
                .withProperty("facing", travel.name().toLowerCase(Locale.ROOT))
                .withProperty("half", "bottom");
            for (int dist = 1; dist <= op.radius(); dist++) {
                setBlock(canvas, op.centerBase().add(radial.dx() * dist, y, radial.dz() * dist), step);
            }
        }
    }

    private static void applyBattlementWall(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.BattlementWall op) {
        if (op.height() < 1) {
            throw new IllegalArgumentException("height must be >= 1");
        }
        int x0 = op.start().x();
        int z0 = op.start().z();
        int x1 = op.end().x();
        int z1 = op.end().z();
        int baseY = op.start().y();
        int dx = Math.abs(x1 - x0);
        int dz = Math.abs(z1 - z0);
        int sx = x0 < x1 ? 1 : -1;
        int sz = z0 < z1 ? 1 : -1;
        int err = dx - dz;
        int x = x0;
        int z = z0;
        int idx = 0;
        while (true) {
            for (int y = 0; y < op.height(); y++) {
                setBlock(canvas, new BlockPos3i(x, baseY + y, z), op.wallMaterial());
            }
            if (idx % 2 == 0 && !op.merlonMaterial().isAir()) {
                setBlock(canvas, new BlockPos3i(x, baseY + op.height(), z), op.merlonMaterial());
            }
            if (x == x1 && z == z1) {
                break;
            }
            int e2 = 2 * err;
            if (e2 > -dz) {
                err -= dz;
                x += sx;
            }
            if (e2 < dx) {
                err += dx;
                z += sz;
            }
            idx++;
        }
    }

    private static void applyDoorway(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.Doorway op) {
        Facing right = op.facing().rotateRight();
        if (!op.frameMaterial().isAir()) {
            for (int y = 0; y <= 2; y++) {
                setBlock(canvas, op.pos().add(right.dx(), y, right.dz()), op.frameMaterial());
                setBlock(canvas, op.pos().add(-right.dx(), y, -right.dz()), op.frameMaterial());
            }
            setBlock(canvas, op.pos().add(0, 2, 0), op.frameMaterial());
        }
        canvas.remove(op.pos());
        canvas.remove(op.pos().add(0, 1, 0));
        if (op.doorMaterial().isDoor()) {
            String facingName = op.facing().name().toLowerCase(Locale.ROOT);
            BlockStateSpec lower = op.doorMaterial()
                .withProperty("facing", facingName)
                .withProperty("half", "lower");
            BlockStateSpec upper = op.doorMaterial()
                .withProperty("facing", facingName)
                .withProperty("half", "upper");
            setBlock(canvas, op.pos(), lower);
            setBlock(canvas, op.pos().add(0, 1, 0), upper);
        } else if (!op.doorMaterial().isAir()) {
            setBlock(canvas, op.pos(), op.doorMaterial());
            setBlock(canvas, op.pos().add(0, 1, 0), op.doorMaterial());
        }
    }

    private static void applyTorchGrid(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.TorchGrid op) {
        if (op.spacing() < 1) {
            throw new IllegalArgumentException("spacing must be >= 1");
        }
        new BoundingBox3i(op.min(), op.max());
        for (int x = op.min().x(); x <= op.max().x(); x += op.spacing()) {
            for (int y = op.min().y(); y <= op.max().y(); y += op.spacing()) {
                for (int z = op.min().z(); z <= op.max().z(); z += op.spacing()) {
                    setBlock(canvas, new BlockPos3i(x, y, z), op.torchMaterial());
                }
            }
        }
    }

    private static void applyGradeTerrain(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.GradeTerrain op) {
        new BoundingBox3i(op.min(), op.max());
        for (int x = op.min().x(); x <= op.max().x(); x++) {
            for (int y = op.min().y(); y <= op.max().y(); y++) {
                BlockStateSpec mat = y == op.max().y() ? op.topMaterial() : op.fillMaterial();
                for (int z = op.min().z(); z <= op.max().z(); z++) {
                    setBlock(canvas, new BlockPos3i(x, y, z), mat);
                }
            }
        }
    }

    private static void applyMirror(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.Mirror op) {
        String axis = op.axis().toLowerCase(Locale.ROOT);
        if (!axis.equals("x") && !axis.equals("z")) {
            throw new IllegalArgumentException("Mirror axis must be 'x' or 'z': " + op.axis());
        }
        Map<BlockPos3i, BlockStateSpec> sub = new HashMap<>();
        for (GeometryOp child : op.ops()) {
            applyOp(sub, child);
        }
        for (Map.Entry<BlockPos3i, BlockStateSpec> entry : sub.entrySet()) {
            BlockPos3i p = entry.getKey();
            BlockStateSpec s = entry.getValue();
            setBlock(canvas, p, s);
            BlockPos3i mirroredPos = axis.equals("x")
                ? new BlockPos3i(2 * op.pivot().x() - p.x(), p.y(), p.z())
                : new BlockPos3i(p.x(), p.y(), 2 * op.pivot().z() - p.z());
            setBlock(canvas, mirroredPos, mirrorState(s, axis));
        }
    }

    private static BlockStateSpec mirrorState(BlockStateSpec state, String axis) {
        BlockStateSpec result = state;
        String facing = result.properties().get("facing");
        if (facing != null) {
            String flipped = axis.equals("x")
                ? switch (facing.toLowerCase(Locale.ROOT)) {
                    case "east" -> "west";
                    case "west" -> "east";
                    default -> facing;
                }
                : switch (facing.toLowerCase(Locale.ROOT)) {
                    case "north" -> "south";
                    case "south" -> "north";
                    default -> facing;
                };
            result = result.withProperty("facing", flipped);
        }
        String hinge = result.properties().get("hinge");
        if (hinge != null) {
            String flipped = switch (hinge.toLowerCase(Locale.ROOT)) {
                case "left" -> "right";
                case "right" -> "left";
                default -> hinge;
            };
            result = result.withProperty("hinge", flipped);
        }
        return result;
    }

    private static void applyRepeatPattern(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.RepeatPattern op) {
        if (op.count() < 1) {
            throw new IllegalArgumentException("count must be >= 1");
        }
        Map<BlockPos3i, BlockStateSpec> sub = new HashMap<>();
        for (GeometryOp child : op.ops()) {
            applyOp(sub, child);
        }
        for (int i = 0; i < op.count(); i++) {
            int dx = op.step().x() * i;
            int dy = op.step().y() * i;
            int dz = op.step().z() * i;
            for (Map.Entry<BlockPos3i, BlockStateSpec> entry : sub.entrySet()) {
                setBlock(canvas, entry.getKey().add(dx, dy, dz), entry.getValue());
            }
        }
    }

    private static void applyPaletteSwap(Map<BlockPos3i, BlockStateSpec> canvas, GeometryOp.PaletteSwap op) {
        Map<BlockPos3i, BlockStateSpec> sub = new HashMap<>();
        for (GeometryOp child : op.ops()) {
            applyOp(sub, child);
        }
        for (Map.Entry<BlockPos3i, BlockStateSpec> entry : sub.entrySet()) {
            BlockStateSpec state = entry.getValue();
            String replacement = op.replacements().get(state.blockId());
            setBlock(canvas, entry.getKey(), replacement != null ? state.withBlockId(replacement) : state);
        }
    }
}
