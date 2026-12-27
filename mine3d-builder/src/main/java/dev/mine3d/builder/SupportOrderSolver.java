package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

public final class SupportOrderSolver {
    private static final Comparator<BlockPos3i> BOTTOM_UP_ORDER =
        Comparator.comparingInt(BlockPos3i::y)
            .thenComparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::z);

    private static final Comparator<BlockPos3i> TOP_DOWN_ORDER =
        Comparator.comparingInt(BlockPos3i::y).reversed()
            .thenComparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::z);

    public SupportOrderSolver() {
    }

    public SolveResult solve(Blueprint blueprint) {
        Objects.requireNonNull(blueprint, "blueprint");
        TreeMap<BlockPos3i, BlockStateSpec> pending = new TreeMap<>(BOTTOM_UP_ORDER);
        Set<BlockPos3i> blueprintPositions = new HashSet<>();
        Set<BlockPos3i> reservedByPrimary = new HashSet<>();
        List<BlockPos3i> orphanSecondaries = new ArrayList<>();

        for (Map.Entry<BlockPos3i, BlockStateSpec> entry : blueprint.blocks().entrySet()) {
            BlockPos3i pos = entry.getKey();
            BlockStateSpec state = entry.getValue();
            if (state.isAir() || state.isFluid()) {
                continue;
            }
            blueprintPositions.add(pos);
            if (state.isSecondaryHalf()) {
                continue;
            }
            pending.put(pos, state);
            state.secondaryHalfOffset().ifPresent(offset -> reservedByPrimary.add(pos.add(offset.x(), offset.y(), offset.z())));
        }

        for (Map.Entry<BlockPos3i, BlockStateSpec> entry : blueprint.blocks().entrySet()) {
            BlockPos3i pos = entry.getKey();
            BlockStateSpec state = entry.getValue();
            if (state.isSecondaryHalf() && !reservedByPrimary.contains(pos)) {
                orphanSecondaries.add(pos);
            }
        }

        Set<BlockPos3i> externalAnchors = new HashSet<>();
        if (!blueprint.supportAnchors().isEmpty()) {
            externalAnchors.addAll(blueprint.supportAnchors());
        } else {
            int minY = blueprint.bounds().min().y();
            for (BlockPos3i pos : blueprintPositions) {
                if (pos.y() == minY) {
                    externalAnchors.add(pos);
                }
            }
        }

        Set<BlockPos3i> externalGround = new HashSet<>();
        for (BlockPos3i anchor : externalAnchors) {
            externalGround.add(anchor.add(0, -1, 0));
        }
        int groundY = blueprint.bounds().min().y() - 1;

        Set<BlockPos3i> occupied = new HashSet<>();
        Set<BlockPos3i> solid = new HashSet<>(externalGround);
        LinkedHashSet<BlockPos3i> scaffoldPositions = new LinkedHashSet<>();
        List<PlacementStep> steps = new ArrayList<>();
        List<BlockPos3i> unresolvable = new ArrayList<>(orphanSecondaries);

        while (!pending.isEmpty()) {
            BlockPos3i chosenPos = null;
            DirectionalPlacement chosenPlacement = null;
            boolean chosenAttachment = true;

            for (Map.Entry<BlockPos3i, BlockStateSpec> entry : pending.entrySet()) {
                BlockPos3i pos = entry.getKey();
                BlockStateSpec state = entry.getValue();
                if (!secondaryClear(pos, state, occupied)) {
                    continue;
                }
                Optional<DirectionalPlacement> placement = requiresSideOrCeilingFace(state)
                    ? findPlacement(pos, state, solid)
                    : findDirectBottomPlacement(pos, state, solid);
                if (placement.isEmpty()) {
                    continue;
                }
                boolean isAttachment = state.isAttachmentBlock();
                if (chosenPos == null
                    || pos.y() < chosenPos.y()
                    || (pos.y() == chosenPos.y() && chosenAttachment && !isAttachment)) {
                    chosenPos = pos;
                    chosenPlacement = placement.get();
                    chosenAttachment = isAttachment;
                    if (pos.y() == pending.firstKey().y() && !isAttachment) {
                        break;
                    }
                }
            }

            if (chosenPos != null) {
                BlockStateSpec state = pending.remove(chosenPos);
                emitStep(chosenPos, state, chosenPlacement, false, steps, occupied, solid);
                continue;
            }

            boolean scaffolded = false;
            for (Map.Entry<BlockPos3i, BlockStateSpec> entry : pending.entrySet()) {
                BlockPos3i pos = entry.getKey();
                BlockStateSpec state = entry.getValue();
                if (requiresPermanentSupport(state) || !secondaryClear(pos, state, occupied)) {
                    continue;
                }
                Optional<DirectionalPlacement> ideal = preferredScaffoldPlacement(pos, state);
                if (ideal.isEmpty()) {
                    continue;
                }
                DirectionalPlacement dp = ideal.get();
                List<BlockPos3i> column = buildScaffoldColumn(
                    dp.supportPos(),
                    groundY,
                    solid,
                    occupied,
                    blueprintPositions,
                    reservedByPrimary
                );
                if (column == null) {
                    continue;
                }
                for (BlockPos3i sc : column) {
                    scaffoldPositions.add(sc);
                    occupied.add(sc);
                    solid.add(sc);
                }
                pending.remove(pos);
                emitStep(pos, state, dp, true, steps, occupied, solid);
                scaffolded = true;
                break;
            }

            if (!scaffolded) {
                BlockPos3i fallbackPos = null;
                DirectionalPlacement fallbackPlacement = null;
                boolean fallbackAttachment = true;
                for (Map.Entry<BlockPos3i, BlockStateSpec> entry : pending.entrySet()) {
                    BlockPos3i pos = entry.getKey();
                    BlockStateSpec state = entry.getValue();
                    if (requiresPermanentSupport(state) || !secondaryClear(pos, state, occupied)) {
                        continue;
                    }
                    Optional<DirectionalPlacement> placement = findPlacement(pos, state, solid);
                    if (placement.isEmpty()) {
                        continue;
                    }
                    boolean isAttachment = state.isAttachmentBlock();
                    if (fallbackPos == null
                        || pos.y() < fallbackPos.y()
                        || (pos.y() == fallbackPos.y() && fallbackAttachment && !isAttachment)) {
                        fallbackPos = pos;
                        fallbackPlacement = placement.get();
                        fallbackAttachment = isAttachment;
                    }
                }
                if (fallbackPos != null) {
                    BlockStateSpec state = pending.remove(fallbackPos);
                    emitStep(fallbackPos, state, fallbackPlacement, false, steps, occupied, solid);
                    continue;
                }
                unresolvable.addAll(pending.keySet());
                break;
            }
        }

        unresolvable.sort(BOTTOM_UP_ORDER);
        return new SolveResult(steps, new ArrayList<>(scaffoldPositions), unresolvable);
    }

    public List<BlockPos3i> scaffoldTeardownOrder(SolveResult result) {
        Objects.requireNonNull(result, "result");
        Set<BlockPos3i> realBlocks = new HashSet<>();
        for (PlacementStep step : result.steps()) {
            realBlocks.add(step.target());
            realBlocks.addAll(step.reservedPositions());
        }
        LinkedHashSet<BlockPos3i> unique = new LinkedHashSet<>();
        for (BlockPos3i pos : result.scaffoldPositions()) {
            if (!realBlocks.contains(pos)) {
                unique.add(pos);
            }
        }
        List<BlockPos3i> ordered = new ArrayList<>(unique);
        ordered.sort(TOP_DOWN_ORDER);
        return ordered;
    }

    private static boolean requiresPermanentSupport(BlockStateSpec state) {
        return state.isGravityBlock() || state.isAttachmentBlock();
    }

    private static boolean requiresSideOrCeilingFace(BlockStateSpec state) {
        if (state.isWallMounted()) {
            return true;
        }
        if (state.isLantern() && "true".equals(state.properties().get("hanging"))) {
            return true;
        }
        String axis = state.properties().get("axis");
        if ("x".equalsIgnoreCase(axis) || "z".equalsIgnoreCase(axis)) {
            return true;
        }
        String path = state.path();
        if ((path.endsWith("_stairs") || path.endsWith("_trapdoor")) && "top".equals(state.properties().get("half"))) {
            return true;
        }
        return path.endsWith("_slab") && "top".equals(state.properties().get("type"));
    }

    private static Optional<DirectionalPlacement> findDirectBottomPlacement(
        BlockPos3i pos,
        BlockStateSpec state,
        Set<BlockPos3i> solid
    ) {
        BlockPos3i below = pos.add(0, -1, 0);
        if (!solid.contains(below)) {
            return Optional.empty();
        }
        String path = state.path();
        if (state.isDoor() || state.isBed()) {
            float yaw = yawForLooking(state.facingProperty().orElse(Facing.NORTH));
            return Optional.of(new DirectionalPlacement(below, Face.UP, 1.0, yaw, 0.0f));
        }
        if (state.isDoublePlant() || state.isGravityBlock() || state.isFloorAttached()) {
            return Optional.of(new DirectionalPlacement(below, Face.UP, 1.0, 0.0f, 90.0f));
        }
        if (path.endsWith("_stairs") || path.endsWith("_trapdoor")) {
            float yaw = yawForLooking(state.facingProperty().orElse(Facing.NORTH));
            return Optional.of(new DirectionalPlacement(below, Face.UP, 0.25, yaw, 0.0f));
        }
        if (path.endsWith("_slab")) {
            String type = state.properties().getOrDefault("type", "bottom");
            double hitY = "double".equals(type) ? 0.5 : 0.25;
            return Optional.of(new DirectionalPlacement(below, Face.UP, hitY, 0.0f, 0.0f));
        }
        return Optional.of(new DirectionalPlacement(below, Face.UP, 1.0, 0.0f, 90.0f));
    }

    private static boolean secondaryClear(BlockPos3i pos, BlockStateSpec state, Set<BlockPos3i> occupied) {
        Optional<BlockPos3i> offset = state.secondaryHalfOffset();
        if (offset.isEmpty()) {
            return true;
        }
        BlockPos3i secondaryPos = pos.add(offset.get().x(), offset.get().y(), offset.get().z());
        return !occupied.contains(secondaryPos);
    }

    private static void emitStep(
        BlockPos3i pos,
        BlockStateSpec state,
        DirectionalPlacement dp,
        boolean requiresScaffold,
        List<PlacementStep> steps,
        Set<BlockPos3i> occupied,
        Set<BlockPos3i> solid
    ) {
        List<BlockPos3i> reserved = state.secondaryHalfOffset()
            .map(offset -> List.of(pos.add(offset.x(), offset.y(), offset.z())))
            .orElse(List.of());
        steps.add(new PlacementStep(
            pos,
            state,
            dp.supportPos(),
            dp.clickFace(),
            dp.hitY(),
            dp.yaw(),
            dp.pitch(),
            requiresScaffold,
            reserved
        ));
        occupied.add(pos);
        if (!state.isNonSolid()) {
            solid.add(pos);
        }
        if (!reserved.isEmpty()) {
            BlockPos3i sec = reserved.getFirst();
            occupied.add(sec);
            if (!state.secondaryHalfState().isNonSolid()) {
                solid.add(sec);
            }
        }
    }

    private static List<BlockPos3i> buildScaffoldColumn(
        BlockPos3i top,
        int groundY,
        Set<BlockPos3i> solid,
        Set<BlockPos3i> occupied,
        Set<BlockPos3i> blueprintPositions,
        Set<BlockPos3i> reservedByPrimary
    ) {
        if (solid.contains(top)) {
            return List.of();
        }
        List<BlockPos3i> column = new ArrayList<>();
        BlockPos3i cursor = top;
        while (!solid.contains(cursor)) {
            if (cursor.y() < groundY) {
                return null;
            }
            if (cursor.y() == groundY) {
                solid.add(cursor);
                break;
            }
            if (blueprintPositions.contains(cursor)
                || reservedByPrimary.contains(cursor)
                || occupied.contains(cursor)) {
                return null;
            }
            column.add(cursor);
            cursor = cursor.add(0, -1, 0);
        }
        column.sort(BOTTOM_UP_ORDER);
        return column;
    }

    private static Optional<DirectionalPlacement> findPlacement(
        BlockPos3i pos,
        BlockStateSpec state,
        Set<BlockPos3i> solid
    ) {
        String path = state.path();
        if (state.isDoor() || state.isBed()) {
            BlockPos3i below = pos.add(0, -1, 0);
            if (!solid.contains(below)) {
                return Optional.empty();
            }
            float yaw = yawForLooking(state.facingProperty().orElse(Facing.NORTH));
            return Optional.of(new DirectionalPlacement(below, Face.UP, 1.0, yaw, 0.0f));
        }
        if (state.isDoublePlant() || state.isGravityBlock()) {
            BlockPos3i below = pos.add(0, -1, 0);
            if (!solid.contains(below)) {
                return Optional.empty();
            }
            return Optional.of(new DirectionalPlacement(below, Face.UP, 1.0, 0.0f, 90.0f));
        }
        if (state.isWallMounted()) {
            Facing facing = state.facingProperty().orElse(Facing.NORTH);
            BlockPos3i behind = pos.add(-facing.dx(), 0, -facing.dz());
            if (!solid.contains(behind)) {
                return Optional.empty();
            }
            return Optional.of(new DirectionalPlacement(behind, Face.fromFacing(facing), 0.5, yawForLooking(facing.opposite()), 0.0f));
        }
        if (state.isLantern() && "true".equals(state.properties().get("hanging"))) {
            BlockPos3i above = pos.add(0, 1, 0);
            if (!solid.contains(above)) {
                return Optional.empty();
            }
            return Optional.of(new DirectionalPlacement(above, Face.DOWN, 0.0, 0.0f, -90.0f));
        }
        if (state.isFloorAttached()) {
            BlockPos3i below = pos.add(0, -1, 0);
            if (!solid.contains(below)) {
                return Optional.empty();
            }
            return Optional.of(new DirectionalPlacement(below, Face.UP, 1.0, 0.0f, 90.0f));
        }
        if (path.endsWith("_stairs")) {
            boolean top = "top".equals(state.properties().get("half"));
            double hitY = top ? 0.75 : 0.25;
            float yaw = yawForLooking(state.facingProperty().orElse(Facing.NORTH));
            Face[] order = top
                ? new Face[]{Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST, Face.UP, Face.DOWN}
                : new Face[]{Face.DOWN, Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST, Face.UP};
            return pickFromFaces(pos, solid, order, hitY, yaw, 0.0f);
        }
        if (path.endsWith("_trapdoor")) {
            boolean top = "top".equals(state.properties().get("half"));
            double hitY = top ? 0.75 : 0.25;
            float yaw = yawForLooking(state.facingProperty().orElse(Facing.NORTH));
            Face[] order = top
                ? new Face[]{Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST, Face.UP, Face.DOWN}
                : new Face[]{Face.DOWN, Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST, Face.UP};
            return pickFromFaces(pos, solid, order, hitY, yaw, 0.0f);
        }
        if (path.endsWith("_slab")) {
            String type = state.properties().getOrDefault("type", "bottom");
            double hitY = switch (type) {
                case "top" -> 0.75;
                case "double" -> 0.5;
                default -> 0.25;
            };
            Face[] order = "top".equals(type)
                ? new Face[]{Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST, Face.UP, Face.DOWN}
                : new Face[]{Face.DOWN, Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST, Face.UP};
            return pickFromFaces(pos, solid, order, hitY, 0.0f, 0.0f);
        }
        String axis = state.properties().get("axis");
        if (axis != null) {
            Face[] order = switch (axis.toLowerCase(Locale.ROOT)) {
                case "x" -> new Face[]{Face.WEST, Face.EAST};
                case "z" -> new Face[]{Face.NORTH, Face.SOUTH};
                default -> new Face[]{Face.DOWN, Face.UP};
            };
            return pickFromFaces(pos, solid, order, 0.5, 0.0f, "y".equals(axis) ? 90.0f : 0.0f);
        }
        Face[] order = new Face[]{Face.DOWN, Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST, Face.UP};
        Optional<DirectionalPlacement> picked = pickFromFaces(pos, solid, order, 0.5, 0.0f, 0.0f);
        return picked.map(dp -> new DirectionalPlacement(
            dp.supportPos(),
            dp.clickFace(),
            dp.clickFace() == Face.UP ? 1.0 : dp.clickFace() == Face.DOWN ? 0.0 : 0.5,
            0.0f,
            dp.clickFace() == Face.UP ? 90.0f : dp.clickFace() == Face.DOWN ? -90.0f : 0.0f
        ));
    }

    private static Optional<DirectionalPlacement> preferredScaffoldPlacement(BlockPos3i pos, BlockStateSpec state) {
        String path = state.path();
        String axis = state.properties().get("axis");
        if (axis != null) {
            return Optional.of(switch (axis.toLowerCase(Locale.ROOT)) {
                case "x" -> new DirectionalPlacement(pos.add(-1, 0, 0), Face.EAST, 0.5, 0.0f, 0.0f);
                case "z" -> new DirectionalPlacement(pos.add(0, 0, -1), Face.SOUTH, 0.5, 0.0f, 0.0f);
                default -> new DirectionalPlacement(pos.add(0, -1, 0), Face.UP, 1.0, 0.0f, 90.0f);
            });
        }
        if (path.endsWith("_stairs") || path.endsWith("_trapdoor")) {
            boolean top = "top".equals(state.properties().get("half"));
            float yaw = yawForLooking(state.facingProperty().orElse(Facing.NORTH));
            double hitY = top ? 0.75 : 0.25;
            if (top) {
                return Optional.of(new DirectionalPlacement(pos.add(0, 0, -1), Face.SOUTH, hitY, yaw, 0.0f));
            }
            return Optional.of(new DirectionalPlacement(pos.add(0, -1, 0), Face.UP, hitY, yaw, 0.0f));
        }
        if (path.endsWith("_slab")) {
            String type = state.properties().getOrDefault("type", "bottom");
            double hitY = "top".equals(type) ? 0.75 : "double".equals(type) ? 0.5 : 0.25;
            if ("top".equals(type)) {
                return Optional.of(new DirectionalPlacement(pos.add(0, 0, -1), Face.SOUTH, hitY, 0.0f, 0.0f));
            }
            return Optional.of(new DirectionalPlacement(pos.add(0, -1, 0), Face.UP, hitY, 0.0f, 0.0f));
        }
        return Optional.of(new DirectionalPlacement(pos.add(0, -1, 0), Face.UP, 1.0, 0.0f, 90.0f));
    }

    private static Optional<DirectionalPlacement> pickFromFaces(
        BlockPos3i pos,
        Set<BlockPos3i> solid,
        Face[] order,
        double hitY,
        float yaw,
        float pitch
    ) {
        for (Face neighborDir : order) {
            BlockPos3i neighbor = neighborDir.offset(pos);
            if (solid.contains(neighbor)) {
                return Optional.of(new DirectionalPlacement(neighbor, neighborDir.opposite(), hitY, yaw, pitch));
            }
        }
        return Optional.empty();
    }

    private static float yawForLooking(Facing facing) {
        return switch (facing) {
            case SOUTH -> 0.0f;
            case WEST -> 90.0f;
            case NORTH -> 180.0f;
            case EAST -> -90.0f;
        };
    }

    private record DirectionalPlacement(
        BlockPos3i supportPos,
        Face clickFace,
        double hitY,
        float yaw,
        float pitch
    ) {
    }
}
