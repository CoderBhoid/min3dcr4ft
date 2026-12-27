package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.RelativeVec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

public final class AutonomousBodyController {
    private static final int[][] COMPASS_DIRECTIONS = {
        {1, 0},
        {1, 1},
        {0, 1},
        {-1, 1},
        {-1, 0},
        {-1, -1},
        {0, -1},
        {1, -1}
    };
    private static final long GATHER_REACH_DIST_SQ = 16L;
    private static final int MAX_COLLECT_TICKS = 20;
    private static final int MAX_GATHER_CANDIDATES = 16;
    private static final double INTERMEDIATE_HORIZ_TOLERANCE = 0.75;
    private static final double INTERMEDIATE_VERT_TOLERANCE = 1.5;
    private static final double JUMP_LANDING_HORIZ_TOLERANCE = 0.45;
    private static final double JUMP_LANDING_VERT_TOLERANCE = 0.35;
    private static final double JUMP_1_TAKEOFF_PROGRESS = 0.10;
    private static final double JUMP_WIDE_TAKEOFF_PROGRESS = 0.25;

    private enum GatherPhase {
        LOCATE,
        NAVIGATE,
        MINE,
        COLLECT,
        DONE
    }

    private final SafetyReflexEngine reflexEngine;
    private final PathingBackend pathfinder;
    private final PathingConstraints pathingConstraints;
    private final StuckWatchdog watchdog;
    private final AimConfig aimConfig;
    private final AimActionGate gatherAimGate = new AimActionGate();

    private Goal activeGoal;
    private BodyState state = BodyState.IDLE;
    private List<BlockPos3i> currentPath = new ArrayList<>();
    private List<PathStep> currentSteps = new ArrayList<>();
    private int pathIndex;
    private boolean exitingBridge;
    private final Set<BlockPos3i> penalizedCells = new HashSet<>();
    private String activeReflex;
    private String lastInterruptReason;
    private long goalStartTick;
    private boolean goalStartTickSet;
    private long goalElapsedTicks;
    private int nudgeToggle;
    private int exploreLegIndex;
    private BlockPos3i exploreTarget;
    private BlockPos3i followTarget;
    private boolean entityMissingNotified;

    private GatherPhase gatherPhase = GatherPhase.LOCATE;
    private final Map<String, Integer> gatherBaseline = new HashMap<>();
    private boolean gatherBaselineCaptured;
    private String gatherItem;
    private BlockPos3i gatherTargetBlock;
    private BlockPos3i gatherStandPos;
    private int collectTicks;
    private int collectStartCount;

    public AutonomousBodyController() {
        this(
            new SafetyReflexEngine(SafetyReflexConfig.defaults()),
            new NativeAStarPathfinder(),
            PathingConstraints.defaults(),
            StuckWatchdog.defaults()
        );
    }

    public AutonomousBodyController(
        SafetyReflexEngine reflexEngine,
        PathingBackend pathfinder,
        PathingConstraints pathingConstraints,
        StuckWatchdog watchdog
    ) {
        this(reflexEngine, pathfinder, pathingConstraints, watchdog, AimConfig.defaults());
    }

    public AutonomousBodyController(
        SafetyReflexEngine reflexEngine,
        PathingBackend pathfinder,
        PathingConstraints pathingConstraints,
        StuckWatchdog watchdog,
        AimConfig aimConfig
    ) {
        this.reflexEngine = Objects.requireNonNull(reflexEngine, "reflexEngine");
        this.pathfinder = Objects.requireNonNull(pathfinder, "pathfinder");
        this.pathingConstraints = Objects.requireNonNull(pathingConstraints, "pathingConstraints");
        this.watchdog = Objects.requireNonNull(watchdog, "watchdog");
        this.aimConfig = Objects.requireNonNull(aimConfig, "aimConfig");
    }

    public void setGoal(Goal goal, long currentTick) {
        this.activeGoal = Objects.requireNonNull(goal, "goal");
        this.state = BodyState.ACTIVE;
        clearExecutionState();
        this.activeReflex = null;
        this.lastInterruptReason = null;
        this.goalStartTick = currentTick;
        this.goalStartTickSet = true;
        this.goalElapsedTicks = 0L;
    }

    public BodyIntent stop() {
        this.activeGoal = null;
        clearExecutionState();
        this.activeReflex = null;
        this.state = BodyState.IDLE;
        this.goalStartTickSet = false;
        this.goalElapsedTicks = 0L;
        return BodyIntent.IDLE;
    }

    public BodyStatusInfo status() {
        BlockPos3i waypoint = currentWaypoint();
        if (waypoint == null && gatherTargetBlock != null && state == BodyState.ACTIVE) {
            waypoint = gatherTargetBlock;
        }
        return new BodyStatusInfo(
            state,
            goalSummary(),
            waypoint,
            Math.max(0, currentPath.size() - pathIndex),
            watchdog.replanCount(),
            activeReflex,
            lastInterruptReason,
            goalElapsedTicks
        );
    }

    public PathStep currentStep() {
        return hasActiveWaypoint() && pathIndex < currentSteps.size() ? currentSteps.get(pathIndex) : null;
    }

    public List<PathStep> currentSteps() {
        return hasActiveWaypoint() && !currentSteps.isEmpty() ? List.copyOf(currentSteps) : null;
    }

