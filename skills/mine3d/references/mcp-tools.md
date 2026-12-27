# Mine3D MCP Tools Reference

Endpoint: `POST http://127.0.0.1:8080/mcp` with `Content-Type: application/json` and `Mcp-Session-Id: <id>`.

All 27 tools registered in `CoreMcpTools.java`:

## Sensor Tools (9)

| Tool | Arguments | Purpose |
| --- | --- | --- |
| `get_ego_view` | `detail` (`"compact"` \| `"raw"`), `max_chars` (`256..16384`) | Egocentric ASCII walkability grid, hazards, interactables, entities, landmarks, mid-shell summary. |
| `query_spatial_map` | `center` (`{x,y,z}`), `landmark`, `radius` (`0..128`), `filter`, `detail`, `max_chars` (`256..24576`) | Persisted `16x16x16` spatial cell summaries and landmarks. |
| `poll_ephemeral_events` | `drain` (`bool`), `limit` (`1..100`) | Audio pings, chat messages, salience alerts (`CONTENTS_CHANGED`), and `reflex_interrupt` events. |
| `lidar_scan` | `angles` (`[{yaw,pitch}]`), `horizontalCount`, `pitch`, `max_dist` | Bounded raycasts returning distance, `blockId`, `pos`, and `faceNormal`. |
| `find_flat_site` | `width`*, `depth`*, `max_slope` | Deterministic flat site search across explored spatial cells. |
| `tag_landmark` | `name`*, `pos` (`{x,y,z}`), `notes` | Pin a named location in persisted spatial memory. |
| `get_inventory_and_status` | `{}` | Dimension, position, yaw/pitch, facing, HP, food, air, gameMode, selectedSlot, inventory, worldId. |
| `get_body_status` | `{}` | Autonomous body state, active goal summary, waypoint, path length, replans, active reflex. |
| `get_build_progress` | `{}` | Job ID, blueprint ID, mode, state, placed/total/failed counts, elapsedTicks, serverMspt, lastError, undoStackDepth. |

## Action Tools (18)

| Tool | Arguments | Purpose |
| --- | --- | --- |
| `send_chat` | `message`* | Send chat message (slash commands blocked unless listed in `allowedChatCommands`). |
| `move_to` | `x`*, `y`*, `z`*, `arrival_radius` | Autonomous 3D A* travel with safety reflexes. |
| `follow_entity` | `entity_id`*, `distance` | Follow a visible entity UUID. |
| `explore_radius` | `radius`* (`1..128`), `center` (`{x,y,z}`) | Explore outward from center using expanding compass legs. |
| `gather_resource` | `item_id`*, `count` (`1..256`) | Locate, auto-equip best tool, aim-gate, mine, and collect matching blocks. |
| `stop_action` | `{}` | Cancel active body goal, Survival build, or interaction and release all inputs. |
| `equip_item` | `item_id`*, `hand` (`"main"` \| `"offhand"`) | Select/swap a matching item into the main hotbar slot or offhand (`45`). |
| `equip_armor` | `auto_best` (`bool`, default `true`), `item_id` | Auto-equip strongest armor or a specific piece into `HEAD`/`CHEST`/`LEGS`/`FEET` without losing worn gear. |
| `drop_item` | `item_id`*, `count` (`1..2304`, default `1`), `toward_player` | Turn smoothly toward an optional visible player and drop the exact count via `ContainerInput.THROW`. |
| `chest_transfer` | `pos`* (`{x,y,z}`), `action`* (`"take"` \| `"store"`), `item_id`*, `count`* (`1..2304`) | Navigate into clear LOS, open container via `AimActionGate`, transfer up to `count` with paced clicks, sync `CONTENTS_CHANGED`, and close. |
| `craft_item` | `item_id`*, `count` (`1..256`, default `1`), `use_nearby_table` (`bool`, default `true`) | Plan and craft 2x2 inventory or 3x3 crafting-table recipes (40 core recipes), returning `MISSING_INGREDIENTS` or `CRAFTING_TABLE_REQUIRED` on shortfalls. |
| `plan_blueprint` | `ops`*, `id`, `name` | Compile `GeometryOp` DSL ops into a cached blueprint + material manifest. |
| `build_macro_castle` | `style`, `width` (`9..65`), `depth` (`9..65`), `wall_height` (`4..24`), `tower_count` (`0..8`), `keep_floors` (`1..6`), `palette`, `anchor`, `use_flat_site`, `execute`, `mode` | Parametric castle generator and optional immediate executor. |
| `execute_blueprint` | `blueprint_id`*, `anchor` (`{x,y,z}`), `mode` (`"creative"` \| `"survival"`) | Run cached blueprint in tick-batched Creative mode or autonomous Survival mode. |
| `resume_survival_build` | `{}` | Resume the saved per-world Survival checkpoint, skipping blocks already matching in-world state. |
| `undo_last_creative_build` | `{}` | Roll back the most recent Creative build through the tick-batched server queue. |
| `export_blueprint` | `blueprint_id`*, `filename`*, `format`* (`"json"` \| `"schem_v2"` \| `"schem_v3"` \| `"litematic"`) | Export safely inside `mine3d/schematics/` (rejects path traversal). |
| `import_blueprint` | `filename`*, `format` (`"auto"` \| `"json"` \| `"schem_v2"` \| `"schem_v3"` \| `"litematic"`) | Import schematic from `mine3d/schematics/` into blueprint cache. |

`*` marks required fields.

## `GeometryOp` DSL Format

Positions use `"x,y,z"` strings. Block materials use `{"blockId": "minecraft:...", "properties": {...}}` (`properties` optional).

Common `type` values:
- `box`: `min`, `max`, `material`
- `hollow_box`: `min`, `max`, `material`, `thickness`
- `cylinder` / `cone`: `centerBase`, `radius`, `height`, `material`, `hollow`
- `dome`: `center`, `radius`, `material`, `hollow`
- `arch`: `centerBase`, `facing`, `span`, `height`, `depth`, `material`
- `pitched_roof`: `min`, `max`, `ridgeAxis`, `stairMaterial`, `fillMaterial`
- `staircase`: `start`, `direction`, `width`, `steps`, `stairMaterial`, `supportMaterial`
- `spiral_stair`: `centerBase`, `radius`, `height`, `stepMaterial`, `pillarMaterial`
- `battlement_wall`: `start`, `end`, `height`, `wallMaterial`, `merlonMaterial`
- `window_cutout`: `min`, `max`, `paneMaterial`
- `doorway`: `pos`, `facing`, `doorMaterial`, `frameMaterial`
- `interior_floor`: `min`, `max`, `material`
- `torch_grid`: `min`, `max`, `spacing`, `torchMaterial`
- `grade_terrain`: `min`, `max`, `fillMaterial`, `topMaterial`
- `mirror` / `repeat_pattern` / `palette_swap`: recursive combinators taking `ops`
