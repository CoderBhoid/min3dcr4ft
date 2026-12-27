use crate::llm::ToolDef;
use anyhow::{Context, Result, bail};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};

pub const MAX_JOURNAL_ENTRIES: usize = 20;

const DEFAULT_PERSONA: &str = "\
You are an autonomous Minecraft player living in a survival world.\n\
Act grounded in what you observe via Mine3D tools.\n\
Survival tools:\n\
- When MISSING_MATERIALS fires, use craft_item for planks, sticks, crafting tables, torches, or tools (place a crafting_table if CRAFTING_TABLE_REQUIRED).\n\
- Use equip_armor(auto_best=true) when picking up better gear, equip_item for offhand/mainhand, chest_transfer to store or pull supplies, and drop_item to hand items to teammates.\n\
Chat rules:\n\
- Keep replies to one short lowercase line, at most 80 characters.\n\
- Never narrate tool calls, coordinates dumps, or internal thoughts.\n\
- Do not spam; stay silent when nothing needs a reply.\n";

#[derive(Debug, Clone, Deserialize, Serialize, PartialEq, Eq)]
pub struct Agenda {
    pub long_term_goal: String,
    pub active_subgoals: Vec<String>,
    pub idle_hobbies: Vec<String>,
}

impl Default for Agenda {
    fn default() -> Self {
        Self {
            long_term_goal: "Establish a safe shelter and survive".into(),
            active_subgoals: vec!["Survey surroundings".into()],
            idle_hobbies: vec!["Tidy storage".into(), "Scout nearby terrain".into()],
        }
    }
}

#[derive(Debug, Clone, Deserialize, Serialize, PartialEq, Eq, Default)]
pub struct SocialEntry {
    pub notes: String,
    pub open_promises: Vec<String>,
}

#[derive(Debug, Clone)]
pub struct MindStore {
    root: PathBuf,
    pub persona: String,
    pub agenda: Agenda,
    pub journal: Vec<String>,
    pub social: BTreeMap<String, SocialEntry>,
}

pub fn sanitize_world_id(raw: &str) -> String {
    let mut out = String::new();
    let mut prev_sep = false;
    for ch in raw.chars() {
        if ch.is_ascii_alphanumeric() || ch == '-' {
            out.push(ch);
            prev_sep = false;
        } else if !prev_sep && !out.is_empty() {
            out.push('_');
            prev_sep = true;
        }
    }
    let trimmed = out.trim_matches('_');
    if trimmed.is_empty() {
        return "default".into();
    }
    trimmed.chars().take(64).collect()
}

pub fn sanitize_chat_reply(raw: &str, max_chars: usize) -> Option<String> {
    if max_chars == 0 {
        return None;
    }
    let mut collapsed = raw.split_whitespace().collect::<Vec<_>>().join(" ");
    loop {
        let mut chars = collapsed.chars();
        let Some(first) = chars.next() else {
            return None;
        };
        let Some(last) = chars.next_back() else {
            break;
        };
        if matches!(first, '"' | '\'' | '`') && first == last {
            collapsed = chars.as_str().trim().to_string();
        } else {
            break;
        }
    }
    let lowered = collapsed.trim().to_lowercase();
    if lowered.is_empty() {
        return None;
    }
    let count = lowered.chars().count();
    if count <= max_chars {
        return Some(lowered);
    }
    let mut prefix: String = lowered.chars().take(max_chars).collect();
    if let Some(boundary) = prefix.rfind(char::is_whitespace)
        && boundary > 0
    {
        prefix.truncate(boundary);
    }
    let trimmed = prefix.trim().to_string();
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed)
    }
}

pub fn mind_tool_defs() -> Vec<ToolDef> {
    vec![
        ToolDef {
            name: "update_agenda".into(),
            description: "Update the persistent long-term goal, active subgoals, or idle hobbies."
                .into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "long_term_goal": { "type": "string" },
                    "active_subgoals": { "type": "array", "items": { "type": "string" } },
                    "idle_hobbies": { "type": "array", "items": { "type": "string" } }
                }
            }),
        },
        ToolDef {
            name: "append_journal".into(),
            description: "Append a concise entry to the persistent world journal (keeps last 20)."
                .into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "entry": { "type": "string" }
                },
                "required": ["entry"]
            }),
        },
        ToolDef {
            name: "update_social_note".into(),
            description: "Update persistent notes and open promises for another player.".into(),
            parameters: json!({
                "type": "object",
                "properties": {
                    "player": { "type": "string" },
                    "notes": { "type": "string" },
                    "open_promises": { "type": "array", "items": { "type": "string" } }
                },
                "required": ["player"]
            }),
        },
    ]
}

pub fn is_mind_tool(name: &str) -> bool {
    matches!(
        name,
        "update_agenda" | "append_journal" | "update_social_note"
    )
}

impl MindStore {
    pub fn root(&self) -> &Path {
        &self.root
    }

