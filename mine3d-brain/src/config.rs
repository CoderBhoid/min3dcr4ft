use anyhow::{Context, Result, bail};
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Deserialize, Serialize, PartialEq)]
pub struct BrainConfig {
    pub mcp_url: String,
    pub mind_dir: PathBuf,
    pub world_id: String,
    pub system1: System1Config,
    pub system2: System2Config,
}

#[derive(Debug, Clone, Deserialize, Serialize, PartialEq)]
pub struct System1Config {
    pub chat_debounce_ms: u64,
    pub idle_heartbeat_secs: u64,
    pub busy_heartbeat_secs: u64,
    pub threat_audio_distance: f64,
}

#[derive(Debug, Clone, Deserialize, Serialize, PartialEq, Eq)]
pub enum LlmProvider {
    #[serde(rename = "openai_compat")]
    OpenAiCompat,
    #[serde(rename = "gemini")]
    Gemini,
}

#[derive(Debug, Clone, Deserialize, Serialize, PartialEq)]
pub struct System2Config {
    pub provider: LlmProvider,
    pub base_url: String,
    pub model: String,
    pub api_key_env: String,
    pub max_tool_steps: usize,
    pub max_llm_calls_per_minute: usize,
    pub max_chat_reply_chars: usize,
    pub request_timeout_secs: u64,
}

impl BrainConfig {
    pub fn load_from_path(path: impl AsRef<Path>) -> Result<Self> {
        let path = path.as_ref();
        let raw = fs::read_to_string(path)
            .with_context(|| format!("failed to read config {}", path.display()))?;
        let cfg: Self = toml::from_str(&raw)
            .with_context(|| format!("failed to parse config {}", path.display()))?;
        cfg.validate()?;
        Ok(cfg)
    }

    pub fn validate(&self) -> Result<()> {
        if !is_http_url(&self.mcp_url) {
            bail!("mcp_url must be an http:// or https:// URL");
        }
        if self.mind_dir.as_os_str().is_empty() {
            bail!("mind_dir must not be empty");
        }
        if self.world_id.trim().is_empty() {
            bail!("world_id must not be empty");
        }
        if self.system1.idle_heartbeat_secs == 0 {
            bail!("system1.idle_heartbeat_secs must be > 0");
        }
        if self.system1.busy_heartbeat_secs == 0 {
            bail!("system1.busy_heartbeat_secs must be > 0");
        }
        if !self.system1.threat_audio_distance.is_finite()
            || self.system1.threat_audio_distance < 0.0
        {
            bail!("system1.threat_audio_distance must be finite and >= 0");
        }
        if !is_http_url(&self.system2.base_url) {
            bail!("system2.base_url must be an http:// or https:// URL");
        }
        if self.system2.model.trim().is_empty() {
            bail!("system2.model must not be empty");
        }
        if self.system2.api_key_env.trim().is_empty() {
            bail!("system2.api_key_env must not be empty");
        }
        if self.system2.max_tool_steps == 0 {
            bail!("system2.max_tool_steps must be > 0");
        }
        if self.system2.max_llm_calls_per_minute == 0 {
            bail!("system2.max_llm_calls_per_minute must be > 0");
        }
        if self.system2.max_chat_reply_chars == 0 {
            bail!("system2.max_chat_reply_chars must be > 0");
        }
        if self.system2.request_timeout_secs == 0 {
            bail!("system2.request_timeout_secs must be > 0");
        }
        Ok(())
    }

    pub fn resolve_api_key(&self) -> Result<Option<String>> {
        let env_name = self.system2.api_key_env.trim();
        if let Ok(val) = std::env::var(env_name) {
            let trimmed = val.trim();
            if !trimmed.is_empty() {
                return Ok(Some(trimmed.to_string()));
            }
        }
        if is_loopback_url(&self.system2.base_url) {
            return Ok(None);
        }
        bail!("environment variable {env_name} must be set for non-loopback endpoint")
    }
}

fn is_http_url(url: &str) -> bool {
    let trimmed = url.trim();
    let Some(rest) = trimmed
        .strip_prefix("http://")
        .or_else(|| trimmed.strip_prefix("https://"))
    else {
        return false;
    };
    !extract_host(rest).is_empty()
}

