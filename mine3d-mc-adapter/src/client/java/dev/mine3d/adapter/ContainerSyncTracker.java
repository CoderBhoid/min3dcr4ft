package dev.mine3d.adapter;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.InteractableKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class ContainerSyncTracker {
    private final SpatialCapturePipeline pipeline;

    private BlockPos3i lastInteractedPos;
    private InteractableKind lastInteractedKind;
    private String lastInteractedBlockId;
    private int lastContainerId = -1;
    private int openTicks;
    private Map<String, Integer> lastSummary;

    public ContainerSyncTracker(SpatialCapturePipeline pipeline) {
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline");
    }

    public void recordInteraction(BlockPos3i pos, InteractableKind kind, String blockId) {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(blockId, "blockId");
        this.lastInteractedPos = pos;
        this.lastInteractedKind = kind;
        this.lastInteractedBlockId = blockId;
    }

    public void tick(Minecraft mc, long tick) {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) {
            return;
        }
        Screen screen = mc.gui.screen();
        if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) {
            if (lastContainerId != -1) {
                reset();
            }
            return;
        }
        AbstractContainerMenu menu = containerScreen.getMenu();
        if (menu == null || menu == player.inventoryMenu) {
            return;
        }
        if (menu.containerId != lastContainerId) {
            lastContainerId = menu.containerId;
            openTicks = 0;
            lastSummary = null;
            if (lastInteractedPos == null) {
                captureFallbackHit(mc, level);
            }
        }
        if (lastInteractedPos == null || lastInteractedKind == null || lastInteractedBlockId == null) {
            return;
        }
        Map<String, Integer> summary = summarizeContainer(menu, player.getInventory());
        if (openTicks == 0 && summary.isEmpty() && lastSummary == null) {
            openTicks++;
            return;
        }
        openTicks++;
        if (!summary.equals(lastSummary)) {
            lastSummary = summary;
            DimensionId dimension = new DimensionId(level.dimension().identifier().toString());
            pipeline.updateContainerSummary(
                dimension,
                lastInteractedPos,
                lastInteractedKind,
                lastInteractedBlockId,
                summary,
                tick
            );
        }
    }

    public void reset() {
        lastInteractedPos = null;
        lastInteractedKind = null;
        lastInteractedBlockId = null;
        lastContainerId = -1;
        openTicks = 0;
        lastSummary = null;
    }

    private void captureFallbackHit(Minecraft mc, ClientLevel level) {
        HitResult hit = mc.hitResult;
        if (!(hit instanceof BlockHitResult blockHit) || blockHit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        BlockState state = level.getBlockState(blockHit.getBlockPos());
        InteractableKind kind = BlockClassifier.interactableKind(state);
        if (BlockClassifier.isContainerKind(kind)) {
            lastInteractedPos = BlockClassifier.toBlockPos3i(blockHit.getBlockPos());
            lastInteractedKind = kind;
            lastInteractedBlockId = BlockClassifier.lookupBlockId(state);
        }
    }

    private static Map<String, Integer> summarizeContainer(AbstractContainerMenu menu, Inventory playerInventory) {
        TreeMap<String, Integer> counts = new TreeMap<>();
        for (Slot slot : menu.slots) {
            if (slot == null || slot.container == playerInventory) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            counts.merge(itemId, stack.getCount(), Integer::sum);
        }
        return Collections.unmodifiableMap(counts);
    }
}
