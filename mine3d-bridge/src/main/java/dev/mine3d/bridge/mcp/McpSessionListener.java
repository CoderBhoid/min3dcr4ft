package dev.mine3d.bridge.mcp;

public interface McpSessionListener {
    McpSessionListener NO_OP = new McpSessionListener() {
        @Override
        public void onSessionActive() {
        }

        @Override
        public void onNoActiveSessions() {
        }
    };

    void onSessionActive();

    void onNoActiveSessions();
}
