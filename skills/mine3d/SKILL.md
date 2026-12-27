---
name: mine3d
description: Set up Mine3D on Minecraft Java Edition 26.4.1 (Fabric) and play Minecraft autonomously over its embedded MCP JSON-RPC + SSE bridge. Use whenever the user asks to install, launch, connect to, or control a Minecraft agent through Mine3D.
---

# Mine3D Agent Skill

Mine3D exposes a local MCP server (`http://127.0.0.1:8080/mcp`), an SSE event stream (`http://127.0.0.1:8080/mcp/sse`), and a health probe (`http://127.0.0.1:8080/health`) inside a split-source Fabric `26.4.1` mod.

Read [references/mcp-tools.md](references/mcp-tools.md) when calling tools or constructing `GeometryOp` DSL payloads.

## Workflow 1: Local Setup & Launch

### Prerequisites
- Java `25` (`JAVA_HOME` pointing to JDK 25)
- Minecraft Java Edition `26.4.1` with Fabric Loader `0.20.1+` and Fabric API `0.170.1+26.4.1`

### Option A: Build and install the Jar-in-Jar mod
```bash
JAVA_HOME=/path/to/jdk-25 ./gradlew :mine3d-mc-adapter:build
```
Copy `mine3d-mc-adapter/build/libs/mine3d-0.1.0-SNAPSHOT.jar` into your Prism Launcher or Fabric instance `mods/` directory. It bundles `mine3d-spatial`, `mine3d-builder`, `mine3d-body`, and `mine3d-bridge` under `META-INF/jars/`.

### Option B: Launch the dev client directly
```bash
JAVA_HOME=/path/to/jdk-25 ./gradlew :mine3d-mc-adapter:runClient
```
Pass `--args="--quickPlaySingleplayer <world_name>"` to load a local world automatically.

### Configure `config/mine3d.json`
Defaults created on first launch:
- `host`: `"127.0.0.1"`, `port`: `8080`, `allowNonLoopback`: `false`
- `maxRequestsPerSecond`: `30`, `maxChatLength`: `120`, `minChatIntervalMs`: `1500`, `sessionIdleSeconds`: `300`, `commandTimeoutMs`: `2000`
- `autoDisablePauseOnLostFocus`: `true` (disables singleplayer pause only while an MCP session is active, then restores your previous setting)
- `allowedChatCommands`: `[]` (slash commands are blocked unless explicitly allowlisted)
- `naturalLookEnabled`: `true`, `aimToleranceDegrees`: `4.5`, `settleTicksBeforeAct`: `1`, `postActHoldTicks`: `3`
- `parkourEnabled`: `true`, `bridgingEnabled`: `true`, `bridgeStyle`: `"ninja"` (`"ninja"` | `"safe"`), `bridgeHumanJitterTicks`: `1`, `bridgeBlockWhitelist`: expendable blocks only (`cobblestone`, `dirt`, `stone`, planks, etc.)

### Verify readiness
Poll until `worldReady` is `true`:
```bash
curl -sf http://127.0.0.1:8080/health
```
Expected JSON: `{"ok":true,"worldReady":true,"activeSessions":0,"port":8080}`.

## Workflow 2: Connect & Play Autonomously

### 1. MCP Handshake
1. `POST /mcp` with `initialize`:
   ```json
   {
     "jsonrpc": "2.0",
     "id": 1,
     "method": "initialize",
     "params": {
       "protocolVersion": "2025-03-26",
       "capabilities": {},
       "clientInfo": {"name": "my-agent", "version": "1.0"}
     }
   }
   ```
2. Save the `Mcp-Session-Id` response header (HTTP headers are case-insensitive) and include it on every subsequent request.
3. Send `notifications/initialized` (no `id`, expects HTTP `202`):
   ```json
   {"jsonrpc": "2.0", "method": "notifications/initialized"}
   ```
4. Call `tools/list` once to inspect the 27 registered tools and schemas.

### 2. Subscribe or Poll Events
- **Streaming:** Open `GET http://127.0.0.1:8080/mcp/sse` (`Accept: text/event-stream`). Listen for `event: ready` followed by `event: world_event` JSON frames (`audio_ping`, `damage_taken`, `chat_message` with `isSelf`, `reflex_interrupt`, `salience_event`, `goal_completed`, `build_completed`), plus `: keepalive` comments every 15s.
- **Polling:** Call `poll_ephemeral_events` with `{"drain": true, "limit": 30}` before making high-level decisions to read directional `audio_ping` threats, `chat_message` (check `isSelf`), `salience_event` (`CONTENTS_CHANGED`, `interactable_changed`), `goal_completed`, `build_completed`, and `reflex_interrupt` notices.

### 3. Perceive Efficiently
- Call `get_ego_view` (defaults to compact ASCII under 4 KB; pass `{"detail": "raw"}` only for debugging).
  - Inner-shell legend: `@` self, `.` walkable flat, `#` wall, `^` step-up, `v` safe drop, `!` hazard, `~` fluid, space unmapped.
  - Use egocentric coordinates for local awareness and absolute `[x, y, z]` only for map memory, navigation goals, and blueprints.
- Call `query_spatial_map` to inspect explored 3D `16x16x16` cells, landmarks, interactables, and tags without walking back.
- Call `lidar_scan` for precise raycast distances/normals and `find_flat_site` before placing structures.
- Tag useful locations (`main_base`, `storage_room`, `oak_farm`) with `tag_landmark`.

