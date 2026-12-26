package dev.mine3d.body;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmoothLookControllerTest {
    @ParameterizedTest
    @CsvSource({
        "0.0, 0.0",
        "179.5, 179.5",
        "-180.0, -180.0",
        "180.0, -180.0",
        "190.0, -170.0",
        "-190.0, 170.0",
        "540.0, -180.0",
        "-540.0, -180.0",
        "360.0, 0.0",
        "-360.0, 0.0"
    })
    void wrapDegreesNormalizesToHalfOpenRange(float input, float expected) {
        float wrapped = SmoothLookController.wrapDegrees(input);
        assertEquals(expected, wrapped, 1e-4f);
        assertTrue(wrapped >= -180.0f && wrapped < 180.0f);
    }

    @Test
    void stepYawUsesShortestArcAcrossSeam() {
        assertEquals(-175.0f, SmoothLookController.stepYaw(170.0f, -170.0f, 15.0f), 1e-4f);
        assertEquals(175.0f, SmoothLookController.stepYaw(-170.0f, 170.0f, 15.0f), 1e-4f);
        assertEquals(-170.0f, SmoothLookController.stepYaw(170.0f, -170.0f, 25.0f), 1e-4f);
        assertEquals(170.0f, SmoothLookController.stepYaw(-170.0f, 170.0f, 25.0f), 1e-4f);
        assertEquals(45.0f, SmoothLookController.stepYaw(30.0f, 90.0f, 15.0f), 1e-4f);
    }

    @Test
    void stepPitchClampsRangeAndRespectsStepLimit() {
        assertEquals(15.0f, SmoothLookController.stepPitch(0.0f, 60.0f, 15.0f), 1e-4f);
        assertEquals(-15.0f, SmoothLookController.stepPitch(0.0f, -60.0f, 15.0f), 1e-4f);
        assertEquals(90.0f, SmoothLookController.stepPitch(85.0f, 140.0f, 20.0f), 1e-4f);
        assertEquals(-90.0f, SmoothLookController.stepPitch(-85.0f, -140.0f, 20.0f), 1e-4f);
        assertEquals(30.0f, SmoothLookController.stepPitch(20.0f, 30.0f, 20.0f), 1e-4f);
    }

    @Test
    void yawTowardMatchesMinecraftCardinalConvention() {
        assertEquals(0.0f, SmoothLookController.yawToward(0.0, 1.0), 1e-4f);
        assertEquals(90.0f, SmoothLookController.yawToward(-1.0, 0.0), 1e-4f);
        assertEquals(0.0f, SmoothLookController.wrapDegrees(SmoothLookController.yawToward(0.0, -1.0) - 180.0f), 1e-4f);
        assertEquals(-90.0f, SmoothLookController.yawToward(1.0, 0.0), 1e-4f);
        assertEquals(0.0f, SmoothLookController.yawToward(0.0, 0.0), 1e-4f);
    }

    @Test
    void pitchTowardClampsAndComputesVerticalAngle() {
        assertEquals(0.0f, SmoothLookController.pitchToward(1.0, 0.0, 0.0), 1e-4f);
        assertEquals(-45.0f, SmoothLookController.pitchToward(1.0, 1.0, 0.0), 1e-4f);
        assertEquals(45.0f, SmoothLookController.pitchToward(0.0, -1.0, 1.0), 1e-4f);
        assertEquals(-90.0f, SmoothLookController.pitchToward(0.0, 5.0, 0.0), 1e-4f);
        assertEquals(90.0f, SmoothLookController.pitchToward(0.0, -5.0, 0.0), 1e-4f);
        assertEquals(0.0f, SmoothLookController.pitchToward(0.0, 0.0, 0.0), 1e-4f);
    }
}
