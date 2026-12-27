package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BridgeControllerTest {
    private static final BlockPos3i FOOTHOLD = new BlockPos3i(0, -1, 0);
    private static final BlockPos3i TARGET = new BlockPos3i(1, -1, 0); // +X -> travelYaw = -90, ninjaYaw = +45, safeYaw = +90
    private static final AimConfig FAST_AIM = new AimConfig(true, 4.5f, 1, 2, 180.0f);

    private static BridgeController.BridgeTickInput input(
        BridgeMode mode,
        double posX,
        float currentYaw,
        float currentPitch,
        boolean isSneaking,
        boolean targetSolidNow,
        boolean supportSolidNow,
        boolean losClearNow,
        boolean hasBridgeBlock,
        int jitterTicks
    ) {
        return new BridgeController.BridgeTickInput(
            FOOTHOLD,
            TARGET,
            mode,
            posX,
            0.0,
            0.5,
            currentYaw,
            currentPitch,
            true,
            isSneaking,
            targetSolidNow,
            supportSolidNow,
            losClearNow,
            hasBridgeBlock,
            FAST_AIM,
            jitterTicks
        );
    }

    @Test
    void ninjaAlignsUncrouchesAtCenterSneaksAtEdgeAndStopsAtLedge() {
        BridgeController controller = new BridgeController();

        // Unaligned at center -> hold sneak, zero motion, rotate toward +45
        BridgeController.BridgeTickOutput aligning = controller.tick(
            input(BridgeMode.NINJA, 0.5, -90.0f, 0.0f, true, false, true, false, true, 1)
        );
        assertEquals("ALIGNING", aligning.phase());
        assertTrue(aligning.intent().sneak());
        assertFalse(aligning.intent().backward());
        assertFalse(aligning.intent().left());
        assertEquals(45.0f, aligning.aim().yaw(), 1e-3f);
        assertFalse(aligning.shouldPlaceBlock());

        // Aligned at center (progress = 0.0 < 0.12) -> uncrouch, backpedal diagonally
        BridgeController.BridgeTickOutput fast = controller.tick(
            input(BridgeMode.NINJA, 0.5, 45.0f, aligning.aim().pitch(), true, false, true, false, true, 1)
        );
        assertEquals("BACKPEDAL_FAST", fast.phase());
        assertFalse(fast.intent().sneak());
        assertTrue(fast.intent().backward());
        assertTrue(fast.intent().left());
        assertFalse(fast.shouldPlaceBlock());

        // Past progress 0.12 -> always sneak!
        BridgeController.BridgeTickOutput edge = controller.tick(
            input(BridgeMode.NINJA, 0.65, 45.0f, fast.aim().pitch(), false, false, true, false, true, 1)
        );
        assertTrue(edge.intent().sneak());
        assertTrue(edge.intent().backward());
        assertTrue(edge.intent().left());
        assertFalse(edge.shouldPlaceBlock());

        // At ledge (progress >= 0.66) -> stop moving and hold sneak
        BridgeController.BridgeTickOutput stopped = controller.tick(
            input(BridgeMode.NINJA, 1.18, 45.0f, edge.aim().pitch(), true, false, true, false, true, 1)
        );
        assertTrue(stopped.intent().sneak());
        assertFalse(stopped.intent().backward());
        assertFalse(stopped.intent().left());
        assertTrue(stopped.holdingEdge());
        assertFalse(stopped.shouldPlaceBlock());
    }

    @Test
    void ninjaNeverPlacesUnlessSneakingEdgeLosSupportAndAimSettled() {
        BridgeController controller = new BridgeController();
        float ninjaYaw = 45.0f;

        // First compute exact target pitch at progress = 0.55 (posX = 1.05)
        BridgeController.BridgeTickOutput probe = controller.tick(
            input(BridgeMode.NINJA, 1.05, ninjaYaw, 70.0f, true, false, true, true, true, 1)
        );
        float pitch = probe.aim().pitch();
        controller.reset();

        // Not sneaking -> never place
        BridgeController.BridgeTickOutput noSneak = controller.tick(
            input(BridgeMode.NINJA, 1.05, ninjaYaw, pitch, false, false, true, true, true, 1)
        );
        assertFalse(noSneak.shouldPlaceBlock());
        assertTrue(noSneak.intent().sneak());

        // progress < 0.50 (posX = 0.90 -> progress = 0.40) -> never place
        controller.reset();
        BridgeController.BridgeTickOutput tooEarly = controller.tick(
            input(BridgeMode.NINJA, 0.90, ninjaYaw, pitch, true, false, true, true, true, 1)
        );
        assertFalse(tooEarly.shouldPlaceBlock());

        // !losClearNow -> never place
        controller.reset();
        BridgeController.BridgeTickOutput noLos = controller.tick(
            input(BridgeMode.NINJA, 1.05, ninjaYaw, pitch, true, false, true, false, true, 1)
        );
        assertFalse(noLos.shouldPlaceBlock());

        // !supportSolidNow -> never place
        controller.reset();
        BridgeController.BridgeTickOutput noSupport = controller.tick(
            input(BridgeMode.NINJA, 1.05, ninjaYaw, pitch, true, false, false, true, true, 1)
        );
        assertFalse(noSupport.shouldPlaceBlock());

        // All preconditions true: tick 1 settles (settleTicksBeforeAct = 1), tick 2 fires!
        controller.reset();
        BridgeController.BridgeTickOutput settle = controller.tick(
            input(BridgeMode.NINJA, 1.05, ninjaYaw, pitch, true, false, true, true, true, 1)
        );
        assertFalse(settle.shouldPlaceBlock());

        BridgeController.BridgeTickOutput place = controller.tick(
            input(BridgeMode.NINJA, 1.05, ninjaYaw, pitch, true, false, true, true, true, 1)
        );
        assertTrue(place.shouldPlaceBlock());
        assertTrue(place.intent().sneak());
        assertTrue(place.aim().shouldAct());
    }

    @Test
    void safeSneakHoldsSneakContinuouslyAtOppositeYaw() {
        BridgeController controller = new BridgeController();

        BridgeController.BridgeTickOutput aligning = controller.tick(
            input(BridgeMode.SAFE_SNEAK, 0.5, 0.0f, 0.0f, true, false, true, false, true, 0)
        );
        assertEquals("ALIGNING", aligning.phase());
        assertEquals(90.0f, aligning.aim().yaw(), 1e-3f);
        assertTrue(aligning.intent().sneak());
        assertFalse(aligning.intent().backward());

        BridgeController.BridgeTickOutput back = controller.tick(
            input(BridgeMode.SAFE_SNEAK, 0.5, 90.0f, aligning.aim().pitch(), true, false, true, false, true, 0)
        );
        assertEquals("BACKPEDAL_SAFE", back.phase());
        assertTrue(back.intent().sneak());
        assertTrue(back.intent().backward());
        assertFalse(back.intent().left());
    }

    @Test
    void outOfBlocksHoldsSneakWithZeroMotion() {
        BridgeController controller = new BridgeController();
        BridgeController.BridgeTickOutput out = controller.tick(
            input(BridgeMode.NINJA, 0.8, 45.0f, 75.0f, false, false, true, true, false, 1)
        );
        assertTrue(out.outOfBlocks());
        assertTrue(out.intent().sneak());
        assertFalse(out.intent().forward());
        assertFalse(out.intent().backward());
        assertFalse(out.intent().left());
        assertFalse(out.intent().right());
        assertFalse(out.shouldPlaceBlock());
        assertEquals("OUT_OF_BLOCKS", out.phase());
    }

    @Test
    void targetSolidNowWaitsJitterTicksBeforeCompleting() {
        BridgeController controller = new BridgeController();

        BridgeController.BridgeTickOutput w1 = controller.tick(
            input(BridgeMode.NINJA, 1.15, 45.0f, 75.0f, true, true, true, true, true, 2)
        );
        assertFalse(w1.stepCompleted());
        assertTrue(w1.intent().sneak());

        BridgeController.BridgeTickOutput w2 = controller.tick(
            input(BridgeMode.SAFE_SNEAK, 1.15, 90.0f, 75.0f, true, true, true, true, true, 2)
        );
        assertFalse(w2.stepCompleted());
        assertTrue(w2.intent().sneak());

        BridgeController.BridgeTickOutput done = controller.tick(
            input(BridgeMode.NINJA, 1.15, 45.0f, 75.0f, true, true, true, true, true, 2)
        );
        assertTrue(done.stepCompleted());
        assertEquals("STEP_COMPLETE", done.phase());
        assertFalse(done.intent().sneak());
    }
}
