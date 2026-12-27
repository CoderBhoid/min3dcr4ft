use crate::events::WorldEvent;
use crate::llm::ToolDef;
use anyhow::{Context, Result, bail};
use futures_util::StreamExt;
use serde_json::{Value, json};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;
use tokio::sync::{mpsc, watch};
use tokio::task::JoinHandle;

const SESSION_HEADER: &str = "Mcp-Session-Id";
const SSE_BACKOFF_MS: &[u64] = &[250, 1000, 2000, 5000];

#[derive(Debug, Clone)]
pub struct ToolCallOutput {
    pub is_error: bool,
    pub text: String,
    pub structured: Option<Value>,
}

pub struct McpClient {
    client: reqwest::Client,
    base_url: String,
    session_id: Option<String>,
    next_id: AtomicU64,
}

impl McpClient {
    pub fn new(mcp_url: &str, timeout: Duration) -> Result<Self> {
        let client = reqwest::Client::builder().timeout(timeout).build()?;
        Ok(Self {
            client,
            base_url: mcp_url.trim_end_matches('/').to_string(),
            session_id: None,
            next_id: AtomicU64::new(1),
        })
    }

    pub fn session_id(&self) -> Option<&str> {
        self.session_id.as_deref()
    }

    pub async fn wait_until_world_ready(
        &self,
        poll_interval: Duration,
        shutdown_rx: &mut watch::Receiver<bool>,
    ) -> Result<bool> {
        let url = format!("{}/health", self.base_url);
        loop {
            if *shutdown_rx.borrow() {
                return Ok(false);
            }
            if let Ok(resp) = self.client.get(&url).send().await
                && resp.status().is_success()
                && let Ok(body) = resp.json::<Value>().await
                && body.get("worldReady").and_then(Value::as_bool) == Some(true)
            {
                return Ok(true);
            }
            tokio::select! {
                _ = tokio::time::sleep(poll_interval) => {}
                res = shutdown_rx.changed() => {
                    if res.is_err() || *shutdown_rx.borrow() {
                        return Ok(false);
                    }
                }
            }
        }
    }

    pub async fn initialize(&mut self) -> Result<()> {
        let url = format!("{}/mcp", self.base_url);
        let id = self.next_id.fetch_add(1, Ordering::Relaxed);
        let init_body = json!({
            "jsonrpc": "2.0",
            "id": id,
            "method": "initialize",
            "params": {
                "protocolVersion": "2025-03-26",
                "capabilities": {},
                "clientInfo": {
                    "name": "mine3d-brain",
                    "version": env!("CARGO_PKG_VERSION"),
                }
            }
        });
        let resp = self
            .client
            .post(&url)
            .json(&init_body)
            .send()
            .await
            .context("MCP initialize request failed")?;
        if !resp.status().is_success() {
            bail!("MCP initialize failed with HTTP {}", resp.status());
        }
        let session = resp
            .headers()
            .get(SESSION_HEADER)
            .or_else(|| resp.headers().get("mcp-session-id"))
            .and_then(|v| v.to_str().ok())
            .map(ToString::to_string)
            .context("missing Mcp-Session-Id header from MCP initialize")?;
        let rpc: Value = resp
            .json()
            .await
            .context("failed to parse MCP initialize response")?;
        if let Some(err) = rpc.get("error") {
            bail!("MCP initialize error: {err}");
        }
        self.session_id = Some(session);

        let notif = json!({
            "jsonrpc": "2.0",
            "method": "notifications/initialized"
        });
        let mut req = self.client.post(&url).json(&notif);
        if let Some(ref sid) = self.session_id {
            req = req.header(SESSION_HEADER, sid);
        }
        let notif_resp = req
            .send()
            .await
            .context("MCP notifications/initialized failed")?;
        if !notif_resp.status().is_success() {
            bail!(
                "MCP notifications/initialized failed with HTTP {}",
                notif_resp.status()
            );
        }
        Ok(())
    }

    pub async fn list_tools(&self) -> Result<Vec<ToolDef>> {
        let result = self.rpc_call("tools/list", json!({})).await?;
        let tools = result
            .get("tools")
            .and_then(Value::as_array)
            .context("missing tools array in tools/list response")?;
        let mut out = Vec::with_capacity(tools.len());
        for t in tools {
            let Some(name) = t.get("name").and_then(Value::as_str) else {
                continue;
            };
            let description = t
                .get("description")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let parameters = t
                .get("inputSchema")
                .cloned()
                .unwrap_or_else(|| json!({"type": "object"}));
            out.push(ToolDef {
                name: name.to_string(),
                description,
                parameters,
            });
        }
        Ok(out)
    }

    pub async fn call_tool(&self, name: &str, args: Value) -> Result<ToolCallOutput> {
        let result = self
            .rpc_call("tools/call", json!({"name": name, "arguments": args}))
            .await?;
        let is_error = result
            .get("isError")
            .and_then(Value::as_bool)
            .unwrap_or(false);
        let text = result
            .get("content")
            .and_then(Value::as_array)
            .and_then(|arr| arr.first())
            .and_then(|item| item.get("text"))
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        let structured = result.get("structuredContent").cloned();
        Ok(ToolCallOutput {
            is_error,
            text,
            structured,
        })
    }