    pub fn load_or_init(mind_dir: &Path, world_id: &str) -> Result<Self> {
        let root = mind_dir.join(sanitize_world_id(world_id));
        fs::create_dir_all(&root)
            .with_context(|| format!("failed to create mind dir {}", root.display()))?;

        let persona_path = root.join("persona.md");
        if !persona_path.exists() {
            write_atomic(&persona_path, DEFAULT_PERSONA)?;
        }
        let persona = fs::read_to_string(&persona_path)
            .with_context(|| format!("failed to read {}", persona_path.display()))?;

        let agenda_path = root.join("agenda.json");
        if !agenda_path.exists() {
            let encoded = serde_json::to_string_pretty(&Agenda::default())?;
            write_atomic(&agenda_path, &encoded)?;
        }
        let agenda_raw = fs::read_to_string(&agenda_path)
            .with_context(|| format!("failed to read {}", agenda_path.display()))?;
        let agenda: Agenda = serde_json::from_str(&agenda_raw)
            .with_context(|| format!("failed to parse {}", agenda_path.display()))?;

        let journal_path = root.join("journal.md");
        if !journal_path.exists() {
            write_atomic(&journal_path, "")?;
        }
        let journal_raw = fs::read_to_string(&journal_path)
            .with_context(|| format!("failed to read {}", journal_path.display()))?;
        let mut journal = parse_journal_lines(&journal_raw);
        trim_journal(&mut journal);

        let social_path = root.join("social.json");
        if !social_path.exists() {
            write_atomic(&social_path, "{}")?;
        }
        let social_raw = fs::read_to_string(&social_path)
            .with_context(|| format!("failed to read {}", social_path.display()))?;
        let social: BTreeMap<String, SocialEntry> = serde_json::from_str(&social_raw)
            .with_context(|| format!("failed to parse {}", social_path.display()))?;

        Ok(Self {
            root,
            persona,
            agenda,
            journal,
            social,
        })
    }

    pub fn save_all(&self) -> Result<()> {
        fs::create_dir_all(&self.root)?;
        write_atomic(&self.root.join("persona.md"), &self.persona)?;
        write_atomic(
            &self.root.join("agenda.json"),
            &serde_json::to_string_pretty(&self.agenda)?,
        )?;
        write_atomic(&self.root.join("journal.md"), &format_journal(&self.journal))?;
        write_atomic(
            &self.root.join("social.json"),
            &serde_json::to_string_pretty(&self.social)?,
        )?;
        Ok(())
    }

    pub fn execute_mind_tool(&mut self, name: &str, args: &Value) -> Result<String> {
        match name {
            "update_agenda" => {
                if let Some(goal) = args.get("long_term_goal").and_then(Value::as_str) {
                    self.agenda.long_term_goal = goal.trim().to_string();
                }
                if let Some(items) = args.get("active_subgoals").and_then(Value::as_array) {
                    self.agenda.active_subgoals = string_list(items);
                }
                if let Some(items) = args.get("idle_hobbies").and_then(Value::as_array) {
                    self.agenda.idle_hobbies = string_list(items);
                }
                write_atomic(
                    &self.root.join("agenda.json"),
                    &serde_json::to_string_pretty(&self.agenda)?,
                )?;
                Ok(json!({"ok": true, "agenda": self.agenda}).to_string())
            }
            "append_journal" => {
                let entry = args
                    .get("entry")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .context("entry must be a non-empty string")?;
                let single_line = entry.split_whitespace().collect::<Vec<_>>().join(" ");
                self.journal.push(single_line);
                trim_journal(&mut self.journal);
                write_atomic(&self.root.join("journal.md"), &format_journal(&self.journal))?;
                Ok(json!({"ok": true, "entries": self.journal.len()}).to_string())
            }
            "update_social_note" => {
                let player = args
                    .get("player")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .context("player must be a non-empty string")?;
                let entry = self.social.entry(player.to_string()).or_default();
                if let Some(notes) = args.get("notes").and_then(Value::as_str) {
                    entry.notes = notes.trim().to_string();
                }
                if let Some(items) = args.get("open_promises").and_then(Value::as_array) {
                    entry.open_promises = string_list(items);
                }
                let updated = entry.clone();
                write_atomic(
                    &self.root.join("social.json"),
                    &serde_json::to_string_pretty(&self.social)?,
                )?;
                Ok(json!({"ok": true, "player": player, "entry": updated}).to_string())
            }
            _ => bail!("unknown mind tool: {name}"),
        }
    }

    pub fn render_prompt_context(&self) -> String {
        let mut out = String::new();
        out.push_str("## Persona\n");
        out.push_str(self.persona.trim());
        out.push_str("\n\n## Agenda\n");
        out.push_str(&format!("Long-term goal: {}\n", self.agenda.long_term_goal));
        if !self.agenda.active_subgoals.is_empty() {
            out.push_str(&format!(
                "Active subgoals: {}\n",
                self.agenda.active_subgoals.join("; ")
            ));
        }
        if !self.agenda.idle_hobbies.is_empty() {
            out.push_str(&format!(
                "Idle hobbies: {}\n",
                self.agenda.idle_hobbies.join("; ")
            ));
        }
        if !self.social.is_empty() {
            out.push_str("\n## Social Notes\n");
            for (player, entry) in &self.social {
                out.push_str(&format!("- {player}: {}", entry.notes));
                if !entry.open_promises.is_empty() {
                    out.push_str(&format!(" [promises: {}]", entry.open_promises.join(", ")));
                }
                out.push('\n');
            }
        }
        if !self.journal.is_empty() {
            out.push_str("\n## Recent Journal\n");
            for line in &self.journal {
                out.push_str(&format!("- {line}\n"));
            }
        }
        out
    }
}

