use crate::config::{LlmProvider, System2Config};
use anyhow::{Context, Result, bail};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value, json};
use std::collections::VecDeque;
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ToolDef {
    pub name: String,
    pub description: String,
    pub parameters: Value,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ToolCall {
    pub id: String,
    pub name: String,
    pub arguments: Value,
}

#[derive(Debug, Clone, PartialEq)]
pub enum ChatMessageTurn {
    System {
        content: String,
    },
    User {
        content: String,
    },
    Assistant {
        content: Option<String>,
        tool_calls: Vec<ToolCall>,
    },
    Tool {
        tool_call_id: String,
        name: String,
        content: String,
    },
}

#[derive(Debug, Clone, PartialEq)]
pub struct LlmResponse {
    pub content: Option<String>,
    pub tool_calls: Vec<ToolCall>,
}

#[derive(Debug)]
pub struct RateCircuitBreaker {
    max_per_minute: usize,
    window: Duration,
    timestamps: VecDeque<Instant>,
}

impl RateCircuitBreaker {
    pub fn new(max_per_minute: usize) -> Self {
        Self {
            max_per_minute,
            window: Duration::from_secs(60),
            timestamps: VecDeque::new(),
        }
    }

    pub fn allow(&mut self, now: Instant) -> bool {
        while let Some(&oldest) = self.timestamps.front() {
            if now.saturating_duration_since(oldest) >= self.window {
                self.timestamps.pop_front();
            } else {
                break;
            }
        }
        if self.timestamps.len() < self.max_per_minute {
            self.timestamps.push_back(now);
            true
        } else {
            false
        }
    }
}

pub struct OpenAiCompatClient {
    client: reqwest::Client,
    base_url: String,
    model: String,
    api_key: Option<String>,
}

impl OpenAiCompatClient {
    pub fn new(
        base_url: String,
        model: String,
        api_key: Option<String>,
        timeout: Duration,
    ) -> Result<Self> {
        let client = reqwest::Client::builder().timeout(timeout).build()?;
        Ok(Self {
            client,
            base_url: base_url.trim_end_matches('/').to_string(),
            model,
            api_key,
        })
    }

    pub fn build_request_body(
        model: &str,
        messages: &[ChatMessageTurn],
        tools: &[ToolDef],
    ) -> Value {
        let msg_json: Vec<Value> = messages
            .iter()
            .map(|m| match m {
                ChatMessageTurn::System { content } => {
                    json!({"role": "system", "content": content})
                }
                ChatMessageTurn::User { content } => json!({"role": "user", "content": content}),
                ChatMessageTurn::Assistant {
                    content,
                    tool_calls,
                } => {
                    let mut obj = Map::new();
                    obj.insert("role".into(), json!("assistant"));
                    if let Some(text) = content {
                        obj.insert("content".into(), json!(text));
                    } else {
                        obj.insert("content".into(), Value::Null);
                    }
                    if !tool_calls.is_empty() {
                        let calls: Vec<Value> = tool_calls
                            .iter()
                            .map(|tc| {
                                json!({
                                    "id": tc.id,
                                    "type": "function",
                                    "function": {
                                        "name": tc.name,
                                        "arguments": tc.arguments.to_string(),
                                    }
                                })
                            })
                            .collect();
                        obj.insert("tool_calls".into(), Value::Array(calls));
                    }
                    Value::Object(obj)
                }
                ChatMessageTurn::Tool {
                    tool_call_id,
                    content,
                    ..
                } => json!({
                    "role": "tool",
                    "tool_call_id": tool_call_id,
                    "content": content,
                }),
            })
            .collect();

        let mut body = json!({
            "model": model,
            "messages": msg_json,
        });
        if !tools.is_empty() {
            let tool_json: Vec<Value> = tools
                .iter()
                .map(|t| {
                    json!({
                        "type": "function",
                        "function": {
                            "name": t.name,
                            "description": t.description,
                            "parameters": t.parameters,
                        }
                    })
                })
                .collect();
            body["tools"] = Value::Array(tool_json);
        }
        body
    }

    pub fn parse_response_body(body: &Value) -> Result<LlmResponse> {
        let message = body
            .get("choices")
            .and_then(Value::as_array)
            .and_then(|c| c.first())
            .and_then(|c| c.get("message"))
            .context("missing choices[0].message in OpenAI response")?;

        let content = message
            .get("content")
            .and_then(Value::as_str)
            .map(ToString::to_string)
            .filter(|s| !s.is_empty());

        let mut tool_calls = Vec::new();
        if let Some(calls) = message.get("tool_calls").and_then(Value::as_array) {
            for (idx, tc) in calls.iter().enumerate() {
                let id = tc
                    .get("id")
                    .and_then(Value::as_str)
                    .map(ToString::to_string)
                    .unwrap_or_else(|| format!("call_{idx}"));
                let func = tc
                    .get("function")
                    .context("missing function field in tool_call")?;
                let name = func
                    .get("name")
                    .and_then(Value::as_str)
                    .context("missing function.name in tool_call")?
                    .to_string();
                let arguments = match func.get("arguments") {
                    Some(Value::String(s)) if !s.trim().is_empty() => {
                        serde_json::from_str(s).with_context(|| {
                            format!("failed to parse tool_call arguments for {name}")
                        })?
                    }
                    Some(Value::Object(map)) => Value::Object(map.clone()),
                    _ => json!({}),
                };
                tool_calls.push(ToolCall {
                    id,
                    name,
                    arguments,
                });
            }
        }

        Ok(LlmResponse {
            content,
            tool_calls,
        })
    }

    pub async fn complete(
        &self,
        messages: &[ChatMessageTurn],
        tools: &[ToolDef],
    ) -> Result<LlmResponse> {
        let url = format!("{}/chat/completions", self.base_url);
        let payload = Self::build_request_body(&self.model, messages, tools);
        let mut req = self.client.post(&url).json(&payload);
        if let Some(ref key) = self.api_key {
            req = req.bearer_auth(key);
        }
        let resp = req
            .send()
            .await
            .context("OpenAI-compatible request failed")?;
        let status = resp.status();
        let body_text = resp.text().await.unwrap_or_default();
        if !status.is_success() {
            bail!("OpenAI-compatible HTTP {status}: {body_text}");
        }
        let json: Value = serde_json::from_str(&body_text)
            .context("failed to parse OpenAI-compatible response JSON")?;
        Self::parse_response_body(&json)
    }
}

pub struct GeminiClient {
    client: reqwest::Client,
    base_url: String,
    model: String,
    api_key: Option<String>,
}

impl GeminiClient {
    pub fn new(
        base_url: String,
        model: String,
        api_key: Option<String>,
        timeout: Duration,
    ) -> Result<Self> {
        let client = reqwest::Client::builder().timeout(timeout).build()?;
        Ok(Self {
            client,
            base_url: base_url.trim_end_matches('/').to_string(),
            model,
            api_key,
        })
    }

    pub fn build_request_body(messages: &[ChatMessageTurn], tools: &[ToolDef]) -> Value {
        let mut system_parts = Vec::new();
        let mut contents = Vec::new();

        for msg in messages {
            match msg {
                ChatMessageTurn::System { content } => system_parts.push(content.as_str()),
                ChatMessageTurn::User { content } => {
                    contents.push(json!({
                        "role": "user",
                        "parts": [{"text": content}],
                    }));
                }
                ChatMessageTurn::Assistant {
                    content,
                    tool_calls,
                } => {
                    let mut parts = Vec::new();
                    if let Some(text) = content
                        && !text.is_empty()
                    {
                        parts.push(json!({"text": text}));
                    }
                    for tc in tool_calls {
                        parts.push(json!({
                            "functionCall": {
                                "name": tc.name,
                                "args": tc.arguments,
                            }
                        }));
                    }
                    contents.push(json!({"role": "model", "parts": parts}));
                }
                ChatMessageTurn::Tool { name, content, .. } => {
                    let parsed = serde_json::from_str::<Value>(content)
                        .unwrap_or_else(|_| json!({"text": content}));
                    contents.push(json!({
                        "role": "user",
                        "parts": [{
                            "functionResponse": {
                                "name": name,
                                "response": {"result": parsed},
                            }
                        }],
                    }));
                }
            }
        }

        let mut body = json!({"contents": contents});
        if !system_parts.is_empty() {
            body["systemInstruction"] = json!({
                "parts": [{"text": system_parts.join("\n\n")}]
            });
        }
        if !tools.is_empty() {
            let declarations: Vec<Value> = tools
                .iter()
                .map(|t| {
                    json!({
                        "name": t.name,
                        "description": t.description,
                        "parameters": strip_unsupported_schema_fields(&t.parameters),
                    })
                })
                .collect();
            body["tools"] = json!([{"functionDeclarations": declarations}]);
        }
        body
    }

    pub fn parse_response_body(body: &Value) -> Result<LlmResponse> {
        let parts = body
            .get("candidates")
            .and_then(Value::as_array)
            .and_then(|c| c.first())
            .and_then(|c| c.get("content"))
            .and_then(|c| c.get("parts"))
            .and_then(Value::as_array)
            .context("missing candidates[0].content.parts in Gemini response")?;

        let mut text_parts = Vec::new();
        let mut tool_calls = Vec::new();

        for (idx, part) in parts.iter().enumerate() {
            if let Some(text) = part.get("text").and_then(Value::as_str)
                && !text.is_empty()
            {
                text_parts.push(text.to_string());
            }
            if let Some(fc) = part.get("functionCall") {
                let name = fc
                    .get("name")
                    .and_then(Value::as_str)
                    .context("missing functionCall.name in Gemini response")?
                    .to_string();
                let arguments = fc.get("args").cloned().unwrap_or_else(|| json!({}));
                tool_calls.push(ToolCall {
                    id: format!("gemini_call_{idx}"),
                    name,
                    arguments,
                });
            }
        }

        let content = if text_parts.is_empty() {
            None
        } else {
            Some(text_parts.join("\n"))
        };
        Ok(LlmResponse {
            content,
            tool_calls,
        })
    }

    pub async fn complete(
        &self,
        messages: &[ChatMessageTurn],
        tools: &[ToolDef],
    ) -> Result<LlmResponse> {
        let url = format!("{}/models/{}:generateContent", self.base_url, self.model);
        let payload = Self::build_request_body(messages, tools);
        let mut req = self.client.post(&url).json(&payload);
        if let Some(ref key) = self.api_key {
            req = req.header("x-goog-api-key", key);
        }
        let resp = req.send().await.context("Gemini request failed")?;
        let status = resp.status();
        let body_text = resp.text().await.unwrap_or_default();
        if !status.is_success() {
            bail!("Gemini HTTP {status}: {body_text}");
        }
        let json: Value =
            serde_json::from_str(&body_text).context("failed to parse Gemini response JSON")?;
        Self::parse_response_body(&json)
    }
}

fn strip_unsupported_schema_fields(value: &Value) -> Value {
    match value {
        Value::Object(map) => {
            let mut clean = Map::new();
            for (k, v) in map {
                if k == "additionalProperties" {
                    continue;
                }
                clean.insert(k.clone(), strip_unsupported_schema_fields(v));
            }
            Value::Object(clean)
        }
        Value::Array(items) => Value::Array(items.iter().map(strip_unsupported_schema_fields).collect()),
        other => other.clone(),
    }
}

pub enum LlmClient {
    OpenAiCompat(OpenAiCompatClient),
    Gemini(GeminiClient),
}

impl LlmClient {
    pub fn from_config(cfg: &System2Config, api_key: Option<String>) -> Result<Self> {
        let timeout = Duration::from_secs(cfg.request_timeout_secs);
        match cfg.provider {
            LlmProvider::OpenAiCompat => Ok(Self::OpenAiCompat(OpenAiCompatClient::new(
                cfg.base_url.clone(),
                cfg.model.clone(),
                api_key,
                timeout,
            )?)),
            LlmProvider::Gemini => Ok(Self::Gemini(GeminiClient::new(
                cfg.base_url.clone(),
                cfg.model.clone(),
                api_key,
                timeout,
            )?)),
        }
    }

    pub async fn complete(
        &self,
        messages: &[ChatMessageTurn],
        tools: &[ToolDef],
    ) -> Result<LlmResponse> {
        match self {
            Self::OpenAiCompat(c) => c.complete(messages, tools).await,
            Self::Gemini(c) => c.complete(messages, tools).await,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn circuit_breaker_enforces_rolling_minute_cap() {
        let t0 = Instant::now();
        let mut breaker = RateCircuitBreaker::new(2);
        assert!(breaker.allow(t0));
        assert!(breaker.allow(t0 + Duration::from_secs(10)));
        assert!(!breaker.allow(t0 + Duration::from_secs(20)));
        assert!(breaker.allow(t0 + Duration::from_secs(60)));
    }

    #[test]
    fn openai_request_and_response_translation() {
        let msgs = vec![
            ChatMessageTurn::System {
                content: "be concise".into(),
            },
            ChatMessageTurn::User {
                content: "hi".into(),
            },
        ];
        let tools = vec![ToolDef {
            name: "move_to".into(),
            description: "move".into(),
            parameters: json!({"type":"object","properties":{"x":{"type":"integer"}},"required":["x"]}),
        }];
        let req = OpenAiCompatClient::build_request_body("test-model", &msgs, &tools);
        assert_eq!(req["model"], "test-model");
        assert_eq!(req["tools"][0]["function"]["name"], "move_to");

        let resp_json = json!({
            "choices": [{
                "message": {
                    "role": "assistant",
                    "content": "moving",
                    "tool_calls": [{
                        "id": "call_1",
                        "type": "function",
                        "function": {
                            "name": "move_to",
                            "arguments": "{\"x\":10,\"y\":64,\"z\":5}"
                        }
                    }]
                }
            }]
        });
        let parsed = OpenAiCompatClient::parse_response_body(&resp_json).unwrap();
        assert_eq!(parsed.content.as_deref(), Some("moving"));
        assert_eq!(parsed.tool_calls.len(), 1);
        assert_eq!(parsed.tool_calls[0].id, "call_1");
        assert_eq!(parsed.tool_calls[0].arguments["x"], 10);
    }

    #[test]
    fn gemini_request_and_response_translation() {
        let msgs = vec![
            ChatMessageTurn::System {
                content: "be concise".into(),
            },
            ChatMessageTurn::User {
                content: "hi".into(),
            },
            ChatMessageTurn::Assistant {
                content: None,
                tool_calls: vec![ToolCall {
                    id: "c1".into(),
                    name: "move_to".into(),
                    arguments: json!({"x": 1, "y": 64, "z": 2}),
                }],
            },
            ChatMessageTurn::Tool {
                tool_call_id: "c1".into(),
                name: "move_to".into(),
                content: "{\"ok\":true}".into(),
            },
        ];
        let tools = vec![ToolDef {
            name: "move_to".into(),
            description: "move".into(),
            parameters: json!({"type":"object","properties":{"x":{"type":"integer"}},"additionalProperties":false}),
        }];
        let req = GeminiClient::build_request_body(&msgs, &tools);
        assert_eq!(req["systemInstruction"]["parts"][0]["text"], "be concise");
        assert_eq!(
            req["tools"][0]["functionDeclarations"][0]["name"],
            "move_to"
        );
        assert!(
            req["tools"][0]["functionDeclarations"][0]["parameters"]
                .get("additionalProperties")
                .is_none()
        );
        assert_eq!(
            req["contents"][2]["parts"][0]["functionResponse"]["name"],
            "move_to"
        );

        let resp_json = json!({
            "candidates": [{
                "content": {
                    "parts": [
                        {"text": "ok"},
                        {"functionCall": {"name": "send_chat", "args": {"message": "omw"}}}
                    ]
                }
            }]
        });
        let parsed = GeminiClient::parse_response_body(&resp_json).unwrap();
        assert_eq!(parsed.content.as_deref(), Some("ok"));
        assert_eq!(parsed.tool_calls.len(), 1);
        assert_eq!(parsed.tool_calls[0].name, "send_chat");
        assert_eq!(parsed.tool_calls[0].arguments["message"], "omw");
    }
}