    pub async fn shutdown(&self) {
        let _ = self.call_tool("stop_action", json!({})).await;
        if let Some(ref sid) = self.session_id {
            let url = format!("{}/mcp", self.base_url);
            let _ = self
                .client
                .delete(&url)
                .header(SESSION_HEADER, sid)
                .send()
                .await;
        }
    }

    async fn rpc_call(&self, method: &str, params: Value) -> Result<Value> {
        let url = format!("{}/mcp", self.base_url);
        let id = self.next_id.fetch_add(1, Ordering::Relaxed);
        let payload = json!({
            "jsonrpc": "2.0",
            "id": id,
            "method": method,
            "params": params,
        });
        let mut req = self.client.post(&url).json(&payload);
        if let Some(ref sid) = self.session_id {
            req = req.header(SESSION_HEADER, sid);
        }
        let resp = req
            .send()
            .await
            .with_context(|| format!("MCP {method} request failed"))?;
        if !resp.status().is_success() {
            bail!("MCP {method} failed with HTTP {}", resp.status());
        }
        let rpc: Value = resp
            .json()
            .await
            .with_context(|| format!("failed to parse MCP {method} response"))?;
        if let Some(err) = rpc.get("error") {
            bail!("MCP {method} error: {err}");
        }
        rpc.get("result")
            .cloned()
            .with_context(|| format!("missing result in MCP {method} response"))
    }
}

pub fn spawn_sse_listener(
    mcp_url: String,
    tx: mpsc::Sender<WorldEvent>,
    mut shutdown_rx: watch::Receiver<bool>,
) -> JoinHandle<()> {
    let url = format!("{}/mcp/sse", mcp_url.trim_end_matches('/'));
    tokio::spawn(async move {
        let client = match reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(5))
            .build()
        {
            Ok(c) => c,
            Err(err) => {
                eprintln!("mine3d-brain: SSE client init error: {err}");
                return;
            }
        };
        let mut backoff_idx = 0usize;

        loop {
            if *shutdown_rx.borrow() || tx.is_closed() {
                break;
            }

            let resp = tokio::select! {
                r = client.get(&url).header("Accept", "text/event-stream").send() => r,
                res = shutdown_rx.changed() => {
                    if res.is_err() || *shutdown_rx.borrow() {
                        break;
                    }
                    continue;
                }
            };

            match resp {
                Ok(r) if r.status().is_success() => {
                    let mut stream = r.bytes_stream();
                    let mut buf: Vec<u8> = Vec::new();
                    let mut event_name = String::new();
                    let mut data_lines: Vec<String> = Vec::new();
                    let mut saw_frame = false;

                    loop {
                        let next_chunk = tokio::select! {
                            chunk = stream.next() => chunk,
                            res = shutdown_rx.changed() => {
                                if res.is_err() || *shutdown_rx.borrow() {
                                    return;
                                }
                                continue;
                            }
                        };

                        let Some(chunk_res) = next_chunk else {
                            break;
                        };
                        let Ok(chunk) = chunk_res else {
                            break;
                        };
                        buf.extend_from_slice(&chunk);

                        while let Some(pos) = buf.iter().position(|&b| b == b'\n') {
                            let mut line_bytes: Vec<u8> = buf.drain(..=pos).collect();
                            line_bytes.pop();
                            if line_bytes.last() == Some(&b'\r') {
                                line_bytes.pop();
                            }
                            let line = String::from_utf8_lossy(&line_bytes);
                            if line.is_empty() {
                                if !data_lines.is_empty() {
                                    let data = data_lines.join("\n");
                                    if event_name == "ready" {
                                        saw_frame = true;
                                        backoff_idx = 0;
                                    } else if (event_name.is_empty() || event_name == "world_event")
                                        && let Ok(ev) = serde_json::from_str::<WorldEvent>(&data)
                                    {
                                        saw_frame = true;
                                        backoff_idx = 0;
                                        tokio::select! {
                                            send_res = tx.send(ev) => {
                                                if send_res.is_err() {
                                                    return;
                                                }
                                            }
                                            res = shutdown_rx.changed() => {
                                                if res.is_err() || *shutdown_rx.borrow() {
                                                    return;
                                                }
                                            }
                                        }
                                    }
                                    data_lines.clear();
                                }
                                event_name.clear();
                            } else if line.starts_with(':') {
                                continue;
                            } else if let Some(val) = line.strip_prefix("event:") {
                                event_name = val.trim().to_string();
                            } else if let Some(val) = line.strip_prefix("data:") {
                                data_lines.push(val.trim_start().to_string());
                            }
                        }
                    }

                    if !saw_frame {
                        backoff_idx = (backoff_idx + 1).min(SSE_BACKOFF_MS.len() - 1);
                    }
                }
                _ => {
                    backoff_idx = (backoff_idx + 1).min(SSE_BACKOFF_MS.len() - 1);
                }
            }

            let delay = Duration::from_millis(SSE_BACKOFF_MS[backoff_idx]);
            tokio::select! {
                _ = tokio::time::sleep(delay) => {}
                res = shutdown_rx.changed() => {
                    if res.is_err() || *shutdown_rx.borrow() {
                        break;
                    }
                }
            }
        }
    })
}