fn string_list(items: &[Value]) -> Vec<String> {
    items
        .iter()
        .filter_map(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToString::to_string)
        .collect()
}

fn parse_journal_lines(raw: &str) -> Vec<String> {
    raw.lines()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .map(|l| l.strip_prefix("- ").unwrap_or(l).trim().to_string())
        .filter(|l| !l.is_empty())
        .collect()
}

fn trim_journal(entries: &mut Vec<String>) {
    if entries.len() > MAX_JOURNAL_ENTRIES {
        let drop_count = entries.len() - MAX_JOURNAL_ENTRIES;
        entries.drain(0..drop_count);
    }
}

fn format_journal(entries: &[String]) -> String {
    if entries.is_empty() {
        return String::new();
    }
    let mut out = entries
        .iter()
        .map(|e| format!("- {e}"))
        .collect::<Vec<_>>()
        .join("\n");
    out.push('\n');
    out
}

fn write_atomic(path: &Path, content: &str) -> Result<()> {
    let mut tmp = path.as_os_str().to_os_string();
    tmp.push(".tmp");
    let tmp_path = PathBuf::from(tmp);
    fs::write(&tmp_path, content)
        .with_context(|| format!("failed to write temp file {}", tmp_path.display()))?;
    fs::rename(&tmp_path, path)
        .with_context(|| format!("failed to replace {}", path.display()))?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temp_dir(name: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        std::env::temp_dir().join(format!("mine3d-brain-mind-{name}-{nanos}"))
    }

    #[test]
    fn sanitizes_world_id_against_path_traversal() {
        assert_eq!(sanitize_world_id("../../etc/passwd"), "etc_passwd");
        assert_eq!(sanitize_world_id("world:overworld/1"), "world_overworld_1");
        assert_eq!(sanitize_world_id("///..."), "default");
    }

    #[test]
    fn sanitizes_chat_reply_single_line_lowercase_utf8_safe() {
        assert_eq!(
            sanitize_chat_reply("  \"Hello\n\nWorld!\"  ", 80),
            Some("hello world!".into())
        );
        assert_eq!(sanitize_chat_reply("   \n\t  ", 80), None);
        assert_eq!(sanitize_chat_reply("\"\"", 80), None);
        let long =
            "On My Way Right Now To Gather Some Oak Logs Near The River Bank And Then Build Shelter";
        let out = sanitize_chat_reply(long, 30).unwrap();
        assert!(out.chars().count() <= 30);
        assert!(!out.contains('\n'));
        assert_eq!(out, out.to_lowercase());

        let utf8 = "héllo wörld café résumé";
        let out_utf8 = sanitize_chat_reply(utf8, 10).unwrap();
        assert!(out_utf8.chars().count() <= 10);
    }

    #[test]
    fn initializes_defaults_without_overwriting_and_trims_journal() {
        let dir = temp_dir("persist");
        let mut store = MindStore::load_or_init(&dir, "smp/main").unwrap();
        assert!(store.root().join("persona.md").exists());
        assert!(store.root().join("agenda.json").exists());
        assert!(store.root().join("journal.md").exists());
        assert!(store.root().join("social.json").exists());

        fs::write(store.root().join("persona.md"), "custom persona").unwrap();
        for i in 0..25 {
            store
                .execute_mind_tool("append_journal", &json!({"entry": format!("entry {i}")}))
                .unwrap();
        }
        store
            .execute_mind_tool(
                "update_agenda",
                &json!({"long_term_goal": "build dock", "active_subgoals": ["get oak"]}),
            )
            .unwrap();
        store
            .execute_mind_tool(
                "update_social_note",
                &json!({"player": "alex", "notes": "friendly", "open_promises": ["share iron"]}),
            )
            .unwrap();

        let reloaded = MindStore::load_or_init(&dir, "smp/main").unwrap();
        assert_eq!(reloaded.persona, "custom persona");
        assert_eq!(reloaded.agenda.long_term_goal, "build dock");
        assert_eq!(reloaded.agenda.active_subgoals, vec!["get oak"]);
        assert_eq!(reloaded.journal.len(), MAX_JOURNAL_ENTRIES);
        assert!(reloaded.journal.last().unwrap().contains("entry 24"));
        assert!(!reloaded.journal.first().unwrap().contains("entry 0"));
        assert_eq!(reloaded.social["alex"].notes, "friendly");
        assert_eq!(reloaded.social["alex"].open_promises, vec!["share iron"]);

        let prompt = reloaded.render_prompt_context();
        assert!(prompt.contains("custom persona"));
        assert!(prompt.contains("build dock"));
        assert!(prompt.contains("alex"));

        let _ = fs::remove_dir_all(&dir);
    }
}
