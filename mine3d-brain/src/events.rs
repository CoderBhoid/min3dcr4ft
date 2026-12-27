use serde::{Deserialize, Serialize};
use serde_json::Value;

#[derive(Debug, Clone, Deserialize, Serialize, PartialEq)]
#[serde(tag = "type")]
pub enum WorldEvent {
    #[serde(rename = "audio_ping")]
    AudioPing {
        #[serde(rename = "soundId")]
        sound_id: String,
        #[serde(rename = "relativeDirection")]
        relative_direction: String,
        distance: f64,
        tick: i64,
    },
    #[serde(rename = "damage_taken")]
    DamageTaken {
        source: String,
        amount: f32,
        tick: i64,
    },
    #[serde(rename = "chat_message")]
    ChatMessage {
        sender: String,
        text: String,
        tick: i64,
        #[serde(default, rename = "isSelf")]
        is_self: bool,
    },
    #[serde(rename = "reflex_interrupt")]
    ReflexInterrupt {
        reason: String,
        pos: String,
        #[serde(rename = "suggestedDetour")]
        suggested_detour: bool,
        tick: i64,
    },
    #[serde(rename = "salience_event")]
    SalienceEvent { alert: Value },
    #[serde(rename = "goal_completed")]
    GoalCompleted {
        #[serde(rename = "goalType")]
        goal_type: String,
        summary: String,
        #[serde(rename = "finalPos")]
        final_pos: String,
        tick: i64,
    },
    #[serde(rename = "build_completed")]
    BuildCompleted {
        mode: String,
        #[serde(rename = "jobId")]
        job_id: String,
        #[serde(rename = "blueprintId")]
        blueprint_id: String,
        #[serde(rename = "placedBlocks")]
        placed_blocks: i32,
        #[serde(rename = "totalBlocks")]
        total_blocks: i32,
        #[serde(rename = "failedBlocks")]
        failed_blocks: i32,
        #[serde(rename = "isUndo")]
        is_undo: bool,
        anchor: String,
        tick: i64,
    },
}

impl WorldEvent {
    pub fn to_compact_summary(&self) -> String {
        match self {
            Self::AudioPing {
                sound_id,
                relative_direction,
                distance,
                tick,
            } => format!(
                "audio_ping t={tick} sound={sound_id} dir={relative_direction} dist={distance:.1}"
            ),
            Self::DamageTaken {
                source,
                amount,
                tick,
            } => format!("damage_taken t={tick} source={source} amount={amount:.1}"),
            Self::ChatMessage {
                sender,
                text,
                tick,
                is_self,
            } => format!("chat t={tick} self={is_self} {sender}: {text}"),
            Self::ReflexInterrupt {
                reason,
                pos,
                suggested_detour,
                tick,
            } => format!(
                "reflex_interrupt t={tick} reason={reason} pos={pos} detour={suggested_detour}"
            ),
            Self::SalienceEvent { alert } => format!("salience_event {alert}"),
            Self::GoalCompleted {
                goal_type,
                summary,
                final_pos,
                tick,
            } => format!("goal_completed t={tick} type={goal_type} pos={final_pos} {summary}"),
            Self::BuildCompleted {
                mode,
                job_id,
                blueprint_id,
                placed_blocks,
                total_blocks,
                failed_blocks,
                is_undo,
                anchor,
                tick,
            } => format!(
                "build_completed t={tick} mode={mode} job={job_id} bp={blueprint_id} placed={placed_blocks}/{total_blocks} failed={failed_blocks} undo={is_undo} anchor={anchor}"
            ),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_all_spatial_json_event_variants() {
        let cases = vec![
            r#"{"type":"audio_ping","soundId":"minecraft:entity.creeper.primed","relativeDirection":"left","distance":5.5,"tick":10}"#,
            r#"{"type":"damage_taken","source":"zombie","amount":3.0,"tick":11}"#,
            r#"{"type":"chat_message","sender":"steve","text":"yo","tick":12}"#,
            r#"{"type":"chat_message","sender":"bot","text":"echo","tick":13,"isSelf":true}"#,
            r#"{"type":"reflex_interrupt","reason":"LAVA_OBSTRUCTION","pos":"1,64,-2","suggestedDetour":true,"tick":14}"#,
            r#"{"type":"salience_event","alert":{"type":"hazard_appeared","key":{"dimension":"minecraft:overworld","cx":0,"cy":4,"cz":0},"hazard":{"pos":"1,64,1","kind":"LAVA","severity":10,"observedTick":15},"tick":15}}"#,
            r#"{"type":"goal_completed","goalType":"move_to","summary":"Arrived","finalPos":"10,64,10","tick":16}"#,
            r#"{"type":"build_completed","mode":"survival","jobId":"job-1","blueprintId":"bp-1","placedBlocks":12,"totalBlocks":12,"failedBlocks":0,"isUndo":false,"anchor":"0,64,0","tick":17}"#,
        ];

        for raw in cases {
            let ev: WorldEvent = serde_json::from_str(raw).expect(raw);
            assert!(!ev.to_compact_summary().is_empty());
        }
    }

    #[test]
    fn chat_is_self_defaults_to_false() {
        let raw = r#"{"type":"chat_message","sender":"alex","text":"hi","tick":7}"#;
        let ev: WorldEvent = serde_json::from_str(raw).unwrap();
        assert_eq!(
            ev,
            WorldEvent::ChatMessage {
                sender: "alex".into(),
                text: "hi".into(),
                tick: 7,
                is_self: false,
            }
        );
    }
}
