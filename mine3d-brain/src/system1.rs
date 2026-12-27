use crate::config::System1Config;
use crate::events::WorldEvent;
use serde_json::Value;
use std::time::{Duration, Instant};

const THREAT_AUDIO_NEEDLES: &[&str] = &[
    "creeper",
    "tnt",
    "explode",
    "skeleton.shoot",
    "zombie",
    "spider",
    "witch",
    "warden",
    "ghast",
    "phantom",
    "blaze",
    "pillager",
    "vindicator",
    "ravager",
    "evoker",
    "hoglin",
    "piglin",
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WakeReason {
    Immediate,
    DebouncedChat,
    Heartbeat,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum EventClassification {
    Drop,
    Immediate,
    DebouncedChat,
}

pub fn classify_event(event: &WorldEvent, threat_audio_distance: f64) -> EventClassification {
    match event {
        WorldEvent::ChatMessage { is_self: true, .. } => EventClassification::Drop,
        WorldEvent::ChatMessage {
            text,
            is_self: false,
            ..
        } => {
            if text.trim().is_empty() {
                EventClassification::Drop
            } else {
                EventClassification::DebouncedChat
            }
        }
        WorldEvent::DamageTaken { .. }
        | WorldEvent::GoalCompleted { .. }
        | WorldEvent::BuildCompleted { .. }
        | WorldEvent::ReflexInterrupt { .. } => EventClassification::Immediate,
        WorldEvent::SalienceEvent { alert } => {
            if is_salient_alert(alert) {
                EventClassification::Immediate
            } else {
                EventClassification::Drop
            }
        }
        WorldEvent::AudioPing {
            sound_id, distance, ..
        } => {
            let lowered = sound_id.to_ascii_lowercase();
            let threatening = THREAT_AUDIO_NEEDLES.iter().any(|n| lowered.contains(n));
            if threatening && *distance <= threat_audio_distance {
                EventClassification::Immediate
            } else {
                EventClassification::Drop
            }
        }
    }
}

fn is_salient_alert(alert: &Value) -> bool {
    let alert_type = alert.get("type").and_then(Value::as_str).unwrap_or("");
    let change = alert.get("change").and_then(Value::as_str).unwrap_or("");
    let reason = alert.get("reason").and_then(Value::as_str).unwrap_or("");
    matches!(
        alert_type,
        "hazard_appeared" | "blueprint_block_modified" | "MISSING_MATERIALS"
    ) || matches!(change, "CONTENTS_CHANGED" | "MISSING_MATERIALS")
        || reason == "MISSING_MATERIALS"
}

#[derive(Debug)]
pub struct System1Gate {
    chat_debounce: Duration,
    idle_heartbeat: Duration,
    busy_heartbeat: Duration,
    threat_audio_distance: f64,
    pending: Vec<WorldEvent>,
    has_immediate: bool,
    immediate_since: Option<Instant>,
    chat_debounce_deadline: Option<Instant>,
    last_wake: Instant,
    is_busy: bool,
}

impl System1Gate {
    pub fn new(cfg: &System1Config, now: Instant) -> Self {
        Self {
            chat_debounce: Duration::from_millis(cfg.chat_debounce_ms),
            idle_heartbeat: Duration::from_secs(cfg.idle_heartbeat_secs),
            busy_heartbeat: Duration::from_secs(cfg.busy_heartbeat_secs),
            threat_audio_distance: cfg.threat_audio_distance,
            pending: Vec::new(),
            has_immediate: false,
            immediate_since: None,
            chat_debounce_deadline: None,
            last_wake: now,
            is_busy: false,
        }
    }

    pub fn set_busy(&mut self, busy: bool) {
        self.is_busy = busy;
    }

    pub fn is_busy(&self) -> bool {
        self.is_busy
    }

    pub fn push(&mut self, event: WorldEvent, now: Instant) -> bool {
        match classify_event(&event, self.threat_audio_distance) {
            EventClassification::Drop => false,
            EventClassification::Immediate => {
                self.pending.push(event);
                self.has_immediate = true;
                self.immediate_since.get_or_insert(now);
                true
            }
            EventClassification::DebouncedChat => {
                self.pending.push(event);
                self.chat_debounce_deadline = Some(now + self.chat_debounce);
                false
            }
        }
    }

    pub fn next_deadline(&self) -> Instant {
        if let Some(immediate) = self.immediate_since {
            return immediate;
        }
        let heartbeat = self.last_wake + self.heartbeat_duration();
        match self.chat_debounce_deadline {
            Some(chat) if chat < heartbeat => chat,
            _ => heartbeat,
        }
    }

    pub fn poll_wake(&mut self, now: Instant) -> Option<(WakeReason, Vec<WorldEvent>)> {
        let reason = if self.has_immediate {
            WakeReason::Immediate
        } else if self.chat_debounce_deadline.is_some_and(|d| now >= d) {
            WakeReason::DebouncedChat
        } else if now >= self.last_wake + self.heartbeat_duration() {
            WakeReason::Heartbeat
        } else {
            return None;
        };

        self.has_immediate = false;
        self.immediate_since = None;
        self.chat_debounce_deadline = None;
        self.last_wake = now;
        let events = std::mem::take(&mut self.pending);
        Some((reason, events))
    }

    fn heartbeat_duration(&self) -> Duration {
        if self.is_busy {
            self.busy_heartbeat
        } else {
            self.idle_heartbeat
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn cfg() -> System1Config {
        System1Config {
            chat_debounce_ms: 1500,
            idle_heartbeat_secs: 35,
            busy_heartbeat_secs: 90,
            threat_audio_distance: 12.0,
        }
    }

    #[test]
    fn drops_self_chat_blank_chat_and_ambient_audio() {
        assert_eq!(
            classify_event(
                &WorldEvent::ChatMessage {
                    sender: "bot".into(),
                    text: "hi".into(),
                    tick: 1,
                    is_self: true,
                },
                12.0
            ),
            EventClassification::Drop
        );
        assert_eq!(
            classify_event(
                &WorldEvent::ChatMessage {
                    sender: "alex".into(),
                    text: "   ".into(),
                    tick: 2,
                    is_self: false,
                },
                12.0
            ),
            EventClassification::Drop
        );
        assert_eq!(
            classify_event(
                &WorldEvent::AudioPing {
                    sound_id: "minecraft:block.grass.step".into(),
                    relative_direction: "ahead".into(),
                    distance: 2.0,
                    tick: 3,
                },
                12.0
            ),
            EventClassification::Drop
        );
        assert_eq!(
            classify_event(
                &WorldEvent::AudioPing {
                    sound_id: "minecraft:entity.creeper.primed".into(),
                    relative_direction: "behind".into(),
                    distance: 25.0,
                    tick: 4,
                },
                12.0
            ),
            EventClassification::Drop
        );
        assert_eq!(
            classify_event(
                &WorldEvent::AudioPing {
                    sound_id: "minecraft:entity.slime.jump".into(),
                    relative_direction: "left".into(),
                    distance: 4.0,
                    tick: 5,
                },
                12.0
            ),
            EventClassification::Drop
        );
    }

    #[test]
    fn classifies_threats_salience_and_chat_correctly() {
        assert_eq!(
            classify_event(
                &WorldEvent::ChatMessage {
                    sender: "steve".into(),
                    text: "come here".into(),
                    tick: 1,
                    is_self: false,
                },
                12.0
            ),
            EventClassification::DebouncedChat
        );
        assert_eq!(
            classify_event(
                &WorldEvent::AudioPing {
                    sound_id: "minecraft:entity.creeper.primed".into(),
                    relative_direction: "left".into(),
                    distance: 12.0,
                    tick: 2,
                },
                12.0
            ),
            EventClassification::Immediate
        );
        assert_eq!(
            classify_event(
                &WorldEvent::DamageTaken {
                    source: "skeleton".into(),
                    amount: 2.0,
                    tick: 3,
                },
                12.0
            ),
            EventClassification::Immediate
        );
        assert_eq!(
            classify_event(
                &WorldEvent::SalienceEvent {
                    alert: json!({"type": "hazard_appeared"}),
                },
                12.0
            ),
            EventClassification::Immediate
        );
        assert_eq!(
            classify_event(
                &WorldEvent::SalienceEvent {
                    alert: json!({"type": "interactable_changed", "change": "CONTENTS_CHANGED"}),
                },
                12.0
            ),
            EventClassification::Immediate
        );
        assert_eq!(
            classify_event(
                &WorldEvent::SalienceEvent {
                    alert: json!({"type": "blueprint_block_modified"}),
                },
                12.0
            ),
            EventClassification::Immediate
        );
        assert_eq!(
            classify_event(
                &WorldEvent::SalienceEvent {
                    alert: json!({"type": "cell_first_observed"}),
                },
                12.0
            ),
            EventClassification::Drop
        );
        assert_eq!(
            classify_event(
                &WorldEvent::SalienceEvent {
                    alert: json!({"reason": "MISSING_MATERIALS"}),
                },
                12.0
            ),
            EventClassification::Immediate
        );
    }

    #[test]
    fn debounces_chat_and_adapts_heartbeat_when_busy() {
        let start = Instant::now();
        let mut gate = System1Gate::new(&cfg(), start);
        assert_eq!(gate.next_deadline(), start + Duration::from_secs(35));

        gate.set_busy(true);
        assert_eq!(gate.next_deadline(), start + Duration::from_secs(90));

        assert!(!gate.push(
            WorldEvent::ChatMessage {
                sender: "steve".into(),
                text: "hey".into(),
                tick: 1,
                is_self: false,
            },
            start + Duration::from_secs(1),
        ));
        assert_eq!(
            gate.next_deadline(),
            start + Duration::from_millis(2500)
        );
        assert!(gate.poll_wake(start + Duration::from_millis(2000)).is_none());

        let (reason, events) = gate
            .poll_wake(start + Duration::from_millis(2500))
            .expect("debounced chat wake");
        assert_eq!(reason, WakeReason::DebouncedChat);
        assert_eq!(events.len(), 1);
    }

    #[test]
    fn immediate_event_preempts_debounce_and_preserves_pending_chat() {
        let start = Instant::now();
        let mut gate = System1Gate::new(&cfg(), start);
        gate.push(
            WorldEvent::ChatMessage {
                sender: "steve".into(),
                text: "watch out".into(),
                tick: 1,
                is_self: false,
            },
            start,
        );
        assert!(gate.push(
            WorldEvent::DamageTaken {
                source: "creeper".into(),
                amount: 6.0,
                tick: 2,
            },
            start + Duration::from_millis(200),
        ));
        let (reason, events) = gate
            .poll_wake(start + Duration::from_millis(200))
            .expect("immediate wake");
        assert_eq!(reason, WakeReason::Immediate);
        assert_eq!(events.len(), 2);
    }
}
