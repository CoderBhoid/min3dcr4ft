use mine3d_brain::config::{BrainConfig, LlmProvider, System1Config, System2Config};
use mine3d_brain::daemon::run_daemon;
use serde_json::{Value, json};
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::{mpsc, watch};

#[derive(Default)]
struct McpRecorder {
    initialized: bool,
    notif_initialized: bool,
    sse_connected: bool,
    deleted_session: Option<String>,
    session_id: String,
    tool_calls: Vec<(String, Value)>,
    saw_world_ready_poll: bool,
    has_session_header_on_notif: bool,
    has_session_header_on_tools: bool,
}

#[derive(Default)]
struct LlmRecorder {
    calls: usize,
    bodies: Vec<Value>,
}

struct ParsedRequest {
    method: String,
    path: String,
    headers: HashMap<String, String>,
    body: String,
}

async fn read_http_request(stream: &mut TcpStream) -> Option<ParsedRequest> {
    let mut reader = BufReader::new(stream);
    let mut request_line = String::new();
    let n = reader.read_line(&mut request_line).await.ok()?;
    if n == 0 {
        return None;
    }
    let parts: Vec<&str> = request_line.trim().split_whitespace().collect();
    if parts.len() < 2 {
        return None;
    }
    let method = parts[0].to_string();
    let path = parts[1].to_string();

    let mut headers = HashMap::new();
    let mut content_length = 0usize;
    loop {
        let mut line = String::new();
        let n = reader.read_line(&mut line).await.ok()?;
        if n == 0 || line == "\r\n" || line == "\n" {
            break;
        }
        if let Some((k, v)) = line.split_once(':') {
            let key = k.trim().to_ascii_lowercase();
            let val = v.trim().to_string();
            if key == "content-length" {
                content_length = val.parse().unwrap_or(0);
            }
            headers.insert(key, val);
        }
    }

    let mut buf = vec![0u8; content_length];
    if content_length > 0 {
        reader.read_exact(&mut buf).await.ok()?;
    }
    let body = String::from_utf8_lossy(&buf).to_string();
    Some(ParsedRequest {
        method,
        path,
        headers,
        body,
    })
}

async fn write_json_response(
    stream: &mut TcpStream,
    status: &str,
    extra_headers: &[(&str, &str)],
    body: &str,
) {
    let mut resp = format!(
        "HTTP/1.1 {status}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n",
        body.len()
    );
    for (k, v) in extra_headers {
        resp.push_str(&format!("{k}: {v}\r\n"));
    }
    resp.push_str("\r\n");
    resp.push_str(body);
    let _ = stream.write_all(resp.as_bytes()).await;
    let _ = stream.flush().await;
}

