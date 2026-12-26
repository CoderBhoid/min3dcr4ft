package dev.mine3d.bridge.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.mine3d.bridge.runtime.Mine3DWorldBridge;
import dev.mine3d.bridge.spi.AddonRegistry;
import dev.mine3d.bridge.spi.Mine3DActionAddon;
import dev.mine3d.bridge.spi.Mine3DDecisionHook;
import dev.mine3d.bridge.spi.Mine3DSensorAddon;
import dev.mine3d.bridge.spi.ToolDescriptor;
import dev.mine3d.bridge.spi.ToolResult;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class EmbeddedMcpServer implements AutoCloseable {
    private static final String PROTOCOL_VERSION = "2025-03-26";
    private static final String SERVER_NAME = "mine3d";
    private static final String SERVER_VERSION = "0.1.0";
    private static final String SESSION_HEADER = "Mcp-Session-Id";
    private static final long SSE_POLL_MS = 250L;
    private static final long SSE_KEEPALIVE_MS = 15_000L;

    private final McpServerConfig config;
    private final AddonRegistry registry;
    private final Mine3DWorldBridge worldBridge;
    private final SseEventHub sseHub;
    private final McpSessionListener sessionListener;
    private final RateLimiter rateLimiter;
    private final ConcurrentHashMap<String, Instant> sessions = new ConcurrentHashMap<>();
    private final Object sessionLock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(false);

    private boolean activeNotified;
    private HttpServer httpServer;
    private ExecutorService executor;

    public EmbeddedMcpServer(
        McpServerConfig config,
        AddonRegistry registry,
        Mine3DWorldBridge worldBridge,
        SseEventHub sseHub
    ) {
        this(config, registry, worldBridge, sseHub, McpSessionListener.NO_OP);
    }

    public EmbeddedMcpServer(
        McpServerConfig config,
        AddonRegistry registry,
        Mine3DWorldBridge worldBridge,
        SseEventHub sseHub,
        McpSessionListener sessionListener
    ) {
        this.config = Objects.requireNonNull(config, "config");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.worldBridge = Objects.requireNonNull(worldBridge, "worldBridge");
        this.sseHub = Objects.requireNonNull(sseHub, "sseHub");
        this.sessionListener = sessionListener == null ? McpSessionListener.NO_OP : sessionListener;
        this.rateLimiter = new RateLimiter(config.maxRequestsPerSecond());
    }

    public synchronized void start() {
        if (running.get()) {
            throw new IllegalStateException("EmbeddedMcpServer is already running");
        }
        String bindHost = config.host();
        if (bindHost.startsWith("[") && bindHost.endsWith("]")) {
            bindHost = bindHost.substring(1, bindHost.length() - 1);
        }
        try {
            httpServer = HttpServer.create(new InetSocketAddress(bindHost, config.port()), 0);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to bind MCP server on " + config.host() + ":" + config.port(), e);
        }
        executor = Executors.newVirtualThreadPerTaskExecutor();
        httpServer.setExecutor(executor);
        httpServer.createContext("/health", this::handleHealth);
        httpServer.createContext("/mcp", this::handleMcp);
        httpServer.createContext("/mcp/sse", this::handleSse);
        running.set(true);
        httpServer.start();
    }

    public int boundPort() {
        HttpServer server = httpServer;
        if (server == null) {
            throw new IllegalStateException("Server has not been started");
        }
        return server.getAddress().getPort();
    }

    public boolean isRunning() {
        return running.get();
    }

    public int activeSessionCount() {
        return sessions.size();
    }

    public void sweepIdleSessions() {
        Duration maxIdle = Duration.ofSeconds(config.sessionIdleSeconds());
        Instant now = Instant.now();
        boolean becameIdle = false;
        synchronized (sessionLock) {
            Iterator<Map.Entry<String, Instant>> it = sessions.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Instant> entry = it.next();
                if (Duration.between(entry.getValue(), now).compareTo(maxIdle) > 0) {
                    it.remove();
                }
            }
            if (sessions.isEmpty() && activeNotified) {
                activeNotified = false;
                becameIdle = true;
            }
        }
        if (becameIdle) {
            sessionListener.onNoActiveSessions();
        }
    }

    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        sseHub.closeAll();
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            try {
                executor.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            executor = null;
        }
        boolean becameIdle = false;
        synchronized (sessionLock) {
            sessions.clear();
            if (activeNotified) {
                activeNotified = false;
                becameIdle = true;
            }
        }
        if (becameIdle) {
            sessionListener.onNoActiveSessions();
        }
    }

    @Override
    public void close() {
        stop();
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            JsonObject payload = new JsonObject();
            payload.addProperty("ok", true);
            payload.addProperty("worldReady", worldBridge.isWorldReady());
            payload.addProperty("activeSessions", sessions.size());
            payload.addProperty("port", boundPort());
            writeJson(exchange, 200, payload);
        }
    }

    private void handleMcp(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod().toUpperCase();
        if ("GET".equals(method)) {
            String accept = Optional.ofNullable(exchange.getRequestHeaders().getFirst("Accept")).orElse("");
            if (accept.contains("text/event-stream")) {
                handleSse(exchange);
            } else {
                try (exchange) {
                    exchange.sendResponseHeaders(405, -1);
                }
            }
            return;
        }
        try (exchange) {
            switch (method) {
                case "POST" -> handleMcpPost(exchange);
                case "DELETE" -> handleMcpDelete(exchange);
                default -> exchange.sendResponseHeaders(405, -1);
            }
        }
    }

    private void handleMcpPost(HttpExchange exchange) throws IOException {
        if (!rateLimiter.tryAcquire()) {
            writeJson(exchange, 429, jsonRpcError(null, -32029, "Rate limit exceeded"));
            return;
        }
        String rawBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonObject request;
        try {
            JsonElement parsed = JsonParser.parseString(rawBody);
            if (!parsed.isJsonObject()) {
                writeJson(exchange, 400, jsonRpcError(null, -32700, "Invalid JSON-RPC request"));
                return;
            }
            request = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            writeJson(exchange, 400, jsonRpcError(null, -32700, "Malformed JSON"));
            return;
        }

        JsonElement id = request.has("id") ? request.get("id") : null;
        String rpcMethod = request.has("method") && request.get("method").isJsonPrimitive()
            ? request.get("method").getAsString()
            : null;
        if (rpcMethod == null) {
            writeJson(exchange, 400, jsonRpcError(id, -32600, "Missing method"));
            return;
        }
        if (id == null || id.isJsonNull()) {
            touchSession(exchange);
            exchange.sendResponseHeaders(202, -1);
            return;
        }

        JsonObject params = request.has("params") && request.get("params").isJsonObject()
            ? request.getAsJsonObject("params")
            : new JsonObject();

        switch (rpcMethod) {
            case "initialize" -> {
                String sessionId = createSession();
                exchange.getResponseHeaders().set(SESSION_HEADER, sessionId);
                writeJson(exchange, 200, jsonRpcResult(id, buildInitializeResult()));
            }
            case "ping" -> {
                touchSession(exchange);
                writeJson(exchange, 200, jsonRpcResult(id, new JsonObject()));
            }
            case "tools/list" -> {
                touchSession(exchange);
                writeJson(exchange, 200, jsonRpcResult(id, buildToolsListResult()));
            }
            case "tools/call" -> {
                touchSession(exchange);
                writeJson(exchange, 200, handleToolsCall(id, params));
            }
            default -> writeJson(exchange, 200, jsonRpcError(id, -32601, "Method not found: " + rpcMethod));
        }
    }

    private void handleMcpDelete(HttpExchange exchange) throws IOException {
        String sessionId = exchange.getRequestHeaders().getFirst(SESSION_HEADER);
        if (sessionId != null) {
            removeSession(sessionId);
        }
        exchange.sendResponseHeaders(204, -1);
    }

    private void handleSse(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-cache");
            exchange.getResponseHeaders().set("Connection", "keep-alive");
            exchange.sendResponseHeaders(200, 0);

            OutputStream out = exchange.getResponseBody();
            writeSseChunk(out, "event: ready\ndata: {\"ok\":true}\n\n");
            long lastWriteMs = System.currentTimeMillis();

            try (SseEventHub.Subscription subscription = sseHub.subscribe()) {
                while (running.get() && !subscription.isClosed()) {
                    String payload = subscription.poll(SSE_POLL_MS, TimeUnit.MILLISECONDS);
                    if (payload != null) {
                        writeSseChunk(out, "event: world_event\ndata: " + payload + "\n\n");
                        lastWriteMs = System.currentTimeMillis();
                    } else if (System.currentTimeMillis() - lastWriteMs >= SSE_KEEPALIVE_MS) {
                        writeSseChunk(out, ": keepalive\n\n");
                        lastWriteMs = System.currentTimeMillis();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
            }
        }
    }

    private JsonObject handleToolsCall(JsonElement id, JsonObject params) {
        if (!params.has("name") || !params.get("name").isJsonPrimitive()) {
            return jsonRpcError(id, -32602, "Missing tool name");
        }
        String toolName = params.get("name").getAsString();
        String argsJson = params.has("arguments") && params.get("arguments").isJsonObject()
            ? params.getAsJsonObject("arguments").toString()
            : "{}";

        ToolResult result;
        Optional<Mine3DSensorAddon> sensorOpt = registry.findSensorTool(toolName);
        if (sensorOpt.isPresent()) {
            result = sensorOpt.get().invoke(toolName, argsJson);
        } else {
            Optional<Mine3DActionAddon> actionOpt = registry.findActionTool(toolName);
            if (actionOpt.isEmpty()) {
                return jsonRpcError(id, -32602, "Unknown tool: " + toolName);
            }
            result = invokeActionWithHooks(actionOpt.get(), toolName, argsJson);
        }

        JsonObject mcpResult = new JsonObject();
        JsonArray content = new JsonArray();
        JsonObject textItem = new JsonObject();
        textItem.addProperty("type", "text");
        String text = result.payloadJson() != null
            ? result.payloadJson()
            : (result.errorCode() != null ? result.errorCode() + ": " + result.summary() : result.summary());
        textItem.addProperty("text", text);
        content.add(textItem);
        mcpResult.add("content", content);
        mcpResult.addProperty("isError", !result.ok());

        if (result.payloadJson() != null) {
            try {
                JsonElement structured = JsonParser.parseString(result.payloadJson());
                if (structured.isJsonObject()) {
                    mcpResult.add("structuredContent", structured.getAsJsonObject());
                }
            } catch (JsonParseException ignored) {
            }
        }
        return jsonRpcResult(id, mcpResult);
    }

    private ToolResult invokeActionWithHooks(Mine3DActionAddon action, String toolName, String argsJson) {
        for (Mine3DDecisionHook hook : registry.decisionHooks()) {
            Optional<String> blocked = hook.beforeAction(toolName, argsJson);
            if (blocked.isPresent()) {
                return ToolResult.failure(blocked.get(), "HOOK_BLOCKED");
            }
        }
        ToolResult result = action.invoke(toolName, argsJson);
        for (Mine3DDecisionHook hook : registry.decisionHooks()) {
            hook.afterAction(toolName, argsJson, result);
        }
        return result;
    }

    private JsonObject buildInitializeResult() {
        JsonObject result = new JsonObject();
        result.addProperty("protocolVersion", PROTOCOL_VERSION);
        JsonObject capabilities = new JsonObject();
        JsonObject toolsCap = new JsonObject();
        toolsCap.addProperty("listChanged", false);
        capabilities.add("tools", toolsCap);
        result.add("capabilities", capabilities);
        JsonObject serverInfo = new JsonObject();
        serverInfo.addProperty("name", SERVER_NAME);
        serverInfo.addProperty("version", SERVER_VERSION);
        result.add("serverInfo", serverInfo);
        return result;
    }

    private JsonObject buildToolsListResult() {
        JsonObject result = new JsonObject();
        JsonArray tools = new JsonArray();
        for (ToolDescriptor descriptor : registry.allTools()) {
            JsonObject tool = new JsonObject();
            tool.addProperty("name", descriptor.name());
            tool.addProperty("description", descriptor.description());
            JsonElement schema = JsonParser.parseString(descriptor.jsonSchema());
            tool.add("inputSchema", schema.isJsonObject() ? schema : new JsonObject());
            tools.add(tool);
        }
        result.add("tools", tools);
        return result;
    }

    private String createSession() {
        String sessionId = UUID.randomUUID().toString();
        boolean becameActive = false;
        synchronized (sessionLock) {
            sessions.put(sessionId, Instant.now());
            if (!activeNotified) {
                activeNotified = true;
                becameActive = true;
            }
        }
        if (becameActive) {
            sessionListener.onSessionActive();
        }
        return sessionId;
    }

    private void touchSession(HttpExchange exchange) {
        String sessionId = exchange.getRequestHeaders().getFirst(SESSION_HEADER);
        if (sessionId != null) {
            sessions.computeIfPresent(sessionId, (k, v) -> Instant.now());
        }
    }

    private void removeSession(String sessionId) {
        boolean becameIdle = false;
        synchronized (sessionLock) {
            sessions.remove(sessionId);
            if (sessions.isEmpty() && activeNotified) {
                activeNotified = false;
                becameIdle = true;
            }
        }
        if (becameIdle) {
            sessionListener.onNoActiveSessions();
        }
    }

    private static JsonObject jsonRpcResult(JsonElement id, JsonObject result) {
        JsonObject obj = new JsonObject();
        obj.addProperty("jsonrpc", "2.0");
        obj.add("id", id);
        obj.add("result", result);
        return obj;
    }

    private static JsonObject jsonRpcError(JsonElement id, int code, String message) {
        JsonObject obj = new JsonObject();
        obj.addProperty("jsonrpc", "2.0");
        if (id != null) {
            obj.add("id", id);
        } else {
            obj.add("id", com.google.gson.JsonNull.INSTANCE);
        }
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", message);
        obj.add("error", error);
        return obj;
    }

    private static void writeJson(HttpExchange exchange, int status, JsonObject body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void writeSseChunk(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
