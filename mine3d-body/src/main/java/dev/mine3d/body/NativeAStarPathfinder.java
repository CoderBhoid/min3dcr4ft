package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;

public final class NativeAStarPathfinder implements PathingBackend {
    private static final int[][] CARDINALS = {
        {1, 0},
        {-1, 0},
        {0, 1},
        {0, -1}
    };
    private static final int[][] DIAGONALS = {
        {1, 1},
        {1, -1},
        {-1, 1},
        {-1, -1}
    };
    private static final double SQRT_2 = Math.sqrt(2.0);
    private static final double FLAT_COST = 1.0;
    private static final double DIAGONAL_COST = SQRT_2;
    private static final double STEP_UP_COST = 1.5;
    private static final double DROP_STEP_SURCHARGE = 0.25;
    private static final double BRIDGE_STEP_COST = 3.8;
    private static final double JUMP_1_FLAT_COST = 3.2;
    private static final double JUMP_1_UP_COST = 3.8;
    private static final double JUMP_1_DOWN_1_COST = 3.45;
    private static final double JUMP_1_DOWN_2_COST = 3.7;
    private static final double JUMP_2_FLAT_COST = 5.1;
    private static final double JUMP_2_DOWN_1_COST = 5.35;
    private static final double JUMP_3_FLAT_COST = 8.4;
    private static final double WATER_PENALTY = 0.5;
    private static final double HAZARD_PENALTY = 5.0;
    private static final int SPRINT_FOOD_THRESHOLD = 6;

    @Override
    public String backendId() {
        return "native-astar";
    }

    @Override
    public PathResult findPath(
        WalkabilityGrid grid,
        BlockPos3i start,
        BlockPos3i goal,
        PathingConstraints constraints
    ) {
        Objects.requireNonNull(grid, "grid");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(goal, "goal");
        Objects.requireNonNull(constraints, "constraints");

        if (!canStandAt(grid, start, constraints)) {
            return new PathResult.Unreachable("Start position is not standable", 0);
        }
        if (!canStandAt(grid, goal, constraints)) {
            return new PathResult.Unreachable("Goal position is not standable", 0);
        }
        if (start.equals(goal)) {
            PathStep startStep = new PathStep(start, MoveType.WALK, false, BridgeMode.NONE, null);
            return new PathResult.Found(List.of(start), List.of(startStep), 0.0, 1);
        }

        PriorityQueue<QueueNode> open = new PriorityQueue<>(
            Comparator.comparingDouble(QueueNode::f)
                .thenComparingDouble(QueueNode::h)
                .thenComparingLong(QueueNode::seq)
        );
        Map<BlockPos3i, Double> bestG = new HashMap<>();
        Map<BlockPos3i, EdgeInfo> cameFrom = new HashMap<>();
        Set<BlockPos3i> closed = new HashSet<>();

        long seq = 0L;
        double startH = heuristic(start, goal);
        bestG.put(start, 0.0);
        open.add(new QueueNode(start, 0.0, startH, 0, MoveType.WALK, seq++));

        int nodesExpanded = 0;
        while (!open.isEmpty()) {
            QueueNode node = open.poll();
            BlockPos3i current = node.pos();
            if (!closed.add(current)) {
                continue;
            }
            nodesExpanded++;
            if (current.equals(goal)) {
                Reconstructed reconstructed = reconstruct(cameFrom, start, goal);
                return new PathResult.Found(reconstructed.path(), reconstructed.steps(), node.g(), nodesExpanded);
            }
            if (nodesExpanded >= constraints.maxNodesExpanded()) {
                return new PathResult.Unreachable(
                    "Exceeded maxNodesExpanded limit of " + constraints.maxNodesExpanded(),
                    nodesExpanded
                );
            }

            for (Edge edge : expandNeighbors(grid, current, node.bridgesUsed(), node.lastMove(), constraints)) {
                if (closed.contains(edge.target())) {
                    continue;
                }
                double tentativeG = node.g() + edge.cost();
                Double previousG = bestG.get(edge.target());
                if (previousG == null || tentativeG < previousG) {
                    bestG.put(edge.target(), tentativeG);
                    cameFrom.put(edge.target(), new EdgeInfo(
                        current,
                        edge.moveType(),
                        edge.sprint(),
                        edge.bridgeMode(),
                        edge.supportPos()
                    ));
                    open.add(new QueueNode(
                        edge.target(),
                        tentativeG,
                        heuristic(edge.target(), goal),
                        node.bridgesUsed() + edge.bridgesDelta(),
                        edge.moveType(),
                        seq++
                    ));
                }
            }
        }

        return new PathResult.Unreachable("No reachable path", nodesExpanded);
    }