async fn spawn_mock_mcp(
    session_id: String,
    recorder: Arc<Mutex<McpRecorder>>,
    sse_rx: Arc<tokio::sync::Mutex<Option<mpsc::Receiver<String>>>>,
) -> (String, tokio::task::JoinHandle<()>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    recorder.lock().unwrap().session_id = session_id.clone();

    let handle = tokio::spawn(async move {
        while let Ok((mut stream, _)) = listener.accept().await {
            let recorder = Arc::clone(&recorder);
            let sse_rx = Arc::clone(&sse_rx);
            let session_id = session_id.clone();
            tokio::spawn(async move {
                let Some(req) = read_http_request(&mut stream).await else {
                    return;
                };
                match (req.method.as_str(), req.path.as_str()) {
                    ("GET", "/health") => {
                        recorder.lock().unwrap().saw_world_ready_poll = true;
                        let body = json!({
                            "ok": true,
                            "worldReady": true,
                            "activeSessions": 0,
                            "port": addr.port()
                        })
                        .to_string();
                        write_json_response(&mut stream, "200 OK", &[], &body).await;
                    }
                    ("GET", "/mcp/sse") => {
                        recorder.lock().unwrap().sse_connected = true;
                        let headers = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\nevent: ready\ndata: {\"ok\":true}\n\n";
                        if stream.write_all(headers.as_bytes()).await.is_err() {
                            return;
                        }
                        let _ = stream.flush().await;
                        let mut maybe_rx = sse_rx.lock().await.take();
                        if let Some(ref mut rx) = maybe_rx {
                            while let Some(ev) = rx.recv().await {
                                let frame = format!("event: world_event\ndata: {ev}\n\n");
                                if stream.write_all(frame.as_bytes()).await.is_err() {
                                    break;
                                }
                                let _ = stream.flush().await;
                            }
                        }
                    }
                    ("DELETE", "/mcp") => {
                        let sid = req.headers.get("mcp-session-id").cloned();
                        recorder.lock().unwrap().deleted_session = sid;
                        let _ = stream
                            .write_all(b"HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                            .await;
                    }
                    ("POST", "/mcp") => {
                        let payload: Value = serde_json::from_str(&req.body).unwrap_or(Value::Null);
                        let rpc_method = payload.get("method").and_then(Value::as_str).unwrap_or("");
                        let id = payload.get("id").cloned();
                        let has_sid = req
                            .headers
                            .get("mcp-session-id")
                            .is_some_and(|s| s == &session_id);

                        match rpc_method {
                            "initialize" => {
                                recorder.lock().unwrap().initialized = true;
                                let body = json!({
                                    "jsonrpc": "2.0",
                                    "id": id,
                                    "result": {
                                        "protocolVersion": "2025-03-26",
                                        "capabilities": { "tools": { "listChanged": false } },
                                        "serverInfo": { "name": "mock-mine3d", "version": "0.1.0" }
                                    }
                                })
                                .to_string();
                                write_json_response(
                                    &mut stream,
                                    "200 OK",
                                    &[("Mcp-Session-Id", &session_id)],
                                    &body,
                                )
                                .await;
                            }
                            "notifications/initialized" => {
                                {
                                    let mut r = recorder.lock().unwrap();
                                    r.notif_initialized = id.is_none();
                                    r.has_session_header_on_notif = has_sid;
                                }
                                let _ = stream
                                    .write_all(b"HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                                    .await;
                            }
                            "tools/list" => {
                                recorder.lock().unwrap().has_session_header_on_tools = has_sid;
                                let body = json!({
                                    "jsonrpc": "2.0",
                                    "id": id,
                                    "result": {
                                        "tools": [
                                            {"name": "get_ego_view", "description": "ego", "inputSchema": {"type": "object"}},
                                            {"name": "get_body_status", "description": "body", "inputSchema": {"type": "object"}},
                                            {"name": "get_inventory_and_status", "description": "status", "inputSchema": {"type": "object"}},
                                            {"name": "get_build_progress", "description": "build", "inputSchema": {"type": "object"}},
                                            {"name": "move_to", "description": "move", "inputSchema": {"type": "object"}},
                                            {"name": "send_chat", "description": "chat", "inputSchema": {"type": "object"}},
                                            {"name": "stop_action", "description": "stop", "inputSchema": {"type": "object"}}
                                        ]
                                    }
                                })
                                .to_string();
                                write_json_response(&mut stream, "200 OK", &[], &body).await;
                            }
                            "tools/call" => {
                                let name = payload["params"]["name"].as_str().unwrap_or("").to_string();
                                let args = payload["params"]
                                    .get("arguments")
                                    .cloned()
                                    .unwrap_or_else(|| json!({}));
                                recorder.lock().unwrap().tool_calls.push((name.clone(), args.clone()));

                                let structured = match name.as_str() {
                                    "get_ego_view" => json!({"agentPos":{"x":0,"y":64,"z":0},"facing":"NORTH"}),
                                    "get_body_status" => json!({"state":"IDLE","goalSummary":"none"}),
                                    "get_inventory_and_status" => json!({"worldId":"test/smp-world","health":20.0,"foodLevel":20}),
                                    "get_build_progress" => json!({"state":"IDLE","placedBlocks":0,"totalBlocks":0}),
                                    "move_to" => json!({"ok":true,"accepted":true}),
                                    "send_chat" => json!({"ok":true,"sent":args.get("message").cloned().unwrap_or(Value::Null)}),
                                    "stop_action" => json!({"ok":true}),
                                    _ => json!({"ok":true}),
                                };
                                let text = structured.to_string();
                                let body = json!({
                                    "jsonrpc": "2.0",
                                    "id": id,
                                    "result": {
                                        "content": [{"type": "text", "text": text}],
                                        "structuredContent": structured,
                                        "isError": false
                                    }
                                })
                                .to_string();
                                write_json_response(&mut stream, "200 OK", &[], &body).await;
                            }
                            _ => {
                                write_json_response(
                                    &mut stream,
                                    "400 Bad Request",
                                    &[],
                                    r#"{"error":"unknown"}"#,
                                )
                                .await;
                            }
                        }
                    }
                    _ => {
                        write_json_response(&mut stream, "404 Not Found", &[], r#"{"error":"not found"}"#).await;
                    }
                }
            });
        }
    });

    (format!("http://127.0.0.1:{}", addr.port()), handle)
}

async fn spawn_mock_llm(
    recorder: Arc<Mutex<LlmRecorder>>,
) -> (String, tokio::task::JoinHandle<()>) {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();

    let handle = tokio::spawn(async move {
        while let Ok((mut stream, _)) = listener.accept().await {
            let recorder = Arc::clone(&recorder);
            tokio::spawn(async move {
                let Some(req) = read_http_request(&mut stream).await else {
                    return;
                };
                if req.method != "POST" || req.path != "/v1/chat/completions" {
                    write_json_response(&mut stream, "404 Not Found", &[], r#"{"error":"bad path"}"#).await;
                    return;
                }
                let body: Value = serde_json::from_str(&req.body).unwrap_or(Value::Null);
                let call_idx = {
                    let mut r = recorder.lock().unwrap();
                    let idx = r.calls;
                    r.calls += 1;
                    r.bodies.push(body);
                    idx
                };

                let reply = match call_idx {
                    0 => json!({
                        "choices": [{
                            "message": {
                                "role": "assistant",
                                "content": null,
                                "tool_calls": [
                                    {
                                        "id": "tc_move",
                                        "type": "function",
                                        "function": {"name": "move_to", "arguments": "{\"x\":10,\"y\":64,\"z\":12}"}
                                    },
                                    {
                                        "id": "tc_agenda",
                                        "type": "function",
                                        "function": {"name": "update_agenda", "arguments": "{\"long_term_goal\":\"build starter pier\",\"active_subgoals\":[\"meet steve\"]}"}
                                    },
                                    {
                                        "id": "tc_journal",
                                        "type": "function",
                                        "function": {"name": "append_journal", "arguments": "{\"entry\":\"heading to meet steve at 10,64,12\"}"}
                                    }
                                ]
                            }
                        }]
                    }),
                    1 => json!({
                        "choices": [{
                            "message": {
                                "role": "assistant",
                                "content": "heading over"
                            }
                        }]
                    }),
                    2 => json!({
                        "choices": [{
                            "message": {
                                "role": "assistant",
                                "content": null,
                                "tool_calls": [{
                                    "id": "tc_chat",
                                    "type": "function",
                                    "function": {
                                        "name": "send_chat",
                                        "arguments": json!({
                                            "message": "  \"Made It Over To The Pier Area Right Now!\nJust Checking Out The Shoreline And Grabbing Some Extra Spruce Logs Along The Way!\"  "
                                        }).to_string()
                                    }
                                }]
                            }
                        }]
                    }),
                    _ => json!({
                        "choices": [{
                            "message": {
                                "role": "assistant",
                                "content": "done"
                            }
                        }]
                    }),
                };

                write_json_response(&mut stream, "200 OK", &[], &reply.to_string()).await;
            });
        }
    });

    (format!("http://127.0.0.1:{}/v1", addr.port()), handle)
}

async fn wait_for<F>(desc: &str, timeout: Duration, mut pred: F)
where
    F: FnMut() -> bool,
{
    let deadline = tokio::time::Instant::now() + timeout;
    loop {
        if pred() {
            return;
        }
        if tokio::time::Instant::now() >= deadline {
            panic!("timed out waiting for: {desc}");
        }
        tokio::time::sleep(Duration::from_millis(25)).await;
    }
}

fn temp_mind_dir() -> PathBuf {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap()
        .as_nanos();
    std::env::temp_dir().join(format!("mine3d-brain-e2e-{nanos}"))
}

#[tokio::test]
async fn daemon_end_to_end_lifecycle_and_sanitization() {
    let (sse_tx, sse_rx) = mpsc::channel::<String>(32);
    let mcp_rec = Arc::new(Mutex::new(McpRecorder::default()));
    let llm_rec = Arc::new(Mutex::new(LlmRecorder::default()));
    let session_id = "sess-test-12345".to_string();

    let (mcp_url, mcp_task) = spawn_mock_mcp(
        session_id.clone(),
        Arc::clone(&mcp_rec),
        Arc::new(tokio::sync::Mutex::new(Some(sse_rx))),
    )
    .await;
    let (llm_url, llm_task) = spawn_mock_llm(Arc::clone(&llm_rec)).await;

    let mind_dir = temp_mind_dir();
    let world_mind_dir = mind_dir.join("test_smp-world");
    fs::create_dir_all(&world_mind_dir).unwrap();
    let seeded_journal = (0..22)
        .map(|i| format!("- seeded entry {i}"))
        .collect::<Vec<_>>()
        .join("\n")
        + "\n";
    fs::write(world_mind_dir.join("journal.md"), seeded_journal).unwrap();

    let config = BrainConfig {
        mcp_url,
        mind_dir: mind_dir.clone(),
        world_id: "auto".into(),
        system1: System1Config {
            chat_debounce_ms: 150,
            idle_heartbeat_secs: 60,
            busy_heartbeat_secs: 120,
            threat_audio_distance: 12.0,
        },
        system2: System2Config {
            provider: LlmProvider::OpenAiCompat,
            base_url: llm_url,
            model: "mock-model".into(),
            api_key_env: "MINE3D_BRAIN_E2E_UNUSED_KEY".into(),
            max_tool_steps: 4,
            max_llm_calls_per_minute: 20,
            max_chat_reply_chars: 80,
            request_timeout_secs: 5,
        },
    };

    let (shutdown_tx, shutdown_rx) = watch::channel(false);
    let daemon_task = tokio::spawn(run_daemon(config, shutdown_rx));

    wait_for("handshake and SSE connect", Duration::from_secs(5), || {
        let r = mcp_rec.lock().unwrap();
        r.saw_world_ready_poll
            && r.initialized
            && r.notif_initialized
            && r.has_session_header_on_notif
            && r.has_session_header_on_tools
            && r.sse_connected
    })
    .await;

    sse_tx
        .send(
            json!({
                "type": "chat_message",
                "sender": "bot",
                "text": "my own echo",
                "tick": 1,
                "isSelf": true
            })
            .to_string(),
        )
        .await
        .unwrap();
    sse_tx
        .send(
            json!({
                "type": "audio_ping",
                "soundId": "minecraft:block.stone.step",
                "relativeDirection": "ahead",
                "distance": 4.0,
                "tick": 2
            })
            .to_string(),
        )
        .await
        .unwrap();

    tokio::time::sleep(Duration::from_millis(350)).await;
    assert_eq!(llm_rec.lock().unwrap().calls, 0);

    sse_tx
        .send(
            json!({
                "type": "chat_message",
                "sender": "steve",
                "text": "meet me at the pier",
                "tick": 3,
                "isSelf": false
            })
            .to_string(),
        )
        .await
        .unwrap();

    wait_for("first System 2 wake calls move_to", Duration::from_secs(5), || {
        let r = mcp_rec.lock().unwrap();
        r.tool_calls
            .iter()
            .any(|(name, args)| name == "move_to" && args["x"] == 10 && args["z"] == 12)
            && llm_rec.lock().unwrap().calls >= 2
    })
    .await;

    sse_tx
        .send(
            json!({
                "type": "goal_completed",
                "goalType": "move_to",
                "summary": "Arrived at pier",
                "finalPos": "10,64,12",
                "tick": 20
            })
            .to_string(),
        )
        .await
        .unwrap();

    wait_for("second wake sends sanitized chat", Duration::from_secs(5), || {
        let r = mcp_rec.lock().unwrap();
        r.tool_calls.iter().any(|(name, _)| name == "send_chat")
    })
    .await;

    let sent_msg = {
        let r = mcp_rec.lock().unwrap();
        r.tool_calls
            .iter()
            .find(|(name, _)| name == "send_chat")
            .unwrap()
            .1["message"]
            .as_str()
            .unwrap()
            .to_string()
    };
    assert!(sent_msg.chars().count() <= 80, "got: {sent_msg}");
    assert!(!sent_msg.contains('\n'), "got: {sent_msg}");
    assert_eq!(sent_msg, sent_msg.to_lowercase(), "got: {sent_msg}");
    assert!(!sent_msg.starts_with('"') && !sent_msg.ends_with('"'));
    assert!(sent_msg.starts_with("made it over to the pier"), "got: {sent_msg}");

    let agenda_raw = fs::read_to_string(world_mind_dir.join("agenda.json")).unwrap();
    let agenda: Value = serde_json::from_str(&agenda_raw).unwrap();
    assert_eq!(agenda["long_term_goal"], "build starter pier");
    assert_eq!(agenda["active_subgoals"], json!(["meet steve"]));

    let journal_raw = fs::read_to_string(world_mind_dir.join("journal.md")).unwrap();
    let journal_lines: Vec<&str> = journal_raw
        .lines()
        .filter(|l| !l.trim().is_empty())
        .collect();
    assert!(journal_lines.len() <= 20, "journal lines: {}", journal_lines.len());
    assert!(journal_lines.last().unwrap().contains("heading to meet steve"));

    let _ = shutdown_tx.send(true);
    drop(sse_tx);
    tokio::time::timeout(Duration::from_secs(5), daemon_task)
        .await
        .expect("daemon should exit cleanly")
        .unwrap()
        .unwrap();

    let r = mcp_rec.lock().unwrap();
    assert!(r.tool_calls.iter().any(|(name, _)| name == "stop_action"));
    assert_eq!(r.deleted_session.as_deref(), Some(session_id.as_str()));

    mcp_task.abort();
    llm_task.abort();
    let _ = fs::remove_dir_all(&mind_dir);
}
