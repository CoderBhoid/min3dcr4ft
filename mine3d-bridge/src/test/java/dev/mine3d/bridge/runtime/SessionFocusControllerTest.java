package dev.mine3d.bridge.runtime;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionFocusControllerTest {
    @Test
    void disablesTrueOnceRestoresOnCloseAndRearms() {
        AtomicBoolean pauseOnLostFocus = new AtomicBoolean(true);
        List<Boolean> writes = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        SessionFocusController controller = new SessionFocusController(
            true,
            pauseOnLostFocus::get,
            val -> {
                writes.add(val);
                pauseOnLostFocus.set(val);
            },
            notices::add
        );

        controller.onSessionActivated();
        assertTrue(controller.isOverriding());
        assertFalse(pauseOnLostFocus.get());
        assertEquals(List.of(false), writes);
        assertEquals(List.of("[Mine3D] pauseOnLostFocus disabled while MCP session is active."), notices);

        controller.onSessionActivated();
        assertEquals(List.of(false), writes);
        assertEquals(1, notices.size());

        controller.onAllSessionsEndedOrDisconnect();
        assertFalse(controller.isOverriding());
        assertTrue(pauseOnLostFocus.get());
        assertEquals(List.of(false, true), writes);

        controller.onAllSessionsEndedOrDisconnect();
        assertEquals(List.of(false, true), writes);

        controller.onSessionActivated();
        assertTrue(controller.isOverriding());
        assertFalse(pauseOnLostFocus.get());
        assertEquals(2, notices.size());
    }

    @Test
    void preservesUserFalseAndRespectsDisabledAutoToggle() {
        AtomicBoolean userFalse = new AtomicBoolean(false);
        List<Boolean> writes = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        SessionFocusController preserving = new SessionFocusController(
            true,
            userFalse::get,
            val -> {
                writes.add(val);
                userFalse.set(val);
            },
            notices::add
        );

        preserving.onSessionActivated();
        assertFalse(preserving.isOverriding());
        preserving.onAllSessionsEndedOrDisconnect();
        assertFalse(userFalse.get());
        assertTrue(writes.isEmpty());
        assertTrue(notices.isEmpty());

        AtomicBoolean userTrue = new AtomicBoolean(true);
        SessionFocusController disabled = new SessionFocusController(
            false,
            userTrue::get,
            val -> {
                writes.add(val);
                userTrue.set(val);
            },
            notices::add
        );

        disabled.onSessionActivated();
        assertFalse(disabled.isOverriding());
        assertTrue(userTrue.get());
        assertTrue(writes.isEmpty());
        assertTrue(notices.isEmpty());
    }
}