    private static List<Edge> expandNeighbors(
        WalkabilityGrid grid,
        BlockPos3i current,
        int bridgesUsed,
        MoveType lastMove,
        PathingConstraints constraints
    ) {
        List<Edge> edges = new ArrayList<>(12);
        BlockPos3i headroomStart = current.add(0, 2, 0);
        boolean canClimb = isEnterable(grid, headroomStart, constraints);
        boolean canBridgeNext = constraints.bridgingEnabled()
            && bridgesUsed + 1 + constraints.bridgeReserve() <= constraints.expendableBlockCount();

        for (int[] dir : CARDINALS) {
            int dx = dir[0];
            int dz = dir[1];
            int nx = current.x() + dx;
            int nz = current.z() + dz;
            BlockPos3i flatBody = new BlockPos3i(nx, current.y(), nz);
            BlockPos3i flatHead = new BlockPos3i(nx, current.y() + 1, nz);
            BlockPos3i flatGround = new BlockPos3i(nx, current.y() - 1, nz);

            if (isEnterable(grid, flatBody, constraints) && isEnterable(grid, flatHead, constraints)) {
                if (isStandableGround(grid, flatGround, constraints)) {
                    double cost = FLAT_COST + penalty(grid, flatBody, flatHead, flatGround, constraints);
                    edges.add(new Edge(flatBody, cost, MoveType.WALK, false, BridgeMode.NONE, null, 0));
                } else {
                    if (canPassThroughColumnCell(grid, flatGround, constraints)) {
                        Edge dropEdge = findSafeDrop(grid, current.y(), nx, nz, constraints);
                        if (dropEdge != null) {
                            edges.add(dropEdge);
                        }
                    }
                    if (canBridgeNext && !grid.isStandable(flatGround)) {
                        BridgeMode mode = resolveBridgeMode(grid, nx, current.y(), nz, constraints);
                        double cost = BRIDGE_STEP_COST + waterPenalty(grid, flatBody, flatHead);
                        edges.add(new Edge(
                            flatBody,
                            cost,
                            MoveType.BRIDGE_STEP,
                            false,
                            mode,
                            current.add(0, -1, 0),
                            1
                        ));
                    }
                }
            } else if (canClimb && isStandableGround(grid, flatBody, constraints)) {
                BlockPos3i upBody = new BlockPos3i(nx, current.y() + 1, nz);
                BlockPos3i upHead = new BlockPos3i(nx, current.y() + 2, nz);
                if (isEnterable(grid, upBody, constraints) && isEnterable(grid, upHead, constraints)) {
                    double cost = STEP_UP_COST + penalty(grid, upBody, upHead, flatBody, constraints);
                    edges.add(new Edge(upBody, cost, MoveType.STEP_UP, false, BridgeMode.NONE, null, 0));
                }
            }
        }

        if (constraints.parkourEnabled()) {
            expandDiagonals(grid, current, constraints, edges);
            if (lastMove != MoveType.BRIDGE_STEP && canClimb
                && isEnterable(grid, current, constraints)
                && isEnterable(grid, current.add(0, 1, 0), constraints)) {
                expandJumpGaps(grid, current, constraints, edges);
            }
        }

        return edges;
    }

