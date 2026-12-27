package dev.mine3d.bridge.runtime;

import dev.mine3d.body.Goal;
import dev.mine3d.bridge.spi.ToolResult;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.EphemeralEventBuffer;
import dev.mine3d.spatial.SpatialMemoryStore;
import dev.mine3d.spatial.WorldId;

import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public interface Mine3DWorldBridge {
    boolean isWorldReady();

    Optional<WorldId> currentWorldId();

    Optional<EgoView> currentEgoView();

    Optional<PlayerStatusSnapshot> currentStatus();

    SpatialMemoryStore spatialStore();

    EphemeralEventBuffer eventBuffer();

    CompletableFuture<LidarResult> lidarScan(LidarRequest request);

    CompletableFuture<Void> sendChat(String sanitizedMessage);

    ToolResult submitGoal(Goal goal);

    ToolResult stopAction();

    ToolResult equipItem(String itemId, String hand);

    ToolResult equipArmor(boolean autoBest, String itemId);

    ToolResult dropItem(String itemId, int count, String towardPlayer);

    ToolResult chestTransfer(BlockPos3i pos, String action, String itemId, int count);

    ToolResult craftItem(String itemId, int count, boolean useNearbyTable);

    BodyStatusSnapshot bodyStatus();

    ToolResult executeCreativeBlueprint(Blueprint blueprint, BlockPos3i anchor);

    ToolResult executeSurvivalBlueprint(Blueprint blueprint, BlockPos3i anchor);

    ToolResult resumeSurvivalBuild();

    ToolResult undoLastCreativeBuild();

    BuildProgressSnapshot buildProgress();

    Path schematicsDirectory();
}
