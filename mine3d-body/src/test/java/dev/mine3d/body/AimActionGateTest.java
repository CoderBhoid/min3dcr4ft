package dev.mine3d.body;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AimActionGateTest {
    @Test
    void aimConfigDefaultsAndValidation() {
        AimConfig defaults = AimConfig.defaults();
        assertTrue(defaults.enabled());
        assertEquals(4.5f, defaults.toleranceDegrees(), 1e-4f);
        assertEquals(1, defaults.settleTicksBeforeAct());
        assertEquals(3, defaults.postActHoldTicks());
        assertEquals(20.0f, defaults.maxLookStepDegrees(), 1e-4f);

        assertThrows(IllegalArgumentException.class, () -> new AimConfig(true, 0.0f, 1, 1, 10.0f));
        assertThrows(IllegalArgumentException.class, () -> new AimConfig(true, -1.0f, 1, 1, 10.0f));
        assertThrows(IllegalArgumentException.class, () -> new AimConfig(true, Float.NaN, 1, 1, 10.0f));
        assertThrows(IllegalArgumentException.class, () -> new AimConfig(true, Float.POSITIVE_INFINITY, 1, 1, 10.0f));
        assertThrows(IllegalArgumentException.class, () -> new AimConfig(true, 4.0f, -1, 1, 10.0f));
        assertThrows(IllegalArgumentException.class, () -> new AimConfig(true, 4.0f, 1, -1, 10.0f));
        assertThrows(IllegalArgumentException.class, () -> new AimConfig(true, 4.0f, 1, 1, -0.1f));
        assertThrows(IllegalArgumentException.class, () -> new AimConfig(true, 4.0f, 1, 1, Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> new AimConfig(true, 4.0f, 1, 1, Float.POSITIVE_INFINITY));

        AimConfig edge = new AimConfig(false, 0.5f, 0, 0, 0.0f);
        assertEquals(0, edge.settleTicksBeforeAct());
        assertEquals(0, edge.postActHoldTicks());
        assertEquals(0.0f, edge.maxLookStepDegrees(), 1e-4f);
    }

    @Test
    void neverActsWhileYawOrPitchErrorExceedsTolerance() {
        AimActionGate gate = new AimActionGate();
        AimConfig config = new AimConfig(true, 4.5f, 1, 2, 10.0f);

        AimDecision yawOff = gate.update("block:1,0,0", 170.0f, 0.0f, -170.0f, 0.0f, config);
        assertEquals(AimPhase.AIMING, yawOff.phase());
        assertFalse(yawOff.shouldAct());
        assertTrue(yawOff.holdingGaze());
        assertFalse(yawOff.postHoldActive());
        assertEquals(20.0f, yawOff.yawErrorDegrees(), 1e-4f);
        assertEquals(0.0f, yawOff.pitchErrorDegrees(), 1e-4f);
        assertEquals(-180.0f, yawOff.yaw(), 1e-4f);
        assertEquals(0, yawOff.settledTicks());

        AimDecision pitchOff = gate.update("block:1,0,0", -170.0f, 0.0f, -170.0f, 6.0f, config);
        assertEquals(AimPhase.AIMING, pitchOff.phase());
        assertFalse(pitchOff.shouldAct());
        assertTrue(pitchOff.holdingGaze());
        assertFalse(pitchOff.postHoldActive());
        assertEquals(0.0f, pitchOff.yawErrorDegrees(), 1e-4f);
        assertEquals(6.0f, pitchOff.pitchErrorDegrees(), 1e-4f);
        assertEquals(6.0f, pitchOff.pitch(), 1e-4f);
        assertEquals(0, pitchOff.settledTicks());
    }

    @Test
    void holdsExactSettleTicksThenActsOnceAndHonorsPostHold() {
        AimActionGate gate = new AimActionGate();
        AimConfig config = AimConfig.defaults();

        AimDecision settle = gate.update("block:2,0,0", 2.0f, -1.0f, 0.0f, 0.0f, config);
        assertEquals(AimPhase.SETTLE, settle.phase());
        assertFalse(settle.shouldAct());
        assertTrue(settle.holdingGaze());
        assertFalse(settle.postHoldActive());
        assertEquals(1, settle.settledTicks());
        assertFalse(gate.isActionFired());
        assertFalse(gate.isPostHoldActive());

        AimDecision act = gate.update("block:2,0,0", 0.0f, 0.0f, 0.0f, 0.0f, config);
        assertEquals(AimPhase.ACT_AND_SWING, act.phase());
        assertTrue(act.shouldAct());
        assertTrue(act.holdingGaze());
        assertFalse(act.postHoldActive());
        assertEquals(1, act.settledTicks());
        assertTrue(gate.isActionFired());
        assertFalse(gate.isPostHoldActive());

        for (int i = 0; i < 3; i++) {
            AimDecision hold = gate.update("block:2,0,0", 0.0f, 0.0f, 0.0f, 0.0f, config);
            assertEquals(AimPhase.POST_HOLD, hold.phase());
            assertFalse(hold.shouldAct());
            assertTrue(hold.holdingGaze());
            assertTrue(hold.postHoldActive());
            assertTrue(gate.isPostHoldActive());
        }

        AimDecision idle = gate.update("block:2,0,0", 0.0f, 0.0f, 0.0f, 0.0f, config);
        assertEquals(AimPhase.IDLE, idle.phase());
        assertFalse(idle.shouldAct());
        assertFalse(idle.holdingGaze());
        assertFalse(idle.postHoldActive());
        assertFalse(gate.isPostHoldActive());
        assertTrue(gate.isActionFired());
    }

    @Test
    void resetsSettleWhenKnockedOutOfToleranceDuringSettle() {
        AimActionGate gate = new AimActionGate();
        AimConfig config = new AimConfig(true, 4.5f, 2, 1, 20.0f);

        AimDecision s1 = gate.update("block:3,0,0", 0.0f, 0.0f, 1.0f, 0.0f, config);
        assertEquals(AimPhase.SETTLE, s1.phase());
        assertEquals(1, s1.settledTicks());

        AimDecision knocked = gate.update("block:3,0,0", 12.0f, 0.0f, 1.0f, 0.0f, config);
        assertEquals(AimPhase.AIMING, knocked.phase());
        assertEquals(0, knocked.settledTicks());
        assertFalse(knocked.shouldAct());

        AimDecision s1Again = gate.update("block:3,0,0", 1.0f, 0.0f, 1.0f, 0.0f, config);
        assertEquals(AimPhase.SETTLE, s1Again.phase());
        assertEquals(1, s1Again.settledTicks());
        assertFalse(s1Again.shouldAct());

        AimDecision s2 = gate.update("block:3,0,0", 1.0f, 0.0f, 1.0f, 0.0f, config);
        assertEquals(AimPhase.SETTLE, s2.phase());
        assertEquals(2, s2.settledTicks());
        assertFalse(s2.shouldAct());

        AimDecision act = gate.update("block:3,0,0", 1.0f, 0.0f, 1.0f, 0.0f, config);
        assertEquals(AimPhase.ACT_AND_SWING, act.phase());
        assertEquals(2, act.settledTicks());
        assertTrue(act.shouldAct());
    }

    @Test
    void respectsReadyToActDuringSettleWithoutFiring() {
        AimActionGate gate = new AimActionGate();
        AimConfig config = new AimConfig(true, 4.5f, 1, 1, 20.0f);

        AimDecision wait1 = gate.update("place:1,1,1", 0.0f, 0.0f, 0.0f, 0.0f, config, false);
        assertEquals(AimPhase.SETTLE, wait1.phase());
        assertFalse(wait1.shouldAct());
        assertEquals(1, wait1.settledTicks());

        AimDecision wait2 = gate.update("place:1,1,1", 0.0f, 0.0f, 0.0f, 0.0f, config, false);
        assertEquals(AimPhase.SETTLE, wait2.phase());
        assertFalse(wait2.shouldAct());
        assertEquals(1, wait2.settledTicks());

        AimDecision fire = gate.update("place:1,1,1", 0.0f, 0.0f, 0.0f, 0.0f, config, true);
        assertEquals(AimPhase.ACT_AND_SWING, fire.phase());
        assertTrue(fire.shouldAct());
        assertEquals(1, fire.settledTicks());

        AimActionGate zeroSettleGate = new AimActionGate();
        AimConfig zeroSettle = new AimConfig(true, 4.5f, 0, 0, 20.0f);
        AimDecision held = zeroSettleGate.update("place:2,1,1", 0.0f, 0.0f, 0.0f, 0.0f, zeroSettle, false);
        assertEquals(AimPhase.SETTLE, held.phase());
        assertFalse(held.shouldAct());
        assertEquals(0, held.settledTicks());

        AimDecision fired = zeroSettleGate.update("place:2,1,1", 0.0f, 0.0f, 0.0f, 0.0f, zeroSettle, true);
        assertEquals(AimPhase.ACT_AND_SWING, fired.phase());
        assertTrue(fired.shouldAct());
    }

    @Test
    void resetsCleanlyOnTargetChangeAndExplicitReset() {
        AimActionGate gate = new AimActionGate();
        AimConfig config = new AimConfig(true, 4.5f, 1, 2, 20.0f);

        gate.update("block:1,0,0", 0.0f, 0.0f, 0.0f, 0.0f, config);
        AimDecision firstAct = gate.update("block:1,0,0", 0.0f, 0.0f, 0.0f, 0.0f, config);
        assertEquals(AimPhase.ACT_AND_SWING, firstAct.phase());
        assertEquals("block:1,0,0", gate.activeTargetKey());

        AimDecision switched = gate.update("block:2,0,0", 0.0f, 0.0f, 0.0f, 0.0f, config);
        assertEquals(AimPhase.SETTLE, switched.phase());
        assertFalse(switched.shouldAct());
        assertFalse(gate.isActionFired());
        assertFalse(gate.isPostHoldActive());
        assertEquals("block:2,0,0", gate.activeTargetKey());
        assertEquals(1, switched.settledTicks());

        AimDecision secondAct = gate.update("block:2,0,0", 0.0f, 0.0f, 0.0f, 0.0f, config);
        assertEquals(AimPhase.ACT_AND_SWING, secondAct.phase());
        assertTrue(secondAct.shouldAct());

        gate.reset();
        assertEquals(AimPhase.IDLE, gate.phase());
        assertNull(gate.activeTargetKey());
        assertFalse(gate.isActionFired());
        assertFalse(gate.isPostHoldActive());
        assertEquals(0, gate.settledTicks());

        AimDecision reentered = gate.update("block:2,0,0", 0.0f, 0.0f, 0.0f, 0.0f, config);
        assertEquals(AimPhase.SETTLE, reentered.phase());
        assertFalse(reentered.shouldAct());
    }

    @Test
    void disabledConfigActsImmediatelyOncePerTarget() {
        AimActionGate gate = new AimActionGate();
        AimConfig disabled = new AimConfig(false, 4.5f, 3, 4, 15.0f);

        AimDecision notReady = gate.update("block:9,0,0", 0.0f, 0.0f, 60.0f, 30.0f, disabled, false);
        assertEquals(AimPhase.AIMING, notReady.phase());
        assertFalse(notReady.shouldAct());
        assertTrue(notReady.holdingGaze());
        assertFalse(notReady.postHoldActive());
        assertEquals(15.0f, notReady.yaw(), 1e-4f);
        assertEquals(15.0f, notReady.pitch(), 1e-4f);

        AimDecision fired = gate.update("block:9,0,0", 15.0f, 15.0f, 60.0f, 30.0f, disabled, true);
        assertEquals(AimPhase.ACT_AND_SWING, fired.phase());
        assertTrue(fired.shouldAct());
        assertTrue(fired.holdingGaze());
        assertFalse(fired.postHoldActive());
        assertEquals(60.0f, fired.yaw(), 1e-4f);
        assertEquals(30.0f, fired.pitch(), 1e-4f);

        AimDecision after = gate.update("block:9,0,0", 60.0f, 30.0f, 60.0f, 30.0f, disabled, true);
        assertEquals(AimPhase.IDLE, after.phase());
        assertFalse(after.shouldAct());
        assertFalse(after.holdingGaze());
        assertFalse(after.postHoldActive());

        AimDecision nextTarget = gate.update("block:10,0,0", 0.0f, 0.0f, -45.0f, 20.0f, disabled, true);
        assertEquals(AimPhase.ACT_AND_SWING, nextTarget.phase());
        assertTrue(nextTarget.shouldAct());
        assertEquals(-45.0f, nextTarget.yaw(), 1e-4f);
        assertEquals(20.0f, nextTarget.pitch(), 1e-4f);
    }

    @Test
    void rejectsNullArguments() {
        AimActionGate gate = new AimActionGate();
        AimConfig config = AimConfig.defaults();
        assertThrows(NullPointerException.class, () -> gate.update(null, 0.0f, 0.0f, 0.0f, 0.0f, config));
        assertThrows(NullPointerException.class, () -> gate.update("a", 0.0f, 0.0f, 0.0f, 0.0f, null));
    }
}
