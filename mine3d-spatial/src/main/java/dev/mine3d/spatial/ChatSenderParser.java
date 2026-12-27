package dev.mine3d.spatial;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ChatSenderParser {
    private static final String USERNAME = "([A-Za-z0-9_]{1,16})";
    private static final Pattern ANGLE_PATTERN = Pattern.compile("^<" + USERNAME + ">\\s+(.+)$", Pattern.DOTALL);
    private static final Pattern TAGGED_COLON_PATTERN = Pattern.compile("^\\[[^\\]\\r\\n]+\\]\\s+" + USERNAME + ":\\s+(.+)$", Pattern.DOTALL);
    private static final Pattern WHISPER_PATTERN = Pattern.compile("^" + USERNAME + "\\s+whispers to you:\\s+(.+)$", Pattern.DOTALL);
    private static final Pattern COLON_PATTERN = Pattern.compile("^" + USERNAME + ":\\s+(.+)$", Pattern.DOTALL);
    private static final Pattern[] PATTERNS = {
        ANGLE_PATTERN,
        TAGGED_COLON_PATTERN,
        WHISPER_PATTERN,
        COLON_PATTERN
    };

    private ChatSenderParser() {
    }

    public record ParsedChat(String sender, String text, boolean isSelf) {
        public ParsedChat {
            Objects.requireNonNull(sender, "sender");
            Objects.requireNonNull(text, "text");
        }
    }

    public static ParsedChat parseGameMessage(String rawText, String selfName) {
        if (rawText == null) {
            return new ParsedChat("game", "", false);
        }
        String sanitizedRaw = rawText.trim();
        if (sanitizedRaw.isEmpty()) {
            return new ParsedChat("game", "", false);
        }
        for (Pattern pattern : PATTERNS) {
            Matcher matcher = pattern.matcher(sanitizedRaw);
            if (matcher.matches()) {
                String sender = matcher.group(1);
                String text = matcher.group(2).trim();
                boolean isSelf = selfName != null && !selfName.isBlank() && sender.equalsIgnoreCase(selfName);
                return new ParsedChat(sender, text, isSelf);
            }
        }
        return new ParsedChat("game", sanitizedRaw, false);
    }
}
