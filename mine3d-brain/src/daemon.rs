use crate::config::BrainConfig;
use crate::events::WorldEvent;
use crate::llm::{ChatMessageTurn, LlmClient, RateCircuitBreaker, ToolDef};
use crate::mcp::{McpClient, spawn_sse_listener};
use crate::mind::{self, MindStore};
use crate::system1::{System1Gate, WakeReason};
use anyhow::Result;
use serde_json::{Value, json};
use std::time::{Duration, Instant};
use tokio::sync::{mpsc, watch};

const BUSY_BODY_STATES: &[&str] = &["ACTIVE", "REFLEX_OVERRIDE"];
const BUSY_BUILD_STATES: &[&str] = &[
    "PLANNING",
    "RESTOCKING",
    "SCAFFOLDING",
    "BUILDING",
    "TEARDOWN",
];

pub async fn run_daemon(
    config: BrainConfig,
    mut shutdown_rx: watch::Receiver<bool>,
) -> Result<()> {
    let api_key = config.resolve_api_key()?;
    let llm = LlmClient::from_config(&config.system2, api_key)?;
    let mut mcp = McpClient::new(
        &config.mcp_url,
        Duration::from_secs(config.system2.request_timeout_secs),
    )?;

    let ready = mcp
        .wait_until_world_ready(Duration::from_millis(250), &mut shutdown_rx)
        .await?;
    if !ready {
        return Ok(());
    }

    mcp.initialize().await?;
    let mcp_tools = mcp.list_tools().await?;

    let resolved_world_id = if config.world_id == "auto" {
        fetch_world_id(&mcp).await
    } else {
        config.world_id.clone()
    };
    let mut mind_store = MindStore::load_or_init(&config.mind_dir, &resolved_world_id)?;

    let mut all_tools: Vec<ToolDef> = mcp_tools;
    all_tools.extend(mind::mind_tool_defs());

    let (sse_tx, mut sse_rx) = mpsc::channel::<WorldEvent>(128);
    let sse_handle = spawn_sse_listener(config.mcp_url.clone(), sse_tx, shutdown_rx.clone());

    let mut gate = System1Gate::new(&config.system1, Instant::now());
    let mut breaker = RateCircuitBreaker::new(config.system2.max_llm_calls_per_minute);

    loop {
        if *shutdown_rx.borrow() {
            break;
        }
        let wake_deadline = tokio::time::Instant::from_std(gate.next_deadline());
        let trigger_now = tokio::select! {
            maybe_ev = sse_rx.recv() => {
                match maybe_ev {
                    Some(ev) => gate.push(ev, Instant::now()),
                    None => false,
                }
            }
            _ = tokio::time::sleep_until(wake_deadline) => true,
            res = shutdown_rx.changed() => {
                if res.is_err() || *shutdown_rx.borrow() {
                    break;
                }
                false
            }
        };

        if trigger_now
            && let Some((reason, events)) = gate.poll_wake(Instant::now())
            && let Err(err) = handle_wake(
                &config,
                &mcp,
                &llm,
                &mut mind_store,
                &all_tools,
                &mut gate,
                &mut breaker,
                &shutdown_rx,
                reason,
                events,
            )
            .await
        {
            eprintln!("mine3d-brain: wake error: {err}");
        }
    }

    if let Err(err) = mind_store.save_all() {
        eprintln!("mine3d-brain: failed to save mind state: {err}");
    }
    mcp.shutdown().await;
    sse_handle.abort();
    Ok(())
}