    private static void expandDiagonals(
        WalkabilityGrid grid,
        BlockPos3i current,
        PathingConstraints constraints,
        List<Edge> edges
    ) {
        for (int[] dir : DIAGONALS) {
            int dx = dir[0];
            int dz = dir[1];
            BlockPos3i targetBody = new BlockPos3i(current.x() + dx, current.y(), current.z() + dz);
            BlockPos3i targetHead = new BlockPos3i(current.x() + dx, current.y() + 1, current.z() + dz);
            BlockPos3i targetGround = new BlockPos3i(current.x() + dx, current.y() - 1, current.z() + dz);
            BlockPos3i sideXBody = new BlockPos3i(current.x() + dx, current.y(), current.z());
            BlockPos3i sideXHead = new BlockPos3i(current.x() + dx, current.y() + 1, current.z());
            BlockPos3i sideZBody = new BlockPos3i(current.x(), current.y(), current.z() + dz);
            BlockPos3i sideZHead = new BlockPos3i(current.x(), current.y() + 1, current.z() + dz);

            if (isEnterable(grid, targetBody, constraints)
                && isEnterable(grid, targetHead, constraints)
                && isStandableGround(grid, targetGround, constraints)
                && isEnterable(grid, sideXBody, constraints)
                && isEnterable(grid, sideXHead, constraints)
                && isEnterable(grid, sideZBody, constraints)
                && isEnterable(grid, sideZHead, constraints)) {
                double cost = DIAGONAL_COST + penalty(grid, targetBody, targetHead, targetGround, constraints);
                edges.add(new Edge(targetBody, cost, MoveType.DIAGONAL_WALK, false, BridgeMode.NONE, null, 0));
            }
        }
    }

    private static void expandJumpGaps(
        WalkabilityGrid grid,
        BlockPos3i current,
        PathingConstraints constraints,
        List<Edge> edges
    ) {
        boolean canSprint = constraints.foodLevel() > SPRINT_FOOD_THRESHOLD;
        int y = current.y();

        for (int[] dir : CARDINALS) {
            int dx = dir[0];
            int dz = dir[1];
            boolean runwayClear = canStandAt(grid, new BlockPos3i(current.x() - dx, y, current.z() - dz), constraints)
                && canStandAt(grid, new BlockPos3i(current.x() - 2 * dx, y, current.z() - 2 * dz), constraints);

            for (int gapWidth = 1; gapWidth <= 3; gapWidth++) {
                int gx = current.x() + dx * gapWidth;
                int gz = current.z() + dz * gapWidth;
                if (!isJumpGapColumnClearAndSafe(grid, gx, y, gz, constraints)) {
                    break;
                }
                if (gapWidth >= 2 && !canSprint) {
                    continue;
                }
                if (gapWidth == 3 && !runwayClear) {
                    continue;
                }

                int lx = current.x() + dx * (gapWidth + 1);
                int lz = current.z() + dz * (gapWidth + 1);
                if (gapWidth == 1) {
                    tryAddJumpEdge(grid, lx, y, lz, y, JUMP_1_FLAT_COST, canSprint, constraints, edges);
                    tryAddJumpEdge(grid, lx, y + 1, lz, y, JUMP_1_UP_COST, canSprint, constraints, edges);
                    tryAddJumpEdge(grid, lx, y - 1, lz, y, JUMP_1_DOWN_1_COST, canSprint, constraints, edges);
                    tryAddJumpEdge(grid, lx, y - 2, lz, y, JUMP_1_DOWN_2_COST, canSprint, constraints, edges);
                } else if (gapWidth == 2) {
                    tryAddJumpEdge(grid, lx, y, lz, y, JUMP_2_FLAT_COST, true, constraints, edges);
                    tryAddJumpEdge(grid, lx, y - 1, lz, y, JUMP_2_DOWN_1_COST, true, constraints, edges);
                } else {
                    tryAddJumpEdge(grid, lx, y, lz, y, JUMP_3_FLAT_COST, true, constraints, edges);
                }
            }
        }
    }

