package dev.mine3d.bridge.runtime;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class SessionFocusController {
    private static final String DISABLE_NOTICE =
        "[Mine3D] pauseOnLostFocus disabled while MCP session is active.";

    private final boolean autoDisableEnabled;
    private final BooleanSupplier getter;
    private final Consumer<Boolean> setter;
    private final Consumer<String> notice;
    private boolean overriding;
    private boolean originalValue;

    public SessionFocusController(
        boolean autoDisableEnabled,
        BooleanSupplier getter,
        Consumer<Boolean> setter,
        Consumer<String> notice
    ) {
        this.autoDisableEnabled = autoDisableEnabled;
        this.getter = Objects.requireNonNull(getter, "getter");
        this.setter = Objects.requireNonNull(setter, "setter");
        this.notice = Objects.requireNonNull(notice, "notice");
    }

    public synchronized void onSessionActivated() {
        if (!autoDisableEnabled || overriding) {
            return;
        }
        boolean current = getter.getAsBoolean();
        if (current) {
            originalValue = true;
            overriding = true;
            setter.accept(false);
            notice.accept(DISABLE_NOTICE);
        }
    }

    public synchronized void onAllSessionsEndedOrDisconnect() {
        if (!overriding) {
            return;
        }
        setter.accept(originalValue);
        overriding = false;
    }

    public synchronized boolean isOverriding() {
        return overriding;
    }
}