#[allow(clippy::too_many_arguments)]
async fn handle_wake(
    config: &BrainConfig,
    mcp: &McpClient,
    llm: &LlmClient,
    mind_store: &mut MindStore,
    all_tools: &[ToolDef],
    gate: &mut System1Gate,
    breaker: &mut RateCircuitBreaker,
    shutdown_rx: &watch::Receiver<bool>,
    reason: WakeReason,
    events: Vec<WorldEvent>,
) -> Result<()> {
    let ego = mcp
        .call_tool("get_ego_view", json!({"detail": "compact", "max_chars": 2048}))
        .await
        .ok();
    let body = mcp.call_tool("get_body_status", json!({})).await.ok();
    let status = mcp
        .call_tool("get_inventory_and_status", json!({}))
        .await
        .ok();
    let build = mcp.call_tool("get_build_progress", json!({})).await.ok();

    let body_state = extract_state(body.as_ref().and_then(|o| o.structured.as_ref()));
    let build_state = extract_state(build.as_ref().and_then(|o| o.structured.as_ref()));
    let busy = body_state.is_some_and(|s| BUSY_BODY_STATES.contains(&s))
        || build_state.is_some_and(|s| BUSY_BUILD_STATES.contains(&s));
    gate.set_busy(busy);

    if !breaker.allow(Instant::now()) {
        eprintln!("mine3d-brain: LLM rate limit reached, skipping wake");
        return Ok(());
    }

    let system_prompt = format!(
        "{}\nUse tools directly. Keep chat replies rare, single-line, lowercase, and <= {} chars.",
        mind_store.render_prompt_context(),
        config.system2.max_chat_reply_chars
    );

    let mut user_prompt = format!("Wake reason: {reason:?}\n");
    if !events.is_empty() {
        user_prompt.push_str("Events:\n");
        for ev in &events {
            user_prompt.push_str(&format!("- {}\n", ev.to_compact_summary()));
        }
    }
    if let Some(o) = ego {
        user_prompt.push_str(&format!("\nEgo view:\n{}\n", o.text));
    }
    if let Some(o) = body {
        user_prompt.push_str(&format!("\nBody status:\n{}\n", o.text));
    }
    if let Some(o) = status {
        user_prompt.push_str(&format!("\nInventory & status:\n{}\n", o.text));
    }
    if let Some(o) = build {
        user_prompt.push_str(&format!("\nBuild progress:\n{}\n", o.text));
    }

    let mut messages = vec![
        ChatMessageTurn::System {
            content: system_prompt,
        },
        ChatMessageTurn::User {
            content: user_prompt,
        },
    ];

    for step in 0..config.system2.max_tool_steps {
        if *shutdown_rx.borrow() {
            break;
        }
        if step > 0 && !breaker.allow(Instant::now()) {
            eprintln!("mine3d-brain: LLM rate limit reached mid-turn");
            break;
        }
        let response = llm.complete(&messages, all_tools).await?;
        messages.push(ChatMessageTurn::Assistant {
            content: response.content.clone(),
            tool_calls: response.tool_calls.clone(),
        });
        if response.tool_calls.is_empty() {
            break;
        }

        for tc in response.tool_calls {
            let tool_result_text = if mind::is_mind_tool(&tc.name) {
                match mind_store.execute_mind_tool(&tc.name, &tc.arguments) {
                    Ok(out) => out,
                    Err(err) => json!({"ok": false, "error": err.to_string()}).to_string(),
                }
            } else if tc.name == "send_chat" {
                let raw = tc
                    .arguments
                    .get("message")
                    .and_then(Value::as_str)
                    .unwrap_or("");
                match mind::sanitize_chat_reply(raw, config.system2.max_chat_reply_chars) {
                    Some(sanitized) => match mcp
                        .call_tool("send_chat", json!({"message": sanitized}))
                        .await
                    {
                        Ok(out) => out.text,
                        Err(err) => json!({"ok": false, "error": err.to_string()}).to_string(),
                    },
                    None => json!({"ok": false, "dropped": "empty chat reply"}).to_string(),
                }
            } else {
                match mcp.call_tool(&tc.name, tc.arguments).await {
                    Ok(out) => out.text,
                    Err(err) => json!({"ok": false, "error": err.to_string()}).to_string(),
                }
            };

            messages.push(ChatMessageTurn::Tool {
                tool_call_id: tc.id,
                name: tc.name,
                content: tool_result_text,
            });
        }
    }

    Ok(())
}

async fn fetch_world_id(mcp: &McpClient) -> String {
    let Ok(output) = mcp.call_tool("get_inventory_and_status", json!({})).await else {
        return "default".into();
    };
    if let Some(id) = output
        .structured
        .as_ref()
        .and_then(|v| v.get("worldId"))
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
    {
        return id.to_string();
    }
    if let Ok(parsed) = serde_json::from_str::<Value>(&output.text)
        && let Some(id) = parsed
            .get("worldId")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
    {
        return id.to_string();
    }
    "default".into()
}

fn extract_state(value: Option<&Value>) -> Option<&str> {
    value?.get("state")?.as_str()
}