    private static boolean isJumpGapColumnClearAndSafe(
        WalkabilityGrid grid,
        int gx,
        int y,
        int gz,
        PathingConstraints constraints
    ) {
        if (!isEnterable(grid, new BlockPos3i(gx, y, gz), constraints)
            || !isEnterable(grid, new BlockPos3i(gx, y + 1, gz), constraints)
            || !isEnterable(grid, new BlockPos3i(gx, y + 2, gz), constraints)) {
            return false;
        }
        if (grid.isStandable(new BlockPos3i(gx, y - 1, gz))) {
            return false;
        }
        return isColumnDropSafe(grid, gx, y, gz, constraints.maxSafeDrop(), constraints.avoidHazards());
    }

    private static void tryAddJumpEdge(
        WalkabilityGrid grid,
        int lx,
        int ly,
        int lz,
        int takeoffY,
        double baseCost,
        boolean sprint,
        PathingConstraints constraints,
        List<Edge> edges
    ) {
        BlockPos3i body = new BlockPos3i(lx, ly, lz);
        BlockPos3i head = new BlockPos3i(lx, ly + 1, lz);
        BlockPos3i ground = new BlockPos3i(lx, ly - 1, lz);
        if (ly > takeoffY && !isEnterable(grid, new BlockPos3i(lx, takeoffY + 2, lz), constraints)) {
            return;
        }
        if (isStandableGround(grid, ground, constraints)
            && isEnterable(grid, body, constraints)
            && isEnterable(grid, head, constraints)) {
            double cost = baseCost + penalty(grid, body, head, ground, constraints);
            edges.add(new Edge(body, cost, MoveType.JUMP_GAP, sprint, BridgeMode.NONE, null, 0));
        }
    }

    private static BridgeMode resolveBridgeMode(
        WalkabilityGrid grid,
        int nx,
        int y,
        int nz,
        PathingConstraints constraints
    ) {
        return isColumnDropSafe(grid, nx, y, nz, constraints.maxSafeDrop(), true)
            ? constraints.preferredBridgeMode()
            : BridgeMode.SAFE_SNEAK;
    }

    private static boolean isColumnDropSafe(
        WalkabilityGrid grid,
        int x,
        int startY,
        int z,
        int maxSafeDrop,
        boolean rejectHazards
    ) {
        for (int depth = 1; depth <= maxSafeDrop + 1; depth++) {
            BlockPos3i cellPos = new BlockPos3i(x, startY - depth, z);
            if (grid.isHazard(cellPos)) {
                if (rejectHazards) {
                    return false;
                }
                continue;
            }
            if (grid.isStandable(cellPos) || grid.cellAt(cellPos) == CellCondition.WATER) {
                return true;
            }
        }
        return false;
    }

    private static Edge findSafeDrop(
        WalkabilityGrid grid,
        int startY,
        int nx,
        int nz,
        PathingConstraints constraints
    ) {
        for (int drop = 1; drop <= constraints.maxSafeDrop(); drop++) {
            int landY = startY - drop;
            BlockPos3i body = new BlockPos3i(nx, landY, nz);
            BlockPos3i head = new BlockPos3i(nx, landY + 1, nz);
            BlockPos3i ground = new BlockPos3i(nx, landY - 1, nz);

            if (!isEnterable(grid, body, constraints)) {
                return null;
            }
            if (isStandableGround(grid, ground, constraints)) {
                double cost = FLAT_COST
                    + drop * DROP_STEP_SURCHARGE
                    + penalty(grid, body, head, ground, constraints);
                return new Edge(body, cost, MoveType.DROP, false, BridgeMode.NONE, null, 0);
            }
            if (!canPassThroughColumnCell(grid, ground, constraints)) {
                return null;
            }
        }
        return null;
    }

