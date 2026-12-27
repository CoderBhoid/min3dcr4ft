package dev.mine3d.spatial;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChatSenderParserTest {
    @Test
    void parsesStandardPlayerChatFormatsAndMatchesSelfCaseInsensitively() {
        assertEquals(
            new ChatSenderParser.ParsedChat("Steve", "hello there", false),
            ChatSenderParser.parseGameMessage("<Steve> hello there", "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("alex", "heading north", true),
            ChatSenderParser.parseGameMessage("<alex> heading north", "ALEX")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("Builder_99", "bridge is ready", false),
            ChatSenderParser.parseGameMessage("[VIP] Builder_99: bridge is ready", "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("Alex", "done", true),
            ChatSenderParser.parseGameMessage("[Mod] Alex: done", "alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("Sam", "watch behind you", false),
            ChatSenderParser.parseGameMessage("Sam: watch behind you", "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("Alex", "ping", true),
            ChatSenderParser.parseGameMessage("Alex: ping", "alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("Eve_1", "meet at spawn", false),
            ChatSenderParser.parseGameMessage("Eve_1 whispers to you: meet at spawn", "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("alex", "note to self", true),
            ChatSenderParser.parseGameMessage("alex whispers to you: note to self", "Alex")
        );
    }

    @Test
    void fallsBackToGameForSystemMessagesInvalidUsernamesAndNull() {
        assertEquals(
            new ChatSenderParser.ParsedChat("game", "Set own game mode to Survival Mode", false),
            ChatSenderParser.parseGameMessage("Set own game mode to Survival Mode", "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("game", "[Server thread] Saving chunks", false),
            ChatSenderParser.parseGameMessage("[Server thread] Saving chunks", "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("game", "[Server thread/INFO]: Done", false),
            ChatSenderParser.parseGameMessage("[Server thread/INFO]: Done", "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("game", "<bad-name> nope", false),
            ChatSenderParser.parseGameMessage("<bad-name> nope", "bad-name")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("game", "username_too_long_1: hi", false),
            ChatSenderParser.parseGameMessage("username_too_long_1: hi", "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("game", "", false),
            ChatSenderParser.parseGameMessage(null, "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("game", "", false),
            ChatSenderParser.parseGameMessage("   ", "Alex")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("Alex", "hi", false),
            ChatSenderParser.parseGameMessage("<Alex> hi", "   ")
        );
        assertEquals(
            new ChatSenderParser.ParsedChat("Alex", "hi", false),
            ChatSenderParser.parseGameMessage("<Alex> hi", null)
        );
    }
}