fn is_loopback_url(url: &str) -> bool {
    let trimmed = url.trim();
    let Some(rest) = trimmed
        .strip_prefix("http://")
        .or_else(|| trimmed.strip_prefix("https://"))
    else {
        return false;
    };
    matches!(
        extract_host(rest).to_ascii_lowercase().as_str(),
        "127.0.0.1" | "localhost" | "::1" | "[::1]"
    )
}

fn extract_host(after_scheme: &str) -> &str {
    let authority = after_scheme
        .split(['/', '?', '#'])
        .next()
        .unwrap_or("");
    let host_port = authority
        .rsplit_once('@')
        .map_or(authority, |(_, hp)| hp);
    if let Some(end) = host_port.strip_prefix('[').and_then(|s| s.find(']')) {
        return &host_port[..end + 2];
    }
    host_port
        .split_once(':')
        .map_or(host_port, |(host, _)| host)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temp_config_path(name: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        std::env::temp_dir().join(format!("mine3d-brain-cfg-{name}-{nanos}.toml"))
    }

    #[test]
    fn loads_example_config_and_validates() {
        let example = Path::new(env!("CARGO_MANIFEST_DIR")).join("mine3d-brain.example.toml");
        let cfg = BrainConfig::load_from_path(example).expect("example config should load");
        assert_eq!(cfg.mcp_url, "http://127.0.0.1:8080");
        assert_eq!(cfg.world_id, "auto");
        assert_eq!(cfg.system1.chat_debounce_ms, 1500);
        assert_eq!(cfg.system1.idle_heartbeat_secs, 35);
        assert_eq!(cfg.system1.busy_heartbeat_secs, 90);
        assert_eq!(cfg.system2.provider, LlmProvider::OpenAiCompat);
        assert_eq!(cfg.system2.max_chat_reply_chars, 80);
    }

    #[test]
    fn rejects_invalid_config_fields() {
        let path = temp_config_path("bad");
        let raw = r#"
mcp_url = "ftp://127.0.0.1:8080"
mind_dir = "mine3d/brain"
world_id = "auto"

[system1]
chat_debounce_ms = 100
idle_heartbeat_secs = 0
busy_heartbeat_secs = 90
threat_audio_distance = 12.0

[system2]
provider = "gemini"
base_url = "https://generativelanguage.googleapis.com/v1beta"
model = "gemini-2.5-flash"
api_key_env = "GEMINI_API_KEY"
max_tool_steps = 4
max_llm_calls_per_minute = 10
max_chat_reply_chars = 80
request_timeout_secs = 30
"#;
        fs::write(&path, raw).unwrap();
        let res = BrainConfig::load_from_path(&path);
        let _ = fs::remove_file(&path);
        assert!(res.is_err());
    }

    #[test]
    fn allows_missing_key_only_for_loopback_endpoints() {
        let var_missing = "MINE3D_BRAIN_TEST_UNSET_KEY_918273";
        let mut cfg = BrainConfig {
            mcp_url: "http://127.0.0.1:8080".into(),
            mind_dir: PathBuf::from("mine3d/brain"),
            world_id: "auto".into(),
            system1: System1Config {
                chat_debounce_ms: 1500,
                idle_heartbeat_secs: 35,
                busy_heartbeat_secs: 90,
                threat_audio_distance: 12.0,
            },
            system2: System2Config {
                provider: LlmProvider::OpenAiCompat,
                base_url: "http://127.0.0.1:11434/v1".into(),
                model: "local".into(),
                api_key_env: var_missing.into(),
                max_tool_steps: 4,
                max_llm_calls_per_minute: 12,
                max_chat_reply_chars: 80,
                request_timeout_secs: 30,
            },
        };
        assert_eq!(cfg.resolve_api_key().unwrap(), None);

        cfg.system2.base_url = "http://localhost:8081/v1".into();
        assert_eq!(cfg.resolve_api_key().unwrap(), None);

        cfg.system2.base_url = "http://[::1]:8081/v1".into();
        assert_eq!(cfg.resolve_api_key().unwrap(), None);

        cfg.system2.base_url = "https://openrouter.ai/api/v1".into();
        assert!(cfg.resolve_api_key().is_err());
    }
}