    public void advancePastCurrentStep() {
        if (hasActiveWaypoint()) {
            boolean wasBridge = isCurrentStepBridge();
            pathIndex++;
            boolean stillBridge = isCurrentStepBridge();
            exitingBridge = wasBridge && !stillBridge;
            watchdog.reset();
        }
    }

    public void replanCurrentGoal(WalkabilityGrid grid, BlockPos3i pos) {
        Objects.requireNonNull(grid, "grid");
        Objects.requireNonNull(pos, "pos");
        clearPath();
        watchdog.reset();
        if (activeGoal == null || state == BodyState.COMPLETED || state == BodyState.INTERRUPTED) {
            return;
        }
        switch (activeGoal) {
            case Goal.TravelTo travel -> planTo(grid, pos, travel.target(), false, true, pathingConstraints);
            case Goal.FollowEntity ignored -> {
                if (followTarget != null) {
                    planTo(grid, pos, followTarget, false, true, pathingConstraints);
                }
            }
            case Goal.GatherMaterials ignored -> {
                if (gatherStandPos != null) {
                    planTo(grid, pos, gatherStandPos, false, true, pathingConstraints);
                }
            }
            case Goal.ExploreRadius ignored -> exploreTarget = null;
            case Goal.IdleGuard ignored -> {
            }
            case Goal.BuildBlueprint ignored -> {
            }
        }
    }

    public BodyTickResult tick(
        BodySnapshot snapshot,
        List<AudioThreat> audioThreats,
        WalkabilityGrid worldGrid,
        BodyTickContext ctx
    ) {
        return tick(snapshot, audioThreats, worldGrid, ctx, pathingConstraints);
    }

    public BodyTickResult tick(
        BodySnapshot snapshot,
        List<AudioThreat> audioThreats,
        WalkabilityGrid worldGrid,
        BodyTickContext ctx,
        PathingConstraints constraintsOverride
    ) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(audioThreats, "audioThreats");
        Objects.requireNonNull(worldGrid, "worldGrid");
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(constraintsOverride, "constraintsOverride");

        if (activeGoal != null && state != BodyState.IDLE && state != BodyState.COMPLETED && state != BodyState.INTERRUPTED) {
            if (!goalStartTickSet) {
                goalStartTick = snapshot.tick();
                goalStartTickSet = true;
            }
            goalElapsedTicks = Math.max(0L, snapshot.tick() - goalStartTick);
        }

        List<BodyInterrupt> interrupts = new ArrayList<>();
        ReflexDecision decision = reflexEngine.evaluate(snapshot, audioThreats);
        if (decision instanceof ReflexDecision.Override override) {
            BodyIntent intent = handleReflexOverride(override, snapshot, ctx, interrupts);
            return new BodyTickResult(intent, status(), interrupts);
        }

        activeReflex = null;
        if (state == BodyState.REFLEX_OVERRIDE) {
            state = activeGoal != null ? BodyState.ACTIVE : BodyState.IDLE;
        }

        if (activeGoal == null || state == BodyState.COMPLETED || state == BodyState.INTERRUPTED) {
            return new BodyTickResult(BodyIntent.IDLE, status(), interrupts);
        }