    private static boolean canStandAt(WalkabilityGrid grid, BlockPos3i pos, PathingConstraints constraints) {
        return isStandableGround(grid, pos.add(0, -1, 0), constraints)
            && isEnterable(grid, pos, constraints)
            && isEnterable(grid, pos.add(0, 1, 0), constraints);
    }

    private static boolean isEnterable(WalkabilityGrid grid, BlockPos3i pos, PathingConstraints constraints) {
        CellCondition cell = grid.cellAt(pos);
        if (cell == CellCondition.WATER) {
            return constraints.allowWater();
        }
        if (grid.isHazard(pos)) {
            return !constraints.avoidHazards();
        }
        return grid.isPassable(pos);
    }

    private static boolean isStandableGround(WalkabilityGrid grid, BlockPos3i pos, PathingConstraints constraints) {
        if (grid.isHazard(pos)) {
            return !constraints.avoidHazards();
        }
        return grid.isStandable(pos);
    }

    private static boolean canPassThroughColumnCell(
        WalkabilityGrid grid,
        BlockPos3i pos,
        PathingConstraints constraints
    ) {
        CellCondition cell = grid.cellAt(pos);
        return cell == CellCondition.AIR || (constraints.allowWater() && cell == CellCondition.WATER);
    }

    private static double waterPenalty(WalkabilityGrid grid, BlockPos3i body, BlockPos3i head) {
        return (grid.cellAt(body) == CellCondition.WATER || grid.cellAt(head) == CellCondition.WATER)
            ? WATER_PENALTY
            : 0.0;
    }

    private static double penalty(
        WalkabilityGrid grid,
        BlockPos3i body,
        BlockPos3i head,
        BlockPos3i ground,
        PathingConstraints constraints
    ) {
        double cost = waterPenalty(grid, body, head);
        if (!constraints.avoidHazards()
            && (grid.isHazard(body) || grid.isHazard(head) || grid.isHazard(ground))) {
            cost += HAZARD_PENALTY;
        }
        return cost;
    }

    private static double heuristic(BlockPos3i a, BlockPos3i b) {
        int dx = Math.abs(a.x() - b.x());
        int dz = Math.abs(a.z() - b.z());
        double horizontal = Math.min(dx, dz) * SQRT_2 + Math.abs(dx - dz);
        int dy = a.y() - b.y();
        double vertical = dy < 0 ? (-dy) * 0.5 : dy * DROP_STEP_SURCHARGE;
        return horizontal + vertical;
    }

    private static Reconstructed reconstruct(Map<BlockPos3i, EdgeInfo> cameFrom, BlockPos3i start, BlockPos3i goal) {
        List<BlockPos3i> path = new ArrayList<>();
        List<PathStep> steps = new ArrayList<>();
        BlockPos3i cursor = goal;
        while (cursor != null) {
            path.add(cursor);
            if (cursor.equals(start)) {
                steps.add(new PathStep(start, MoveType.WALK, false, BridgeMode.NONE, null));
                break;
            }
            EdgeInfo info = cameFrom.get(cursor);
            if (info == null) {
                break;
            }
            steps.add(new PathStep(cursor, info.moveType(), info.sprint(), info.bridgeMode(), info.supportPos()));
            cursor = info.parent();
        }
        Collections.reverse(path);
        Collections.reverse(steps);
        return new Reconstructed(path, steps);
    }

    private record Edge(
        BlockPos3i target,
        double cost,
        MoveType moveType,
        boolean sprint,
        BridgeMode bridgeMode,
        BlockPos3i supportPos,
        int bridgesDelta
    ) {
    }

    private record EdgeInfo(
        BlockPos3i parent,
        MoveType moveType,
        boolean sprint,
        BridgeMode bridgeMode,
        BlockPos3i supportPos
    ) {
    }

    private record Reconstructed(List<BlockPos3i> path, List<PathStep> steps) {
    }

    private record QueueNode(
        BlockPos3i pos,
        double g,
        double h,
        int bridgesUsed,
        MoveType lastMove,
        long seq
    ) {
        double f() {
            return g + h;
        }
    }
}