### 4. Navigate, Manage Inventory & Survive
Issue high-level goals instead of per-tick keypresses:
- `move_to`: pathfind to `[x, y, z]` (optional `arrival_radius`). Uses corner-safe diagonals, parkour `JUMP_GAP` (1-block flat/step-up/drop, 2- and 3-block sprint jumps with headroom and pit checks), and `BRIDGE_STEP` across wide chasms (`ninja` 45-degree speedbridge with automatic `SAFE_SNEAK` downgrade over lava or lethal drops; halts crouched with `MISSING_MATERIALS` if bridge blocks hit zero).
- `explore_radius`: walk expanding rings around a center coordinate.
- `gather_resource`: locate, auto-equip best tool, walk to, aim, mine, and collect `item_id` up to `count`.
- `follow_entity`: track an entity UUID from `get_ego_view` at `distance`.
- Automatic survival helpers run at tick speed: `BestToolSelector` equips the best shovel/pickaxe/axe (swapping from backpack `9..35` when needed and avoiding damageable tools on zero-hardness blocks like grass/flowers), and auto-eat swaps food from main inventory into the hotbar when hunger or health drops.
- Inventory, gear, chest, and crafting tools:
  - `equip_item`: equip `item_id` in `"main"` or `"offhand"`.
  - `equip_armor`: auto-equip strongest armor (`auto_best: true`) or a specific piece without losing previously worn gear.
  - `drop_item`: optionally turn toward `toward_player` and drop exact `count` via `ContainerInput.THROW`.
  - `chest_transfer`: walk into clear LOS, open container via `AimActionGate`, transfer (`"take"` | `"store"`) up to `count`, sync `CONTENTS_CHANGED`, and close.
  - `craft_item`: plan and craft 2x2 inventory or 3x3 crafting-table recipes (40 core recipes), failing cleanly with `MISSING_INGREDIENTS` or `CRAFTING_TABLE_REQUIRED`.
- Monitor progress with `get_body_status` and `get_inventory_and_status`.

### 5. Build (Creative or Survival)
- `plan_blueprint`: compile `GeometryOp` DSL ops into a cached blueprint ID and material manifest.
- `build_macro_castle`: generate a parametric castle (`use_flat_site`, `execute`, `mode`).
- `export_blueprint` / `import_blueprint`: round-trip `"json"`, `"schem_v2"`, `"schem_v3"`, or `"litematic"` inside `mine3d/schematics/` (path traversal is rejected).
- `execute_blueprint`: run `"creative"` (tick-batched server placement, reversible via `undo_last_creative_build`) or `"survival"` (material check, container restock from mapped chests, underneath temporary scaffolding with top-down teardown, strict line-of-sight, and natural aim gating).
- `get_build_progress`: poll state (`PLANNING`, `RESTOCKING`, `SCAFFOLDING`, `BUILDING`, `TEARDOWN`, `PAUSED_MISSING_MATERIALS`, `COMPLETED`, `CANCELLED`).
- `resume_survival_build`: reload the saved `mine3d/builds/*.build.json.gz` checkpoint after restocking or rejoining; already-placed blocks are skipped automatically.

### 6. Autonomous Chat & Task Loop
When running as a continuous SMP agent (or using the bundled Rust daemon under `mine3d-brain/`):
- **Wake on SSE, do not busy-poll.** Subscribe to `/mcp/sse` and sleep while `mine3d-body` executes goals and Survival builds at 20 TPS. Wake immediately on `chat_message` (with `isSelf: false`), `damage_taken`, threatening `audio_ping`, `goal_completed`, `build_completed`, `reflex_interrupt`, or salient `CONTENTS_CHANGED`/`hazard_appeared` alerts.
- **Strictly ignore `isSelf: true`.** Every `chat_message` includes `sender` and `isSelf` (derived from `GameProfile` UUID/name on `CHAT` events and `ChatSenderParser` prefix fallback on `GAME` messages). Drop `isSelf: true` immediately so you never reply to your own chat echo.
- **Wait for completion events.** After calling `move_to`, `gather_resource`, or `execute_blueprint`, do not loop-poll every second. Wait for `goal_completed` or `build_completed` (or a `reflex_interrupt`) over SSE before picking the next action.
- **Keep SMP replies ultra-short.** Write natural 1-line lowercase replies (`<= 80` chars), never narrate tool calls, and respect the server-side `maxChatLength` (`120` default) and `minChatIntervalMs` (`1500` ms default cooldown on non-slash chat).

### 7. Handle Safety Interrupts & Rate Limits
- Safety reflexes always preempt active goals and Survival builds (`Safety > Goal`). On `reflex_interrupt` (`LAVA_OBSTRUCTION`, `LETHAL_DROP`, `MISSING_MATERIALS`, `AIR_PLACE_BLOCKED`, `PLACEMENT_RETRY_EXHAUSTED`), inspect `get_ego_view` / `get_build_progress`, resolve the cause (supply blocks, pick a clearer site), and issue the next goal or `resume_survival_build`.
- HTTP `429` (`-32029`) means you exceeded `maxRequestsPerSecond` (`30` req/s default). Back off briefly; the autonomous body keeps running between LLM turns.

### 8. Clean Shutdown
1. Call `stop_action` to release all virtual movement and attack inputs.
2. Send `DELETE http://127.0.0.1:8080/mcp` with your `Mcp-Session-Id` header (expects HTTP `204`) so `pauseOnLostFocus` restores cleanly.