        BodyIntent intent = switch (activeGoal) {
            case Goal.IdleGuard ignored -> BodyIntent.IDLE;
            case Goal.BuildBlueprint ignored -> BodyIntent.IDLE;
            case Goal.TravelTo travel -> tickTravelTo(travel, snapshot, worldGrid, ctx, constraintsOverride, interrupts);
            case Goal.FollowEntity follow -> tickFollowEntity(follow, snapshot, worldGrid, ctx, constraintsOverride, interrupts);
            case Goal.ExploreRadius explore -> tickExploreRadius(explore, snapshot, worldGrid, ctx, constraintsOverride, interrupts);
            case Goal.GatherMaterials gather -> tickGatherMaterials(gather, snapshot, worldGrid, ctx, constraintsOverride, interrupts);
        };
        return new BodyTickResult(intent, status(), interrupts);
    }

    private BodyIntent handleReflexOverride(
        ReflexDecision.Override override,
        BodySnapshot snapshot,
        BodyTickContext ctx,
        List<BodyInterrupt> interrupts
    ) {
        String reasonName = override.reason().name();
        if (!reasonName.equals(activeReflex)) {
            interrupts.add(new BodyInterrupt(reasonName, override.hazardPos(), override.suggestedDetour(), snapshot.tick()));
            lastInterruptReason = reasonName;
        }
        activeReflex = reasonName;
        gatherAimGate.reset();
        if (state != BodyState.COMPLETED && state != BodyState.INTERRUPTED) {
            state = BodyState.REFLEX_OVERRIDE;
        }

        return switch (override.action()) {
            case EAT_FOOD -> ctx.foodHotbarSlot() != null
                ? new BodyIntent(false, false, false, false, false, false, false, true, ctx.foodHotbarSlot(), null, null, null, false)
                : BodyIntent.IDLE;
            case SURFACE_SWIM -> new BodyIntent(false, false, false, false, true, false, false, false, null, null, null, null, false);
            case DODGE_AND_SHIELD, FLEE_AWAY -> {
                RelativeVec3 escape = override.escapeVector();
                boolean forward = escape != null && escape.forward() > 0;
                boolean backward = escape != null && escape.forward() < 0;
                boolean left = escape != null && escape.right() < 0;
                boolean right = escape != null && escape.right() > 0;
                boolean useItem = override.action() == ReflexAction.DODGE_AND_SHIELD;
                boolean sprint = override.action() == ReflexAction.FLEE_AWAY;
                yield new BodyIntent(forward, backward, left, right, false, false, sprint, useItem, null, null, null, null, false);
            }
            case HALT_AND_DETOUR -> {
                if (override.hazardPos() != null) {
                    penalizedCells.add(override.hazardPos());
                }
                clearPath();
                boolean sneak = override.reason() == ReflexReason.LETHAL_DROP;
                yield new BodyIntent(false, false, false, false, false, sneak, false, false, null, null, null, null, false);
            }
        };
    }

    private BodyIntent tickTravelTo(
        Goal.TravelTo goal,
        BodySnapshot snapshot,
        WalkabilityGrid worldGrid,
        BodyTickContext ctx,
        PathingConstraints constraints,
        List<BodyInterrupt> interrupts
    ) {
        BlockPos3i pos = snapshot.position();
        if (distanceToTarget(pos, ctx, goal.target()) <= goal.arrivalRadius()) {
            clearPath();
            watchdog.reset();
            state = BodyState.COMPLETED;
            return BodyIntent.IDLE;
        }
        if (!hasActiveWaypoint()) {
            if (!planTo(worldGrid, pos, goal.target(), ctx.inWater(), false, constraints)) {
                return interrupt("PATH_UNREACHABLE", goal.target(), true, snapshot.tick(), interrupts);
            }
            BlockPos3i newWp = currentWaypoint();
            if (isCurrentStepBridge()) {
                return BodyIntent.IDLE;
            }
            watchdog.resetForNewWaypoint(newWp);
            watchdog.update(pos, newWp);
            return steerToward(pos, newWp, ctx, false);
        }
        if (isCurrentStepBridge()) {
            return BodyIntent.IDLE;
        }
        advanceIntermediateWaypoints(pos, ctx);
        BlockPos3i wp = currentWaypoint();
        if (wp == null || isCurrentStepBridge()) {
            return BodyIntent.IDLE;
        }
        if (exitingBridge) {
            watchdog.resetForNewWaypoint(wp);
            return steerToward(pos, wp, ctx, false);
        }
        StuckWatchdog.Action action = watchdog.update(pos, wp);
        if (action == StuckWatchdog.Action.EXHAUSTED) {
            return interrupt("STUCK_EXHAUSTED", pos, true, snapshot.tick(), interrupts);
        }
        if (action == StuckWatchdog.Action.REPLAN) {
            penalizedCells.add(wp);
            clearPath();
            if (!planTo(worldGrid, pos, goal.target(), ctx.inWater(), false, constraints)) {
                return interrupt("PATH_UNREACHABLE", wp, true, snapshot.tick(), interrupts);
            }
            BlockPos3i newWp = currentWaypoint();
            if (isCurrentStepBridge()) {
                return BodyIntent.IDLE;
            }
            watchdog.resetForNewWaypoint(newWp);
            watchdog.update(pos, newWp);
            return steerToward(pos, newWp, ctx, false);
        }
        return steerToward(pos, wp, ctx, action == StuckWatchdog.Action.NUDGE);
    }

    private BodyIntent tickFollowEntity(
        Goal.FollowEntity goal,
        BodySnapshot snapshot,
        WalkabilityGrid worldGrid,
        BodyTickContext ctx,
        PathingConstraints constraints,
        List<BodyInterrupt> interrupts
    ) {
        BlockPos3i pos = snapshot.position();
        BlockPos3i entityPos = ctx.visibleEntityPositions().get(goal.entityId());
        if (entityPos == null) {
            clearPath();
            followTarget = null;
            if (!entityMissingNotified) {
                interrupts.add(new BodyInterrupt("ENTITY_NOT_VISIBLE", pos, false, snapshot.tick()));
                lastInterruptReason = "ENTITY_NOT_VISIBLE";
                entityMissingNotified = true;
            }
            return BodyIntent.IDLE;
        }
        entityMissingNotified = false;
        if (distanceToTarget(pos, ctx, entityPos) <= goal.targetDistance()) {
            clearPath();
            followTarget = entityPos;
            watchdog.reset();
            return lookOnlyIntent(entityPos, ctx, true);
        }
        if (!entityPos.equals(followTarget) || !hasActiveWaypoint()) {
            followTarget = entityPos;
            if (!planTo(worldGrid, pos, entityPos, ctx.inWater(), true, constraints)) {
                interrupts.add(new BodyInterrupt("PATH_UNREACHABLE", entityPos, true, snapshot.tick()));
                lastInterruptReason = "PATH_UNREACHABLE";
                return BodyIntent.IDLE;
            }
            BlockPos3i newWp = currentWaypoint();
            if (isCurrentStepBridge()) {
                return BodyIntent.IDLE;
            }
            watchdog.resetForNewWaypoint(newWp);
            watchdog.update(pos, newWp);
            return steerToward(pos, newWp, ctx, false);
        }
        if (isCurrentStepBridge()) {
            return BodyIntent.IDLE;
        }
        advanceIntermediateWaypoints(pos, ctx);
        BlockPos3i wp = currentWaypoint();
        if (wp == null) {
            return lookOnlyIntent(entityPos, ctx, true);
        }
        if (isCurrentStepBridge()) {
            return BodyIntent.IDLE;
        }
        StuckWatchdog.Action action = watchdog.update(pos, wp);
        if (action == StuckWatchdog.Action.EXHAUSTED) {
            return interrupt("STUCK_EXHAUSTED", pos, true, snapshot.tick(), interrupts);
        }
        if (action == StuckWatchdog.Action.REPLAN) {
            penalizedCells.add(wp);
            clearPath();
            if (!planTo(worldGrid, pos, entityPos, ctx.inWater(), false, constraints)) {
                return lookOnlyIntent(entityPos, ctx, true);
            }
            BlockPos3i newWp = currentWaypoint();
            if (isCurrentStepBridge()) {
                return BodyIntent.IDLE;
            }
            watchdog.resetForNewWaypoint(newWp);
            watchdog.update(pos, newWp);
            return steerToward(pos, newWp, ctx, false);
        }
        return steerToward(pos, wp, ctx, action == StuckWatchdog.Action.NUDGE);
    }

    private BodyIntent tickExploreRadius(
        Goal.ExploreRadius goal,
        BodySnapshot snapshot,
        WalkabilityGrid worldGrid,
        BodyTickContext ctx,
        PathingConstraints constraints,
        List<BodyInterrupt> interrupts
    ) {
        if (goal.radiusBlocks() == 0) {
            return BodyIntent.IDLE;
        }
        BlockPos3i pos = snapshot.position();
        if (exploreTarget != null && pos.distanceTo(exploreTarget) <= 1.0) {
            clearPath();
            exploreTarget = null;
            watchdog.reset();
        }
        if (!hasActiveWaypoint() || exploreTarget == null) {
            if (!planNextExploreLeg(goal, worldGrid, pos, ctx.inWater(), constraints)) {
                return interrupt("NO_EXPLORE_PATH", pos, true, snapshot.tick(), interrupts);
            }
            BlockPos3i newWp = currentWaypoint();
            if (isCurrentStepBridge()) {
                return BodyIntent.IDLE;
            }
            watchdog.resetForNewWaypoint(newWp);
            watchdog.update(pos, newWp);
            return steerToward(pos, newWp, ctx, false);
        }
        if (isCurrentStepBridge()) {
            return BodyIntent.IDLE;
        }
        advanceIntermediateWaypoints(pos, ctx);
        BlockPos3i wp = currentWaypoint();
        if (wp == null) {
            if (!planNextExploreLeg(goal, worldGrid, pos, ctx.inWater(), constraints)) {
                return interrupt("NO_EXPLORE_PATH", pos, true, snapshot.tick(), interrupts);
            }
            BlockPos3i newWp = currentWaypoint();
            if (isCurrentStepBridge()) {
                return BodyIntent.IDLE;
            }
            watchdog.resetForNewWaypoint(newWp);
            watchdog.update(pos, newWp);
            return steerToward(pos, newWp, ctx, false);
        }
        if (isCurrentStepBridge()) {
            return BodyIntent.IDLE;
        }
        StuckWatchdog.Action action = watchdog.update(pos, wp);
        if (action == StuckWatchdog.Action.EXHAUSTED) {
            return interrupt("STUCK_EXHAUSTED", pos, true, snapshot.tick(), interrupts);
        }
        if (action == StuckWatchdog.Action.REPLAN) {
            penalizedCells.add(wp);
            clearPath();
            exploreTarget = null;
            if (!planNextExploreLeg(goal, worldGrid, pos, ctx.inWater(), constraints)) {
                return interrupt("NO_EXPLORE_PATH", pos, true, snapshot.tick(), interrupts);
            }
            BlockPos3i newWp = currentWaypoint();
            if (isCurrentStepBridge()) {
                return BodyIntent.IDLE;
            }
            watchdog.resetForNewWaypoint(newWp);
            watchdog.update(pos, newWp);
            return steerToward(pos, newWp, ctx, false);
        }
        return steerToward(pos, wp, ctx, action == StuckWatchdog.Action.NUDGE);
    }

    private boolean planNextExploreLeg(
        Goal.ExploreRadius goal,
        WalkabilityGrid worldGrid,
        BlockPos3i pos,
        boolean inWater,
        PathingConstraints constraints
    ) {
        int inner = Math.min(goal.radiusBlocks(), Math.max(4, goal.radiusBlocks() / 2));
        for (int attempt = 0; attempt < COMPASS_DIRECTIONS.length * 2; attempt++) {
            int leg = exploreLegIndex++;
            int[] dir = COMPASS_DIRECTIONS[leg % COMPASS_DIRECTIONS.length];
            int dist = ((leg / COMPASS_DIRECTIONS.length) % 2 == 0) ? goal.radiusBlocks() : inner;
            int ox;
            int oz;
            if (dir[0] != 0 && dir[1] != 0) {
                int diag = (int) Math.floor(dist / Math.sqrt(2.0));
                ox = dir[0] * diag;
                oz = dir[1] * diag;
            } else {
                ox = dir[0] * dist;
                oz = dir[1] * dist;
            }
            BlockPos3i candidate = new BlockPos3i(goal.center().x() + ox, goal.center().y(), goal.center().z() + oz);
            if (candidate.equals(pos)) {
                continue;
            }
            if (planTo(worldGrid, pos, candidate, inWater, false, constraints)) {
                exploreTarget = candidate;
                return true;
            }
        }
        return false;
    }

    private BodyIntent tickGatherMaterials(
        Goal.GatherMaterials goal,
        BodySnapshot snapshot,
        WalkabilityGrid worldGrid,
        BodyTickContext ctx,
        PathingConstraints constraints,
        List<BodyInterrupt> interrupts
    ) {
        if (!gatherBaselineCaptured) {
            gatherBaseline.putAll(ctx.inventoryCounts());
            gatherBaselineCaptured = true;
        }
        BlockPos3i pos = snapshot.position();

        while (true) {
            String needed = nextNeededItem(goal, ctx.inventoryCounts());
            if (needed == null) {
                gatherPhase = GatherPhase.DONE;
                gatherTargetBlock = null;
                gatherStandPos = null;
                gatherAimGate.reset();
                clearPath();
                watchdog.reset();
                state = BodyState.COMPLETED;
                return BodyIntent.IDLE;
            }
            gatherItem = needed;

            switch (gatherPhase) {
                case LOCATE -> {
                    BlockPos3i closest = findClosestTarget(pos, ctx.nearbyTargetBlocks());
                    if (closest == null) {
                        return interrupt("TARGET_NOT_FOUND", pos, false, snapshot.tick(), interrupts);
                    }
                    gatherTargetBlock = closest;
                    gatherStandPos = null;
                    clearPath();
                    watchdog.reset();
                    gatherPhase = GatherPhase.NAVIGATE;
                }
                case NAVIGATE -> {
                    if (gatherTargetBlock == null || !ctx.nearbyTargetBlocks().contains(gatherTargetBlock)) {
                        gatherPhase = GatherPhase.LOCATE;
                        continue;
                    }
                    if (pos.distanceSquared(gatherTargetBlock) <= GATHER_REACH_DIST_SQ) {
                        clearPath();
                        watchdog.reset();
                        gatherPhase = GatherPhase.MINE;
                        continue;
                    }
                    if (!hasActiveWaypoint()) {
                        if (!planToGatherStandPos(worldGrid, pos, gatherTargetBlock, ctx.inWater(), constraints)) {
                            return interrupt("PATH_UNREACHABLE", gatherTargetBlock, true, snapshot.tick(), interrupts);
                        }
                        BlockPos3i newWp = currentWaypoint();
                        if (isCurrentStepBridge()) {
                            return BodyIntent.IDLE;
                        }
                        watchdog.resetForNewWaypoint(newWp);
                        watchdog.update(pos, newWp);
                        return steerToward(pos, newWp, ctx, false);
                    }
                    if (isCurrentStepBridge()) {
                        return BodyIntent.IDLE;
                    }
                    advanceIntermediateWaypoints(pos, ctx);
                    BlockPos3i wp = currentWaypoint();
                    if (wp == null) {
                        if (!planToGatherStandPos(worldGrid, pos, gatherTargetBlock, ctx.inWater(), constraints)) {
                            return interrupt("PATH_UNREACHABLE", gatherTargetBlock, true, snapshot.tick(), interrupts);
                        }
                        BlockPos3i newWp = currentWaypoint();
                        if (isCurrentStepBridge()) {
                            return BodyIntent.IDLE;
                        }
                        watchdog.resetForNewWaypoint(newWp);
                        watchdog.update(pos, newWp);
                        return steerToward(pos, newWp, ctx, false);
                    }
                    if (isCurrentStepBridge()) {
                        return BodyIntent.IDLE;
                    }
                    StuckWatchdog.Action action = watchdog.update(pos, wp);
                    if (action == StuckWatchdog.Action.EXHAUSTED) {
                        return interrupt("STUCK_EXHAUSTED", pos, true, snapshot.tick(), interrupts);
                    }
                    if (action == StuckWatchdog.Action.REPLAN) {
                        penalizedCells.add(wp);
                        clearPath();
                        boolean replanned = (gatherStandPos != null && planTo(worldGrid, pos, gatherStandPos, ctx.inWater(), false, constraints))
                            || planToGatherStandPos(worldGrid, pos, gatherTargetBlock, ctx.inWater(), constraints);
                        if (!replanned) {
                            return interrupt("PATH_UNREACHABLE", gatherTargetBlock, true, snapshot.tick(), interrupts);
                        }
                        BlockPos3i newWp = currentWaypoint();
                        if (isCurrentStepBridge()) {
                            return BodyIntent.IDLE;
                        }
                        watchdog.resetForNewWaypoint(newWp);
                        watchdog.update(pos, newWp);
                        return steerToward(pos, newWp, ctx, false);
                    }
                    return steerToward(pos, wp, ctx, action == StuckWatchdog.Action.NUDGE);
                }
                case MINE -> {
                    if (gatherTargetBlock == null || !ctx.nearbyTargetBlocks().contains(gatherTargetBlock)) {
                        collectTicks = 0;
                        collectStartCount = ctx.inventoryCounts().getOrDefault(gatherItem, 0);
                        gatherAimGate.reset();
                        clearPath();
                        gatherPhase = GatherPhase.COLLECT;
                        continue;
                    }
                    if (pos.distanceSquared(gatherTargetBlock) > GATHER_REACH_DIST_SQ) {
                        gatherAimGate.reset();
                        clearPath();
                        gatherPhase = GatherPhase.NAVIGATE;
                        continue;
                    }
                    float[] targetLook = rawLookAnglesToBlockCenter(gatherTargetBlock, ctx, 0.5);
                    AimDecision aim = gatherAimGate.update(
                        "gather:" + gatherTargetBlock.toKeyString(),
                        ctx.currentYaw(),
                        ctx.currentPitch(),
                        targetLook[0],
                        targetLook[1],
                        effectiveAimConfig(ctx)
                    );
                    BlockPos3i breakTarget = (aim.shouldAct() || gatherAimGate.isActionFired()) ? gatherTargetBlock : null;
                    return new BodyIntent(false, false, false, false, false, false, false, false, null, breakTarget, aim.yaw(), aim.pitch(), false);
                }
                case COLLECT -> {
                    if (ctx.inventoryCounts().getOrDefault(gatherItem, 0) > collectStartCount
                        || collectTicks >= MAX_COLLECT_TICKS
                        || gatherTargetBlock == null) {
                        gatherTargetBlock = null;
                        gatherStandPos = null;
                        clearPath();
                        watchdog.reset();
                        gatherPhase = GatherPhase.LOCATE;
                        continue;
                    }
                    collectTicks++;
                    float[] look = lookAnglesToBlockCenter(gatherTargetBlock, ctx, 0.5);
                    boolean forward = pos.distanceSquared(gatherTargetBlock) > 0L;
                    boolean jump = gatherTargetBlock.y() > pos.y() || ctx.inWater();
                    return new BodyIntent(forward, false, false, false, jump, false, false, false, null, null, look[0], look[1], false);
                }
                case DONE -> {
                    state = BodyState.COMPLETED;
                    return BodyIntent.IDLE;
                }
            }
        }
    }

    private boolean planToGatherStandPos(
        WalkabilityGrid worldGrid,
        BlockPos3i start,
        BlockPos3i targetBlock,
        boolean inWater,
        PathingConstraints constraints
    ) {
        List<BlockPos3i> candidates = new ArrayList<>();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    if (dx * dx + dy * dy + dz * dz > GATHER_REACH_DIST_SQ) {
                        continue;
                    }
                    if (dx == 0 && dz == 0 && dy <= 0) {
                        continue;
                    }
                    BlockPos3i candidate = targetBlock.add(dx, dy, dz);
                    if (!worldGrid.isStandable(candidate.add(0, -1, 0))) {
                        continue;
                    }
                    if (worldGrid.cellAt(candidate) != CellCondition.WATER && !worldGrid.isPassable(candidate)) {
                        continue;
                    }
                    candidates.add(candidate);
                }
            }
        }
        candidates.sort(Comparator.comparingLong(start::distanceSquared)
            .thenComparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::y)
            .thenComparingInt(BlockPos3i::z));
        int limit = Math.min(MAX_GATHER_CANDIDATES, candidates.size());
        for (int i = 0; i < limit; i++) {
            BlockPos3i candidate = candidates.get(i);
            if (planTo(worldGrid, start, candidate, inWater, false, constraints)) {
                gatherStandPos = candidate;
                return true;
            }
        }
        return false;
    }

    private String nextNeededItem(Goal.GatherMaterials goal, Map<String, Integer> inventory) {
        for (Map.Entry<String, Integer> entry : new TreeMap<>(goal.itemCounts()).entrySet()) {
            int baseline = gatherBaseline.getOrDefault(entry.getKey(), 0);
            int current = inventory.getOrDefault(entry.getKey(), 0);
            if (current < baseline + entry.getValue()) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static BlockPos3i findClosestTarget(BlockPos3i origin, List<BlockPos3i> targets) {
        BlockPos3i closest = null;
        long bestDistSq = Long.MAX_VALUE;
        for (BlockPos3i target : targets) {
            long distSq = origin.distanceSquared(target);
            if (closest == null
                || distSq < bestDistSq
                || (distSq == bestDistSq && comparePos(target, closest) < 0)) {
                closest = target;
                bestDistSq = distSq;
            }
        }
        return closest;
    }

    private static int comparePos(BlockPos3i a, BlockPos3i b) {
        int cmp = Integer.compare(a.x(), b.x());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Integer.compare(a.y(), b.y());
        return cmp != 0 ? cmp : Integer.compare(a.z(), b.z());
    }

    private boolean planTo(
        WalkabilityGrid worldGrid,
        BlockPos3i start,
        BlockPos3i goal,
        boolean inWater,
        boolean resetWatchdog,
        PathingConstraints constraints
    ) {
        PathResult result = findPathWithWaterFallback(worldGrid, start, goal, inWater, constraints);
        if (result instanceof PathResult.Found found && !found.path().isEmpty()) {
            currentPath = new ArrayList<>(found.path());
            currentSteps = new ArrayList<>(found.steps());
            pathIndex = currentPath.size() > 1 ? 1 : 0;
            if (resetWatchdog) {
                watchdog.reset();
            }
            return true;
        }
        clearPath();
        return false;
    }

    private PathResult findPathWithWaterFallback(
        WalkabilityGrid worldGrid,
        BlockPos3i start,
        BlockPos3i goal,
        boolean inWater,
        PathingConstraints constraints
    ) {
        WalkabilityGrid effectiveGrid = penalizedCells.isEmpty()
            ? worldGrid
            : pos -> !pos.equals(start) && penalizedCells.contains(pos)
                ? CellCondition.HAZARD_LAVA
                : worldGrid.cellAt(pos);
        if (inWater || constraints.allowWater()) {
            return pathfinder.findPath(effectiveGrid, start, goal, withAllowWater(constraints));
        }
        PathResult landOnly = pathfinder.findPath(effectiveGrid, start, goal, constraints);
        if (landOnly instanceof PathResult.Found) {
            return landOnly;
        }
        return pathfinder.findPath(effectiveGrid, start, goal, withAllowWater(constraints));
    }

    private static PathingConstraints withAllowWater(PathingConstraints base) {
        return base.allowWater()
            ? base
            : new PathingConstraints(
                base.maxSafeDrop(),
                base.maxNodesExpanded(),
                true,
                base.avoidHazards(),
                base.parkourEnabled(),
                base.bridgingEnabled(),
                base.foodLevel(),
                base.expendableBlockCount(),
                base.bridgeReserve(),
                base.preferredBridgeMode()
            );
    }

    private void advanceIntermediateWaypoints(BlockPos3i pos, BodyTickContext ctx) {
        while (pathIndex < currentPath.size() - 1) {
            PathStep step = currentStep();
            if (step != null && step.moveType() == MoveType.BRIDGE_STEP) {
                break;
            }
            if (!isIntermediateWaypointReached(pos, currentPath.get(pathIndex), step, ctx)) {
                break;
            }
            pathIndex++;
            watchdog.reset();
        }
    }

    private static boolean isIntermediateWaypointReached(
        BlockPos3i pos,
        BlockPos3i wp,
        PathStep step,
        BodyTickContext ctx
    ) {
        if (pos.equals(wp)) {
            return true;
        }
        double dx = (wp.x() + 0.5) - ctx.posX();
        double dz = (wp.z() + 0.5) - ctx.posZ();
        double dy = wp.y() - ctx.posY();
        if (step != null && step.moveType() == MoveType.JUMP_GAP) {
            return ctx.onGround()
                && Math.hypot(dx, dz) <= JUMP_LANDING_HORIZ_TOLERANCE
                && Math.abs(dy) <= JUMP_LANDING_VERT_TOLERANCE;
        }
        return Math.hypot(dx, dz) <= INTERMEDIATE_HORIZ_TOLERANCE && Math.abs(dy) <= INTERMEDIATE_VERT_TOLERANCE;
    }

    private boolean isCurrentStepBridge() {
        PathStep step = currentStep();
        return step != null && step.moveType() == MoveType.BRIDGE_STEP;
    }

    private static double distanceToTarget(BlockPos3i pos, BodyTickContext ctx, BlockPos3i target) {
        double blockDist = pos.distanceTo(target);
        double dx = (target.x() + 0.5) - ctx.posX();
        double dy = target.y() - ctx.posY();
        double dz = (target.z() + 0.5) - ctx.posZ();
        double exactDist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return Math.min(blockDist, exactDist);
    }

    private BodyIntent steerToward(BlockPos3i pos, BlockPos3i waypoint, BodyTickContext ctx, boolean nudge) {
        float[] rawLook = rawLookAnglesToBlockCenter(waypoint, ctx, 0.0);
        float[] look = lookAnglesToBlockCenter(waypoint, ctx, 0.0);
        float yawDiff = Math.abs(SmoothLookController.wrapDegrees(ctx.currentYaw() - rawLook[0]));
        PathStep step = currentStep();
        if (exitingBridge) {
            if (yawDiff <= 25.0f) {
                exitingBridge = false;
            } else {
                return new BodyIntent(false, false, false, false, false, true, false, false, null, null, look[0], look[1], false);
            }
        }
        boolean forward = true;
        boolean jump;
        boolean sprint = false;
        if (step != null && step.moveType() == MoveType.JUMP_GAP) {
            BlockPos3i prevPos = pathIndex > 0 ? currentPath.get(pathIndex - 1) : pos;
            int dx = waypoint.x() - prevPos.x();
            int dz = waypoint.z() - prevPos.z();
            int ux = Integer.signum(dx);
            int uz = Integer.signum(dz);
            int gapWidth = Math.max(1, Math.abs(dx) + Math.abs(dz) - 1);
            double progress = (ctx.posX() - (prevPos.x() + 0.5)) * ux
                + (ctx.posZ() - (prevPos.z() + 0.5)) * uz;
            double landingProgress = (ctx.posX() - (waypoint.x() + 0.5)) * ux
                + (ctx.posZ() - (waypoint.z() + 0.5)) * uz;
            if (ctx.onGround() && progress < 0.10 && yawDiff > 25.0f) {
                return new BodyIntent(false, false, false, false, false, true, false, false, null, null, look[0], look[1], false);
            }
            if (!ctx.onGround() && landingProgress >= -0.20) {
                forward = false;
                sprint = false;
                if (landingProgress <= 0.45) {
                    float travelYaw = SmoothLookController.yawToward(ux, uz);
                    look = new float[]{
                        SmoothLookController.stepYaw(ctx.currentYaw(), travelYaw, (float) ctx.maxLookStepDegrees()),
                        look[1]
                    };
                }
            } else {
                sprint = gapWidth > 1 && step.sprint();
            }
            double takeoffProgress = gapWidth == 1 ? JUMP_1_TAKEOFF_PROGRESS : JUMP_WIDE_TAKEOFF_PROGRESS;
            jump = nudge || ctx.inWater() || (ctx.onGround() && progress >= takeoffProgress && yawDiff <= 25.0f);
        } else {
            jump = nudge || waypoint.y() > pos.y() || ctx.inWater();
        }
        boolean left = false;
        boolean right = false;
        if (nudge) {
            if ((nudgeToggle++ & 1) == 0) {
                left = true;
            } else {
                right = true;
            }
        }
        return new BodyIntent(forward, false, left, right, jump, false, sprint, false, null, null, look[0], look[1], false);
    }

    private static BodyIntent lookOnlyIntent(BlockPos3i target, BodyTickContext ctx, boolean releaseAll) {
        float[] look = lookAnglesToBlockCenter(target, ctx, 0.0);
        return new BodyIntent(false, false, false, false, false, false, false, false, null, null, look[0], look[1], releaseAll);
    }

    private AimConfig effectiveAimConfig(BodyTickContext ctx) {
        double ctxMaxStep = ctx.maxLookStepDegrees();
        if (!Double.isFinite(ctxMaxStep) || ctxMaxStep <= 0.0) {
            return aimConfig;
        }
        float step = (float) ctxMaxStep;
        if (Float.compare(step, aimConfig.maxLookStepDegrees()) == 0) {
            return aimConfig;
        }
        return new AimConfig(
            aimConfig.enabled(),
            aimConfig.toleranceDegrees(),
            aimConfig.settleTicksBeforeAct(),
            aimConfig.postActHoldTicks(),
            step
        );
    }

    private static float[] rawLookAnglesToBlockCenter(BlockPos3i target, BodyTickContext ctx, double yOffset) {
        double dx = (target.x() + 0.5) - ctx.posX();
        double dy = (target.y() + yOffset) - ctx.posY();
        double dz = (target.z() + 0.5) - ctx.posZ();
        return new float[]{
            SmoothLookController.yawToward(dx, dz),
            SmoothLookController.pitchToward(dx, dy, dz)
        };
    }

    private static float[] lookAnglesToBlockCenter(BlockPos3i target, BodyTickContext ctx, double yOffset) {
        float[] targetLook = rawLookAnglesToBlockCenter(target, ctx, yOffset);
        float maxStep = (float) ctx.maxLookStepDegrees();
        float yaw = SmoothLookController.stepYaw(ctx.currentYaw(), targetLook[0], maxStep);
        float pitch = SmoothLookController.stepPitch(ctx.currentPitch(), targetLook[1], maxStep);
        return new float[]{yaw, pitch};
    }

    private BodyIntent interrupt(
        String reason,
        BlockPos3i pos,
        boolean suggestedDetour,
        long tick,
        List<BodyInterrupt> interrupts
    ) {
        interrupts.add(new BodyInterrupt(reason, pos, suggestedDetour, tick));
        lastInterruptReason = reason;
        clearPath();
        state = BodyState.INTERRUPTED;
        return BodyIntent.IDLE;
    }

    private BlockPos3i currentWaypoint() {
        return hasActiveWaypoint() ? currentPath.get(pathIndex) : null;
    }

    private boolean hasActiveWaypoint() {
        return !currentPath.isEmpty() && pathIndex < currentPath.size();
    }

    private void clearPath() {
        currentPath.clear();
        currentSteps.clear();
        pathIndex = 0;
        exitingBridge = false;
    }

    private void clearExecutionState() {
        clearPath();
        penalizedCells.clear();
        watchdog.reset();
        nudgeToggle = 0;
        exploreLegIndex = 0;
        exploreTarget = null;
        followTarget = null;
        entityMissingNotified = false;
        gatherPhase = GatherPhase.LOCATE;
        gatherBaseline.clear();
        gatherBaselineCaptured = false;
        gatherItem = null;
        gatherTargetBlock = null;
        gatherStandPos = null;
        gatherAimGate.reset();
        collectTicks = 0;
        collectStartCount = 0;
    }

    private String goalSummary() {
        if (activeGoal == null) {
            return "IDLE";
        }
        return switch (activeGoal) {
            case Goal.TravelTo g -> "TravelTo " + g.target().toKeyString();
            case Goal.GatherMaterials g -> "GatherMaterials " + g.itemCounts() + " (" + gatherPhase + ")";
            case Goal.BuildBlueprint g -> "BuildBlueprint " + g.blueprintId();
            case Goal.FollowEntity g -> "FollowEntity " + g.entityId();
            case Goal.ExploreRadius g -> "ExploreRadius " + g.center().toKeyString() + " r=" + g.radiusBlocks();
            case Goal.IdleGuard ignored -> "IdleGuard";
        };
    }
}
