package dev.mine3d.bridge.runtime;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatSafetyGuardTest {
    @Test
    void acceptsPlainMessagesAndRejectsBlankOrOversized() {
        ChatSafetyGuard guard = new ChatSafetyGuard(16, Set.of());

        ChatSafetyGuard.ValidationResult ok = guard.validate("  hello world  ");
        assertTrue(ok.allowed());
        assertEquals("hello world", ok.sanitized());

        assertFalse(guard.validate(null).allowed());
        assertFalse(guard.validate("").allowed());
        assertFalse(guard.validate("   ").allowed());
        assertFalse(guard.validate("12345678901234567").allowed());
    }

    @Test
    void rejectsNewlinesAndControlCharacters() {
        ChatSafetyGuard guard = new ChatSafetyGuard(64, Set.of());

        assertFalse(guard.validate("hello\n/op steve").allowed());
        assertFalse(guard.validate("hello\rworld").allowed());
        assertFalse(guard.validate("hello\u0000world").allowed());
        assertFalse(guard.validate("hello\u0007world").allowed());
        assertFalse(guard.validate("hello\tworld").allowed());
        assertFalse(guard.validate("hello\u007fworld").allowed());
    }

    @Test
    void blocksSlashCommandsUnlessAllowlisted() {
        ChatSafetyGuard defaultGuard = new ChatSafetyGuard(64, Set.of());
        assertFalse(defaultGuard.validate("/op steve").allowed());
        assertFalse(defaultGuard.validate("/say hi").allowed());

        ChatSafetyGuard allowlistGuard = new ChatSafetyGuard(64, Set.of("SAY", "/tell"));
        ChatSafetyGuard.ValidationResult say = allowlistGuard.validate("/say hello");
        assertTrue(say.allowed());
        assertEquals("/say hello", say.sanitized());

        ChatSafetyGuard.ValidationResult tell = allowlistGuard.validate("/TELL alex hi");
        assertTrue(tell.allowed());
        assertEquals("/TELL alex hi", tell.sanitized());

        assertFalse(allowlistGuard.validate("/gamemode creative").allowed());
        assertFalse(allowlistGuard.validate("/").allowed());
    }

    @Test
    void enforcesCooldownOnNonSlashMessagesAndBypassesAllowlistedCommands() {
        AtomicLong nowMs = new AtomicLong(0L);
        ChatSafetyGuard guard = new ChatSafetyGuard(64, Set.of("say"), 1500L, nowMs::get);

        assertTrue(guard.validate("/say warmup").allowed());

        ChatSafetyGuard.ValidationResult first = guard.validate("first");
        assertTrue(first.allowed());
        assertEquals("first", first.sanitized());

        assertFalse(guard.validate("   ").allowed());
        assertFalse(guard.validate("/op steve").allowed());
        assertTrue(guard.validate("/say status").allowed());

        nowMs.set(500L);
        ChatSafetyGuard.ValidationResult tooSoon = guard.validate("second");
        assertFalse(tooSoon.allowed());
        assertEquals("Chat cooldown active (1000ms remaining)", tooSoon.reason());

        nowMs.set(1499L);
        ChatSafetyGuard.ValidationResult stillSoon = guard.validate("second");
        assertFalse(stillSoon.allowed());
        assertEquals("Chat cooldown active (1ms remaining)", stillSoon.reason());

        nowMs.set(1500L);
        assertTrue(guard.validate("second").allowed());

        nowMs.set(2000L);
        assertFalse(guard.validate("third").allowed());

        assertThrows(IllegalArgumentException.class, () -> new ChatSafetyGuard(64, Set.of(), -1L));
    }

    @Test
    void rejectedMessageDoesNotStartCooldown() {
        AtomicLong nowMs = new AtomicLong(0L);
        ChatSafetyGuard guard = new ChatSafetyGuard(8, Set.of(), 1500L, nowMs::get);

        assertFalse(guard.validate("this message is too long").allowed());
        assertFalse(guard.validate("bad\nline").allowed());
        assertTrue(guard.validate("ok").allowed());
        assertFalse(guard.validate("next").allowed());
    }
}
