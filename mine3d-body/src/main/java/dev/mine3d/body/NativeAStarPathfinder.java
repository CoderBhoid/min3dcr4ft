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
    private static final double FLAT_COST = 1.0;
    private static final double STEP_UP_COST = 1.5;
    private static final double DROP_STEP_SURCHARGE = 0.25;
    private static final double WATER_PENALTY = 0.5;
    private static final double HAZARD_PENALTY = 5.0;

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
            return new PathResult.Found(List.of(start), 0.0, 1);
        }

        PriorityQueue<QueueNode> open = new PriorityQueue<>(
            Comparator.comparingDouble(QueueNode::f)
                .thenComparingDouble(QueueNode::h)
                .thenComparingLong(QueueNode::seq)
        );
        Map<BlockPos3i, Double> bestG = new HashMap<>();
        Map<BlockPos3i, BlockPos3i> parent = new HashMap<>();
        Set<BlockPos3i> closed = new HashSet<>();

        long seq = 0L;
        double startH = heuristic(start, goal);
        bestG.put(start, 0.0);
        open.add(new QueueNode(start, 0.0, startH, seq++));

        int nodesExpanded = 0;
        while (!open.isEmpty()) {
            QueueNode node = open.poll();
            BlockPos3i current = node.pos();
            if (!closed.add(current)) {
                continue;
            }
            nodesExpanded++;
            if (current.equals(goal)) {
                return new PathResult.Found(reconstructPath(parent, goal), node.g(), nodesExpanded);
            }
            if (nodesExpanded >= constraints.maxNodesExpanded()) {
                return new PathResult.Unreachable(
                    "Exceeded maxNodesExpanded limit of " + constraints.maxNodesExpanded(),
                    nodesExpanded
                );
            }

            for (Edge edge : expandNeighbors(grid, current, constraints)) {
                if (closed.contains(edge.target())) {
                    continue;
                }
                double tentativeG = node.g() + edge.cost();
                Double previousG = bestG.get(edge.target());
                if (previousG == null || tentativeG < previousG) {
                    bestG.put(edge.target(), tentativeG);
                    parent.put(edge.target(), current);
                    open.add(new QueueNode(
                        edge.target(),
                        tentativeG,
                        heuristic(edge.target(), goal),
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
        PathingConstraints constraints
    ) {
        List<Edge> edges = new ArrayList<>(4);
        BlockPos3i headroomStart = current.add(0, 2, 0);
        boolean canClimb = isEnterable(grid, headroomStart, constraints);

        for (int[] dir : CARDINALS) {
            int nx = current.x() + dir[0];
            int nz = current.z() + dir[1];
            BlockPos3i flatBody = new BlockPos3i(nx, current.y(), nz);
            BlockPos3i flatHead = new BlockPos3i(nx, current.y() + 1, nz);
            BlockPos3i flatGround = new BlockPos3i(nx, current.y() - 1, nz);

            if (isEnterable(grid, flatBody, constraints) && isEnterable(grid, flatHead, constraints)) {
                if (isStandableGround(grid, flatGround, constraints)) {
                    double cost = FLAT_COST + penalty(grid, flatBody, flatHead, flatGround, constraints);
                    edges.add(new Edge(flatBody, cost));
                } else if (canPassThroughColumnCell(grid, flatGround, constraints)) {
                    Edge dropEdge = findSafeDrop(grid, current.y(), nx, nz, constraints);
                    if (dropEdge != null) {
                        edges.add(dropEdge);
                    }
                }
            } else if (canClimb && isStandableGround(grid, flatBody, constraints)) {
                BlockPos3i upBody = new BlockPos3i(nx, current.y() + 1, nz);
                BlockPos3i upHead = new BlockPos3i(nx, current.y() + 2, nz);
                if (isEnterable(grid, upBody, constraints) && isEnterable(grid, upHead, constraints)) {
                    double cost = STEP_UP_COST + penalty(grid, upBody, upHead, flatBody, constraints);
                    edges.add(new Edge(upBody, cost));
                }
            }
        }
        return edges;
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
                return new Edge(body, cost);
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

    private static double penalty(
        WalkabilityGrid grid,
        BlockPos3i body,
        BlockPos3i head,
        BlockPos3i ground,
        PathingConstraints constraints
    ) {
        double cost = 0.0;
        if (grid.cellAt(body) == CellCondition.WATER || grid.cellAt(head) == CellCondition.WATER) {
            cost += WATER_PENALTY;
        }
        if (!constraints.avoidHazards()
            && (grid.isHazard(body) || grid.isHazard(head) || grid.isHazard(ground))) {
            cost += HAZARD_PENALTY;
        }
        return cost;
    }

    private static double heuristic(BlockPos3i a, BlockPos3i b) {
        double horizontal = Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z());
        int dy = a.y() - b.y();
        double vertical = dy < 0 ? (-dy) * 0.5 : dy * DROP_STEP_SURCHARGE;
        return horizontal + vertical;
    }

    private static List<BlockPos3i> reconstructPath(Map<BlockPos3i, BlockPos3i> parent, BlockPos3i goal) {
        List<BlockPos3i> path = new ArrayList<>();
        BlockPos3i cursor = goal;
        while (cursor != null) {
            path.add(cursor);
            cursor = parent.get(cursor);
        }
        Collections.reverse(path);
        return path;
    }

    private record Edge(BlockPos3i target, double cost) {
    }

    private record QueueNode(BlockPos3i pos, double g, double h, long seq) {
        double f() {
            return g + h;
        }
    }
}
