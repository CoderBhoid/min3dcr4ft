package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StuckWatchdogTest {
    private static final BlockPos3i START = new BlockPos3i(0, 0, 0);
    private static final BlockPos3i TARGET = new BlockPos3i(10, 0, 0);

    @Test
    void emitsNudgeReplanAndExhaustedOnSchedule() {
        StuckWatchdog watchdog = new StuckWatchdog(2, 4, 2, 0.35);

        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.REPLAN, watchdog.update(START, TARGET));
        assertEquals(1, watchdog.replanCount());

        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.REPLAN, watchdog.update(START, TARGET));
        assertEquals(2, watchdog.replanCount());

        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.EXHAUSTED, watchdog.update(START, TARGET));
        assertEquals(2, watchdog.replanCount());
    }

    @Test
    void resetsStallTimerOnSufficientProgress() {
        StuckWatchdog watchdog = new StuckWatchdog(2, 4, 3, 0.35);

        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));

        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(new BlockPos3i(1, 0, 0), TARGET));
        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(new BlockPos3i(1, 0, 0), TARGET));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(new BlockPos3i(1, 0, 0), TARGET));
        assertEquals(0, watchdog.replanCount());
    }

    @Test
    void resetClearsReplanCountWhileResetForNewWaypointPreservesIt() {
        StuckWatchdog watchdog = new StuckWatchdog(1, 2, 2, 0.35);

        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));
        assertEquals(StuckWatchdog.Action.REPLAN, watchdog.update(START, TARGET));
        assertEquals(1, watchdog.replanCount());

        BlockPos3i alternate = new BlockPos3i(0, 0, 5);
        watchdog.resetForNewWaypoint(alternate);
        assertEquals(1, watchdog.replanCount());
        assertEquals(StuckWatchdog.Action.NONE, watchdog.update(START, alternate));
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, alternate));
        assertEquals(StuckWatchdog.Action.REPLAN, watchdog.update(START, alternate));
        assertEquals(2, watchdog.replanCount());

        watchdog.reset();
        assertEquals(0, watchdog.replanCount());
    }

    @Test
    void defaultsMatchSpecifiedValues() {
        StuckWatchdog watchdog = StuckWatchdog.defaults();
        assertEquals(0, watchdog.replanCount());

        for (int i = 0; i < 20; i++) {
            assertEquals(StuckWatchdog.Action.NONE, watchdog.update(START, TARGET));
        }
        assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));
        for (int i = 0; i < 19; i++) {
            assertEquals(StuckWatchdog.Action.NUDGE, watchdog.update(START, TARGET));
        }
        assertEquals(StuckWatchdog.Action.REPLAN, watchdog.update(START, TARGET));
        assertEquals(1, watchdog.replanCount());
    }
}
