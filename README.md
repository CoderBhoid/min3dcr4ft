# Mine3D

Mine3D is a five-module Java 25 Fabric `26.4.1` mod and local middleman engine that lets non-vision (text-only) AI agents perceive, navigate, and build inside Minecraft Java Edition over MCP JSON-RPC and SSE. It translates 3D terrain, audio subtitles, container contents, and threats into coordinate-indexed spatial memory and compact ASCII views, while running a 20-TPS autonomous survival body so the player keeps moving, dodging, eating, and building between slow LLM calls.

Four of the five modules contain zero `net.minecraft.*` or `net.fabricmc.*` imports and are verified with Gradle tasks and JUnit tests without booting the game.

```text
Stack: Java 25 | Minecraft 26.4.1 | Fabric Loom 1.19.7 | Fabric Loader 0.20.1 | Fabric API 0.170.1+26.4.1
Bridge: HTTP/1.1 MCP 2025-03-26 on 127.0.0.1:8080/mcp + SSE on /mcp/sse + probe on /health
Tools:  27 built-in MCP tools (9 sensor, 18 action) | 18 GeometryOp DSL ops | 4 Addon SPI interfaces
```

Quick jumps: [Getting Started](#getting-started) | [Architecture](#architecture) | [Config](#configuration-configmine3djson) | [Modules](#module-by-module-deep-dive) | [MCP Playground](#interactive-mcp-quickstart-and-tool-reference) | [Benchmarks & War Stories](#testing-benchmarks-and-war-stories) | [SMP Deployment](#smp-and-multiplayer-deployment) | [Troubleshooting](#troubleshooting)

<details open>
<summary><b>Table of Contents</b></summary>

1. [Why Mine3D Exists](#why-mine3d-exists)
2. [Tech Stack and Locked Version Matrix](#tech-stack-and-locked-version-matrix)
3. [Prerequisites](#prerequisites)
4. [Getting Started](#getting-started)
5. [Architecture](#architecture)
   - [System Flowchart](#system-flowchart)
   - [Thread Safety Matrix](#thread-safety-matrix)
   - [Module Dependency Graph](#module-dependency-graph)
   - [Repository Tree](#repository-tree)
6. [Configuration (`config/mine3d.json`)](#configuration-configmine3djson)
7. [Module-by-Module Deep Dive](#module-by-module-deep-dive)
   - [Module 1: `mine3d-spatial`](#module-1-mine3d-spatial)
   - [Module 2: `mine3d-body`](#module-2-mine3d-body)
   - [Module 3: `mine3d-builder`](#module-3-mine3d-builder)
   - [Module 4: `mine3d-bridge`](#module-4-mine3d-bridge)
   - [Module 5: `mine3d-mc-adapter`](#module-5-mine3d-mc-adapter)
8. [Interactive MCP Quickstart and Tool Reference](#interactive-mcp-quickstart-and-tool-reference)
   - [Copy-Paste `curl` Session](#copy-paste-curl-session)
   - [Minimal Python Agent Loop](#minimal-python-agent-loop)
   - [Compact Ego-View Decoder](#compact-ego-view-decoder)
   - [Sensor Tools (9)](#sensor-tools-9)
   - [Action Tools (13)](#action-tools-13)
   - [`GeometryOp` DSL Reference (18 Ops)](#geometryop-dsl-reference-18-ops)
9. [Portable Agent Skill](#portable-agent-skill)
10. [Gradle Tasks and Commands](#gradle-tasks-and-commands)
11. [Testing, Benchmarks, and War Stories](#testing-benchmarks-and-war-stories)
    - [Automated Test Breakdown](#automated-test-breakdown)
    - [Live Minecraft `26.4.1` Receipts](#live-minecraft-2641-receipts)
    - [Known Caveats](#known-caveats)
    - [War Stories: Bugs That Actually Happened on `26.4.1`](#war-stories-bugs-that-actually-happened-on-2641)
12. [SMP and Multiplayer Deployment](#smp-and-multiplayer-deployment)
13. [Troubleshooting](#troubleshooting)
14. [Addon SPI and Extensibility](#addon-spi-and-extensibility)
15. [Milestone History](#milestone-history)
16. [Roadmap Ideas](#roadmap-ideas)
17. [License and Legal Notice](#license-and-legal-notice)

</details>

---

## Why Mine3D Exists

Wiring a text-only LLM straight to Minecraft breaks down in four predictable ways.

1. **Raw voxel dumps blow up the context window.** During Milestone 2 smoke testing, a single raw `get_ego_view` payload serialized to `160,063` characters and a 5-cell `query_spatial_map` payload serialized to `212,277` characters. Sending that on every decision turn burns tokens on buried dirt and empty air. A time-indexed diff log fares even worse over a multi-hour session because stale edits pile up forever. Mine3D replaces raw cubes and append-only logs with 3D `16x16x16` chunk-section cells overwritten in place (`mine3d-spatial`) and formatted at the bridge edge into compact ASCII and summaries (`CompactViewFormatter`: `1,005` chars for ego view and `595` chars for the map query in M3 live testing, `159.3x` and `356.8x` smaller).
2. **LLMs are too slow for 20-TPS survival physics.** An LLM takes seconds to answer and sometimes stalls or hits HTTP `429`. If the model drives raw `WASD` presses, the player walks into lava or drowns between tokens. Mine3D splits control into a slow async brain issuing high-level goals (`move_to`, `gather_resource`, `execute_blueprint`) and a local 20-TPS body (`mine3d-body`) where safety reflexes always preempt active goals.
3. **Asking an LLM for raw `setblock` lists or trusting stock schematic builders fails on real survival rules.** Models hallucinate coordinates on large builds, and stock schematic bots often loop placing and breaking directional blocks (stairs, doors, slabs), break their own temporary scaffolds, stall on empty chests, or click straight through walls and air. Mine3D compiles high-level macros (`build_macro_castle`, `HouseMacro`) and an 18-op parametric DSL into one `Blueprint` model that executes either in tick-batched Creative mode (with undo) or block-by-block Survival mode (with chest restocking, underneath scaffolding, `Level.clip` line-of-sight checks, and smooth aim gating before every click).
4. **Minecraft version churn breaks monolithic bots.** Minecraft `26.4.1` moved to year-based unobfuscated releases, Java `25`, Vulkan rendering, and updated client/interaction APIs (no `ServerboundSwingPacket`, `LivingEntity.swing` with `SwingAnimation`, `mc.gui.screen()`, `ContainerInput.SWAP`). Isolating all `net.minecraft.*` and `net.fabricmc.*` imports inside `mine3d-mc-adapter` means future version bumps only touch one module.

---

## Tech Stack and Locked Version Matrix

Values below come directly from [gradle.properties](gradle.properties) and [mine3d-mc-adapter/src/main/resources/fabric.mod.json](mine3d-mc-adapter/src/main/resources/fabric.mod.json).

| Component | Locked Version / Choice | Notes |
| --- | --- | --- |
| Java | `25` (`options.release = 25`) | Toolchain configured via Foojay `1.0.0`. System JDK 21 will fail to compile. |
| Gradle | `9.8.0` | Wrapper committed under `gradle/wrapper/` (Apache 2.0 `gradle-wrapper.jar`). |
| Minecraft | `26.4.1` | Unobfuscated release; Vulkan graphics backend verified on Intel UHD 620 / Mesa `26.3.1`. |
| Fabric Loom | `1.19.7` | Uses `splitEnvironmentSourceSets()` (`main` + `client`). |
| Fabric Loader | `0.20.1` | Jar-in-Jar nests the 4 pure subproject jars inside `META-INF/jars/`. |
| Fabric API | `0.170.1+26.4.1` | Lifecycle ticks, client chat/connection hooks, block-use callbacks. |
| JSON | Gson `2.15.0` | Provided by Minecraft/Fabric at runtime (not bundled in `META-INF/jars/`). Explicit type adapters handle Java 25 records, sealed interfaces, and `Map<BlockPos3i, V>`. |
| Logging | SLF4J `2.0.20` | Provided by Minecraft/Fabric at runtime (not bundled in `META-INF/jars/`). |
| Tests | JUnit `6.1.3` | Pure-logic and HTTP/MCP protocol tests run headless without launching Minecraft. |
| HTTP / SSE Server | JDK `com.sun.net.httpserver.HttpServer` | Backed by `Executors.newVirtualThreadPerTaskExecutor()`. Zero Netty/Jetty bloat. |
| Schematic Formats | Built-in pure-Java GZip NBT | Supports Mine3D JSON, Sponge `.schem` v2 and v3, and Litematica `.litematic` (format v6, sub-v1). |
| External Mod Deps | None required | No Baritone, Litematica, or WorldEdit dependency required to build or run. |

---

## Prerequisites

- **JDK 25** installed locally with `JAVA_HOME` pointing at it (for example `/usr/lib/jvm/java-25-openjdk`). Verify with `java -version`.
- **Minecraft Java Edition `26.4.1` launcher setup** if installing the built mod jar (Prism Launcher or official Fabric Loader `0.20.1+` with Fabric API `0.170.1+26.4.1`). For dev runs via `runClient`, Gradle/Fabric Loom resolves game dependencies locally.
- **Disk and RAM**: at least `2 GB` free RAM for `runClient` (pure Gradle builds and checks run cleanly with `-Xmx768m`).
- **Linux note**: passing `JAVA_TOOL_OPTIONS=-Djava.net.preferIPv4Stack=true` prevents slow IPv6 DNS/socket stalls during Gradle fetches and loopback `127.0.0.1` calls.
- **`curl` and Python 3** (optional, used in the quickstart snippets below).

---

## Getting Started

### 1. Clone the Repository

```bash
git clone https://github.com/CoderBhoid/min3dcr4ft.git
cd min3dcr4ft
```

### 2. Verify JDK 25

```bash
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk   # adjust for your OS/distro
export JAVA_TOOL_OPTIONS=-Djava.net.preferIPv4Stack=true
"$JAVA_HOME/bin/java" -version
```

### 3. Run Checks and Build the Mod Jar

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx768m check :mine3d-mc-adapter:build --warning-mode=all
```

That single command compiles all five modules, runs JUnit suites in `mine3d-spatial`, `mine3d-builder`, `mine3d-body`, and `mine3d-bridge`, runs `verifyModuleIsolation` across both `src/main/java` and `src/test/java` of the four pure modules, runs `verifyVulkanSafety` on `mine3d-mc-adapter`, and builds the Jar-in-Jar mod artifact at:

```text
mine3d-mc-adapter/build/libs/mine3d-0.1.0-SNAPSHOT.jar
```

Verify the nested jars (only the four Mine3D modules should appear, never `gson` or `slf4j-api`):

```bash
jar tf mine3d-mc-adapter/build/libs/mine3d-0.1.0-SNAPSHOT.jar | grep 'META-INF/jars/' | sort
```

Expected output:

```text
META-INF/jars/mine3d-body-0.1.0-SNAPSHOT.jar
META-INF/jars/mine3d-bridge-0.1.0-SNAPSHOT.jar
META-INF/jars/mine3d-builder-0.1.0-SNAPSHOT.jar
META-INF/jars/mine3d-spatial-0.1.0-SNAPSHOT.jar
```

### 4A. Install into a Launcher Instance

Copy `mine3d-mc-adapter/build/libs/mine3d-0.1.0-SNAPSHOT.jar` into your Fabric `26.4.1` instance's `mods/` folder alongside Fabric API `0.170.1+26.4.1`. Start the game and open a singleplayer world or join a server.

### 4B. Launch the Dev Client Directly

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx768m :mine3d-mc-adapter:runClient
```

To jump straight into a local test world in a small window:

```bash
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx768m :mine3d-mc-adapter:runClient \
  --args="--quickPlaySingleplayer mine3d_smoke --width 854 --height 480"
```

### 5. Confirm the Bridge Is Live

Once Minecraft finishes loading into a world, poll `/health`:

```bash
curl -sf http://127.0.0.1:8080/health
```

Expected JSON:

```json
{"ok":true,"worldReady":true,"activeSessions":0,"port":8080}
```

On the title screen, `/health` still responds with `"ok":true,"worldReady":false`.

<details>
<summary><b>First-launch runtime files created under your game directory (<code>run/</code> in dev)</b></summary>

None of these runtime paths are tracked in git (`.gitignore` excludes `run/`, `saves/`, `/mine3d/`, `*.spatial.json.gz`, and `*.build.json.gz`):

- `config/mine3d.json`: server host/port, scan budget, rate limit, `allowedChatCommands`, and aim gating defaults.
- `mine3d/spatial/<worldId>.spatial.json.gz`: persisted `SpatialMemoryStore` keyed by abstract `WorldId` (`sp_<world>-<hash>` for singleplayer or normalized server address for multiplayer, never raw world seed).
- `mine3d/schematics/`: sandboxed directory for `export_blueprint` and `import_blueprint` (`.json`, `.schem`, `.litematic`).
- `mine3d/builds/<worldId>.build.json.gz`: atomic checkpoint for in-progress Survival builds (deleted on completion).

</details>

---

## Architecture

Mine3D separates world glue, spatial memory, survival reflexes/pathfinding, blueprint compilation/codecs, and MCP protocol handling into five Gradle subprojects.

### System Flowchart

```mermaid
flowchart LR
    Agent["External Text-Only LLM / Script"] -->|"POST /mcp (JSON-RPC 2.0)"| Bridge["mine3d-bridge<br/>EmbeddedMcpServer (Virtual Threads)"]
    Bridge -->|"GET /mcp/sse (world_event)"| Agent
    Bridge -->|"CompactViewFormatter<br/>(<=4 KB ego, <=6 KB map)"| Agent
    Bridge -->|"Enqueue tick command"| Queue["ClientCommandQueue"]
    Bridge -->|"Creative build / undo"| ServerTick["CreativeBuildExecutor<br/>(END_SERVER_TICK)"]

    Queue --> ClientTick["Mine3DClientRuntime<br/>(END_CLIENT_TICK, 20 TPS)"]
    ClientTick --> Capture["SpatialCapturePipeline<br/>(<=1.5 ms, <=3 sections/tick)"]
    Capture -->|"Immutable snapshot"| Worker["Spatial Worker Thread"]
    Worker --> Spatial["mine3d-spatial<br/>SpatialMemoryStore + WriteGateDiff"]
    Spatial -->|"read views & containers"| Bridge
    Spatial -->|"container lookup"| Survival

    ClientTick --> Body["mine3d-body<br/>SafetyReflexEngine > Goal"]
    ClientTick --> Survival["SurvivalBuildExecutor<br/>(AimActionGate + LineOfSightChecker)"]
    Body --> Actuator["ClientInputActuator<br/>(Movement, Look, LOS-gated Break)"]
    Survival --> Actuator

    Builder["mine3d-builder<br/>18-op DSL, Macros, NBT, .schem, .litematic"] --> Bridge
    Builder --> ServerTick
    Builder --> Survival

    Sound["Mine3DSoundListener"] -->|"AudioPing"| Ring["EphemeralEventBuffer"]
    Chat["ClientReceiveMessageEvents"] -->|"ChatMessage"| Ring
    Ring --> Bridge
    Ring --> Body
```

### Thread Safety Matrix

Minecraft's `ClientLevel` and `ServerLevel` are not thread-safe. Mine3D enforces hard thread boundaries instead of sprinkling locks over world calls.

| Thread | Allowed Work | Forbidden Work |
| --- | --- | --- |
| HTTP Virtual Threads (`EmbeddedMcpServer`) | JSON-RPC parsing, `RateLimiter`, `ChatSafetyGuard`, `CompactViewFormatter`, reading immutable snapshots / thread-safe `SpatialMemoryStore`, pushing commands to `ClientCommandQueue`, dispatching `SessionFocusController` callbacks via `Minecraft.execute(...)`. | Reading or mutating `ClientLevel`, `ServerLevel`, `LocalPlayer`, `Options`, or `AbstractContainerMenu`. |
| Client Game Tick Thread (`END_CLIENT_TICK`) | Draining `ClientCommandQueue`, running `LidarScanner` (`ClipContext`), capturing immutable `16x16x16` snapshots (`<= 1.5 ms`), ticking `AutonomousBodyController` and `SurvivalBuildExecutor`, running `LineOfSightChecker`, driving `ClientInputActuator`, reading `AbstractContainerScreen` slots in `ContainerSyncTracker`. | Blocking HTTP I/O, heavy GZip serialization, blocking disk writes on normal ticks. |
| Spatial Background Worker Thread | Running `SectionCompressor`, `WriteGateDiff`, and updating `SpatialMemoryStore` (thread-safe shared-ready registry). | Calling `ClientLevel` or any `net.minecraft.*` world state directly. |
| Server Game Tick Thread (`END_SERVER_TICK`) | Executing `CreativeBuildExecutor` batches (`<= 1,024` blocks and `< 8 ms` per tick), recording original block states into `CreativeUndoStack`, checking OP/integrated-server authority, notifying dirty `CellKey`s. | Reading client-only screen/input state or blocking on HTTP calls. |

### Module Dependency Graph

```mermaid
flowchart TD
    Adapter["mine3d-mc-adapter<br/>(ONLY module allowed net.minecraft.* / net.fabricmc.*)<br/>(verifyVulkanSafety: no GL11 / org.lwjgl.opengl.*)"]
    Bridge["mine3d-bridge<br/>(Pure Java 25, verifyModuleIsolation)"]
    Body["mine3d-body<br/>(Pure Java 25, verifyModuleIsolation)"]
    Builder["mine3d-builder<br/>(Pure Java 25, verifyModuleIsolation)"]
    Spatial["mine3d-spatial<br/>(Pure Java 25, verifyModuleIsolation)"]

    Adapter --> Bridge
    Adapter --> Body
    Adapter --> Builder
    Adapter --> Spatial
    Bridge --> Spatial
    Bridge --> Builder
    Bridge --> Body
    Body --> Spatial
    Builder --> Spatial
```

`verifyModuleIsolation` scans both `src/main/java` and `src/test/java` in all four pure modules and fails the build if any line contains `net.minecraft.` or `net.fabricmc.`. `verifyVulkanSafety` scans `src/main/java`, `src/client/java`, and `src/test/java` in `mine3d-mc-adapter` and fails if any line contains `org.lwjgl.opengl.` or `GL11`.

### Repository Tree

<details>
<summary><b>Expand complete module and source layout</b></summary>

```text
min3dcr4ft/
├── build.gradle                         # Pure module Java 25 config + verifyModuleIsolation
├── settings.gradle                      # 5 included subprojects
├── gradle.properties                    # Locked MC 26.4.1 / Loom 1.19.7 / Loader 0.20.1 / API versions
├── README.md                            # This file
├── skills/
│   └── mine3d/
│       ├── SKILL.md                     # Portable Agent Skill (setup + MCP play workflows)
│       └── references/
│           └── mcp-tools.md             # Compact 22-tool and GeometryOp reference
├── mine3d-spatial/                      # Pure Java: map-grounded spatial memory
│   └── src/main/java/dev/mine3d/spatial/
│       ├── BlockPos3i.java, CellKey.java, DimensionId.java, WorldId.java, Facing.java
│       ├── SpatialCell.java, SurfaceColumn.java, ExposedVoxel.java, SectionBlock.java
│       ├── SectionCompressor.java       # Surface-only extraction + feature tags + heightmap
│       ├── WriteGateDiff.java           # In-place overwrite diffing + SalienceAlert emission
│       ├── SpatialMemoryStore.java      # Thread-safe world-anchored registry (multi-agent ready)
│       ├── SpatialMemoryCodec.java      # WorldId-keyed GZip JSON persistence
│       ├── EgoView.java, InnerShell.java, RelativeVec3.java, EntitySighting.java
│       ├── FeatureTag.java, HazardKind.java, HazardMarker.java, InteractableKind.java, InteractableRecord.java
│       ├── Landmark.java, ActiveBuildMask.java, PlannedSiteMask.java, VoxelReader.java
│       ├── EphemeralEventBuffer.java    # Bounded rolling ring buffer for transient signals
│       ├── WorldEvent.java, SalienceAlert.java, SpatialWorldSnapshot.java
│       └── json/                        # SealedTypeAdapterFactory, BlockPos3iKeyAdapter, Map adapter, SpatialJson
├── mine3d-builder/                      # Pure Java: parametric DSL, codecs, support & resume planning
│   └── src/main/java/dev/mine3d/builder/
│       ├── GeometryOp.java              # 18-op sealed interface
│       ├── Blueprint.java, BlueprintCompiler.java, BlockStateSpec.java, BoundingBox3i.java, Face.java
│       ├── CastleMacro.java, CastleSpec.java, HouseMacro.java, HouseSpec.java
│       ├── MaterialManifest.java        # Multi-part aware counting (1 door/bed = 1 item)
│       ├── SupportOrderSolver.java      # Bottom-up order, directional vectors, underneath scaffolds
│       ├── PlacementStep.java, SolveResult.java, MockVoxelGrid.java
│       ├── CreativePlan.java, CreativePlacement.java, CreativeBatchPlanner.java
│       ├── CreativeUndoEntry.java, CreativeUndoRecorder.java, CreativeUndoStack.java
│       ├── BlueprintCodec.java, SchematicFileStore.java  # Sandboxed mine3d/schematics/ path checks
│       ├── json/                        # JsonBlueprintCodec + BuilderJson
│       ├── nbt/                         # Pure-Java GZip NBT (13 tags, depth & length guards)
│       ├── schem/                       # SpongeSchemCodec (v2/v3, Y-Z-X) + VarIntCodec (LEB128)
│       ├── litematic/                   # LitematicCodec (multi-region, negative Size) + BitPackedLongArray
│       └── survival/                    # SurvivalBuildPhase, Record, Store (.build.json.gz), Planner
├── mine3d-body/                         # Pure Java: 20-TPS autonomous survival runtime
│   └── src/main/java/dev/mine3d/body/
│       ├── AutonomousBodyController.java  # Safety > Goal tick loop + GatherMaterials state machine
│       ├── SafetyReflexEngine.java, SafetyReflexConfig.java, ReflexAction.java, ReflexDecision.java, ReflexReason.java
│       ├── PathingBackend.java, NativeAStarPathfinder.java, PathingConstraints.java, PathResult.java
│       ├── WalkabilityGrid.java, CellCondition.java, HazardProbe.java, AudioThreat.java
│       ├── StuckWatchdog.java           # 20-tick nudge, 40-tick replan, 3 max replans
│       ├── SmoothLookController.java    # Bounded yaw/pitch interpolation
│       ├── AimActionGate.java, AimConfig.java, AimDecision.java, AimPhase.java
│       ├── StandTileSelector.java       # LOS-filtered + facing-cone stand candidate ranker
│       ├── Goal.java, BodyIntent.java, BodyInterrupt.java, BodySnapshot.java, BodyState.java
│       ├── BodyStatusInfo.java, BodyTickContext.java, BodyTickResult.java
│       └── json/                        # BodyJson explicit adapters
├── mine3d-bridge/                       # Pure Java: MCP HTTP/SSE server, formatter, guards, SPI
│   └── src/main/java/dev/mine3d/bridge/
│       ├── mcp/
│       │   ├── EmbeddedMcpServer.java   # /health, /mcp, /mcp/sse on JDK HttpServer + virtual threads
│       │   ├── CoreMcpTools.java        # All 22 built-in MCP tool definitions and handlers
│       │   ├── CompactViewFormatter.java  # <=4 KB ego ASCII + <=6 KB map summaries
│       │   ├── BlueprintStore.java      # In-memory cached compiled/imported blueprints
│       │   ├── SseEventHub.java, RateLimiter.java, McpServerConfig.java, McpSessionListener.java, BridgeJson.java
│       ├── runtime/
│       │   ├── Mine3DWorldBridge.java   # Decoupled interface implemented by mine3d-mc-adapter
│       │   ├── ChatSafetyGuard.java     # Slash command allowlist & control-char checks
│       │   ├── SessionFocusController.java # pauseOnLostFocus toggle + restore contract
│       │   ├── AudioDirection.java      # Egocentric direction sector math
│       │   └── Player/Body/Build/Lidar/Inventory snapshot records
│       └── spi/
│           ├── AddonRegistry.java
│           ├── Mine3DSensorAddon.java, Mine3DActionAddon.java
│           └── Mine3DMemoryListener.java, Mine3DDecisionHook.java, ToolDescriptor.java, ToolResult.java
└── mine3d-mc-adapter/                   # Split-source Fabric 26.4.1 glue
    └── src/
        ├── main/java/dev/mine3d/adapter/
        │   ├── Mine3DMod.java           # Server entrypoint + END_SERVER_TICK wiring
        │   ├── CreativeBuildExecutor.java # Tick-batched placement, authority check, undo replay
        │   └── ServerBlockStateMapper.java # BlockStateSpec -> vanilla BlockState
        ├── main/resources/fabric.mod.json
        └── client/java/dev/mine3d/adapter/
            ├── Mine3DClientMod.java, Mine3DClientRuntime.java, Mine3DConfig.java
            ├── ClientCommandQueue.java  # Bounded HTTP -> client tick queue
            ├── SpatialCapturePipeline.java # Budgeted inner/mid/dirty capture + worker thread
            ├── ContainerSyncTracker.java # Screen/menu chest summary capture
            ├── Mine3DSoundListener.java # SoundEventListener -> AudioPing
            ├── LidarScanner.java        # ClipContext raycast fan
            ├── LineOfSightChecker.java  # Strict OUTLINE raycasts + live solid-support checks
            ├── AdapterWalkabilityGrid.java # Passability, fluid, tall fences, DoorBlock top guard
            ├── BlockClassifier.java, BlockTargetFinder.java, ClientInputActuator.java
            └── SurvivalBuildExecutor.java # 20-TPS Survival restock, scaffold, build, teardown, resume
```

</details>

---

## Configuration (`config/mine3d.json`)

Created automatically on first launch by [Mine3DConfig.java](mine3d-mc-adapter/src/client/java/dev/mine3d/adapter/Mine3DConfig.java). Invalid values fall back to safe defaults with a warning log rather than crashing the client.

```json
{
  "host": "127.0.0.1",
  "port": 8080,
  "maxRequestsPerSecond": 30,
  "maxChatLength": 120,
  "minChatIntervalMs": 1500,
  "maxLidarRays": 128,
  "maxLidarDistance": 64.0,
  "scanBudgetNanos": 1500000,
  "maxSectionsPerTick": 3,
  "autoDisablePauseOnLostFocus": true,
  "allowNonLoopback": false,
  "commandTimeoutMs": 2000,
  "sessionIdleSeconds": 300,
  "allowedChatCommands": [],
  "naturalLookEnabled": true,
  "aimToleranceDegrees": 4.5,
  "settleTicksBeforeAct": 1,
  "postActHoldTicks": 3
}
```

| Field | Type | Default | Constraint / Behavior |
| --- | --- | --- | --- |
| `host` | `string` | `"127.0.0.1"` | Bind address. Non-loopback values are rejected unless `allowNonLoopback` is `true`. |
| `port` | `int` | `8080` | Local TCP port for `/health`, `/mcp`, and `/mcp/sse`. Cleanly closed on client stop. |
| `maxRequestsPerSecond` | `int` | `30` | Per-server `RateLimiter` limit. Excess requests return HTTP `429` (`-32029`). |
| `maxChatLength` | `int` | `120` | Length cap (`1..256`) applied in `ChatSafetyGuard` before sending chat. |
| `minChatIntervalMs` | `long` | `1500` | Per-message cooldown (`>= 0`) on non-slash chat to prevent SMP spam kicks. Allowlisted slash commands bypass this cooldown. |
| `maxLidarRays` | `int` | `128` | Hard cap on ray count per `lidar_scan` call. |
| `maxLidarDistance` | `double` | `64.0` | Hard cap on ray length (blocks) per `lidar_scan` call. |
| `scanBudgetNanos` | `long` | `1500000` | Client-tick capture budget (`1.5 ms`). Must be `> 0`. |
| `maxSectionsPerTick` | `int` | `3` | Maximum `16x16x16` sections captured per normal client tick. Must be `> 0`. |
| `autoDisablePauseOnLostFocus` | `boolean` | `true` | Turns off singleplayer `pauseOnLostFocus` only while at least one MCP session is active, then restores the player's original value on disconnect or shutdown. Dispatched onto the Minecraft client thread with `Minecraft.execute(...)`. |
| `allowNonLoopback` | `boolean` | `false` | Safety lock preventing accidental LAN/internet exposure of an unauthenticated MCP bridge. |
| `commandTimeoutMs` | `long` | `2000` | Wait limit for `ClientCommandQueue` tick-thread futures. Pending futures fail immediately on disconnect/shutdown instead of hanging until timeout. |
| `sessionIdleSeconds` | `long` | `300` | Idle session expiry window swept by `EmbeddedMcpServer.sweepIdleSessions()`. |
| `allowedChatCommands` | `string[]` | `[]` | Explicit allowlist of slash commands (normalized without leading `/`, sorted). Empty by default so an LLM cannot run `/op`, `/tp`, or `/fill` accidentally. |
| `naturalLookEnabled` | `boolean` | `true` | Enables `AimActionGate` gating before Survival interactions (`useItemOn`, `startDestroyBlock`). |
| `aimToleranceDegrees` | `double` | `4.5` | Maximum yaw and pitch error allowed to enter `SETTLE`. Must be finite and `> 0`. |
| `settleTicksBeforeAct` | `int` | `1` | Full client ticks held inside `aimToleranceDegrees` before the interaction packet fires, so the server receives the head rotation first. Must be `>= 0`. |
| `postActHoldTicks` | `int` | `3` | Ticks the gaze holds on target after acting before turning away. Must be `>= 0`. |

<details>
<summary><b>Sample configuration presets</b></summary>

**Local dev smoke testing (allow test setup commands, never commit or keep enabled on SMP):**
```json
{
  "allowedChatCommands": ["gamemode", "setblock", "fill", "give", "tp", "clear", "item", "time", "weather", "difficulty"]
}
```
Restore `"allowedChatCommands": []` before playing normally.

**Conservative SMP / multiplayer realism (stricter aim settle, zero slash commands):**
```json
{
  "host": "127.0.0.1",
  "port": 8080,
  "allowNonLoopback": false,
  "allowedChatCommands": [],
  "naturalLookEnabled": true,
  "aimToleranceDegrees": 3.5,
  "settleTicksBeforeAct": 2,
  "postActHoldTicks": 4
}
```

**Multi-client local setup (two Minecraft clients on separate ports):**
Set `"port": 8080` in instance A's `config/mine3d.json` and `"port": 8081` in instance B's. Point separate MCP agents at each port.

</details>

---

## Module-by-Module Deep Dive

### Module 1: `mine3d-spatial`

`mine3d-spatial` separates **space-indexed persistent memory** from **time-indexed ephemeral events**. Memory size scales with explored area, not session duration.

- **3D chunk-section keys (`CellKey(dimension, cx, cy, cz)`)**: Instead of flattening the world into 2D `16x16` columns (which wipe mapped caves and basements whenever the agent walks outside), Mine3D matches Minecraft's native `16x16x16` `LevelChunkSection` grid.
- **Abstract `WorldId` persistence (`SpatialMemoryCodec`)**: Multiplayer clients never receive the real server seed. Persistence keys on `WorldId` (singleplayer world ID plus hash, or normalized multiplayer `server:port`), stored as gzipped JSON under `mine3d/spatial/`.
- **Surface-only compression (`SectionCompressor`)**: Discards buried interior stone and empty interior air. Builds a per-section 2D heightmap (`SurfaceColumn`), detects exposed voxels, interactables, and hazards, and attaches semantic tags using explicit thresholds:
  - `lava_pool` when lava blocks reach `>= 3` (`LAVA_POOL_THRESHOLD = 3`)
  - `water_body` when water blocks reach `>= 10` (`WATER_BODY_THRESHOLD = 10`)
  - `flat_clearing` when `>= 200` columns are non-empty and total height spread is `<= 1` (`FLAT_CLEARING_MIN_COLUMNS = 200`, `FLAT_CLEARING_MAX_SLOPE = 1`)
- **In-place write-gated overwrites (`WriteGateDiff`)**: Re-observing a section replaces stale state in place rather than appending another diff row. Minor noise is filtered out; meaningful edits emit compact `SalienceAlert` records (interactable added/removed, container `CONTENTS_CHANGED`, hazard appeared, active build block altered, planned site modified).
- **Foveated ego projection (`EgoView` + `InnerShell`)**:
  - **Inner shell (`0..5` blocks)**: exact walkability, step-up/drop depths (capped at `MAX_DROP_DEPTH = 8`), headroom (`MAX_HEADROOM = 3`), immediate hazards, reachable interactables, rendered in egocentric coordinates (`front/back/left/right/up/down`).
  - **Mid shell (`5..20` blocks)**: summarized from `SpatialMemoryStore` cells.
  - **Outer shell (`20..64+` blocks)**: landmarks, biome/time/weather, nearby entity sightings (radius `32`, `ENTITY_TTL_TICKS = 200`).
- **Bounded rolling event buffer (`EphemeralEventBuffer`)**: Fixed-capacity `ArrayDeque` holding recent `AudioPing` directional radar hits, chat messages, salience alerts, and `reflex_interrupt` notices.
- **Multi-agent-ready registry**: `SpatialMemoryStore` is thread-safe and anchored strictly to world coordinates, independent of any single agent's prompt history. Each agent reads from its own facing/position view while writing discoveries into one shared map.
- **Container sync without the empty-client-chest trap**: Minecraft's `ClientLevel` does not sync chest or barrel slot contents until the player opens the container. Section scans record container positions while preserving previously cached non-empty summaries; `ContainerSyncTracker` only updates item counts when a container screen actually opens or updates (skipping player inventory slots and waiting past `openTicks == 0`).
- **Explicit Gson adapters**: Java 25 records, sealed interfaces (`SalienceAlert`, `WorldEvent`, `GeometryOp`, `Goal`), and `Map<BlockPos3i, V>` use explicit type-discriminator adapters (`SealedTypeAdapterFactory`) and compact `"x,y,z"` map keys (`BlockPos3iKeyAdapter`, `BlockPos3iMapTypeAdapterFactory`) so round-trip deserialization avoids fragile reflection defaults.

### Module 2: `mine3d-body`

`mine3d-body` runs continuously at 20 TPS even when the LLM says nothing.

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> ACTIVE: High-level Goal received
    ACTIVE --> REFLEX_OVERRIDE: Hazard / Air / Hunger / Creeper / Damage
    REFLEX_OVERRIDE --> ACTIVE: Safe again (goal resumed or replanned)
    ACTIVE --> IDLE: Goal reached / stop_action / retries exhausted

    state AimActionGate {
        [*] --> AIMING
        AIMING --> SETTLE: yawErr <= 4.5 and pitchErr <= 4.5
        SETTLE --> AIMING: target moved or error drifted
        SETTLE --> ACT_AND_SWING: held >= settleTicksBeforeAct (1)
        ACT_AND_SWING --> POST_HOLD: fire useItemOn or startDestroyBlock + swing
        POST_HOLD --> [*]: held >= postActHoldTicks (3)
    }
```

Default constants verified in code:

| Component | Default Values | Source |
| --- | --- | --- |
| `SafetyReflexConfig` | `maxSafeDrop = 3`, `criticalAirTicks = 60`, `autoEatFoodThreshold = 14`, `autoEatHealthThreshold = 14.0`, `creeperThreatDistance = 6.0`, `suddenDamageThreshold = 2.0` | `SafetyReflexConfig.java` |
| `PathingConstraints` | `maxSafeDrop = 3`, `maxNodesExpanded = 4096`, `allowWater = false` (auto-fallback if already in water or land path fails), `avoidHazards = true` | `PathingConstraints.java` |
| `StuckWatchdog` | `nudgeTicks = 20`, `replanTicks = 40`, `maxReplans = 3`, `minProgressBlocks = 0.35` | `StuckWatchdog.java` |
| `AimConfig` | `naturalLookEnabled = true`, `aimToleranceDegrees = 4.5`, `settleTicksBeforeAct = 1`, `postActHoldTicks = 3`, `maxLookStepDegrees = 20.0` | `AimConfig.java` + `Mine3DConfig.java` |
| `StandTileSelector` | `facingYawTolerance = 30.0`, `maxProbes = 32`, `STANDING_EYE_HEIGHT = 1.62` | `StandTileSelector.java` |

- **Priority order**: Safety reflexes (never walk into lava, fire, cactus, powdered snow, or unplanned drops > 3 blocks; surface underwater when air drops to 60 ticks; auto-eat from hotbar; react to primed creeper audio pings or sudden damage) always override active goals and active Survival builds.
- **Typed movement graph (`NativeAStarPathfinder` + `BridgeController`)**: plans `WALK`, `STEP_UP`, `DROP`, corner-safe `DIAGONAL_WALK`, parkour `JUMP_GAP` (1-block hops, 2- and 3-block sprint jumps requiring `foodLevel > 6`, 3-block headroom, straight runway on 3-block gaps, and non-lava/non-lethal pits), and `BRIDGE_STEP` across wider gaps when expendable blocks exceed `bridgeReserve`. Prefers `NINJA` 45-degree speedbridging (`travelYaw + 135`, backpedaling with `S + A`, crouching before the ledge, placing strictly on the visible back face) and downgrades automatically to continuous `SAFE_SNEAK` over lava, fire, or lethal drops. `SurvivalBuildExecutor` runs with `parkourEnabled = true` and `bridgingEnabled = false` so it hops small gaps without littering untracked ground scaffolds.
- **Natural look-and-interact (`AimActionGate` + `SmoothLookController`)**: Every Survival placement, scaffold placement, chest open, scaffold teardown break, and `gather_resource` block break turns smoothly toward the live target point computed from `player.getEyePosition()` (never hardcoded `1.62`, keeping crouched pitch accurate), waits until yaw and pitch both settle inside `aimToleranceDegrees` for `settleTicksBeforeAct` full client ticks, sends one interaction + arm swing (`LivingEntity.swing(MAIN_HAND, SwingAnimation.DEFAULT, false)`), and holds gaze briefly during `POST_HOLD`.
- **LOS-filtered standing selection (`StandTileSelector`)**: Rejects any candidate standing tile whose eye position fails the live `Level.clip` line-of-sight predicate, ranks directional block placements (stairs, doors, slabs, logs, trapdoors) inside a `30°` cone around the expected facing yaw so the agent walks to the natural side instead of flicking its head, and caps A* reachability probes at `32`.

### Module 3: `mine3d-builder`

One canonical `Blueprint` (3D bounding box + `Map<BlockPos3i, BlockStateSpec>` + support anchors) feeds both Creative instant execution and Survival block-by-block building.

- **18-op parametric DSL (`GeometryOp`) + built-in macros (`CastleMacro`, `HouseMacro`)**: Instead of generating thousands of `setblock` lines, the LLM composes primitives and combinators (`mirror`, `repeat_pattern`, `palette_swap`) or invokes `build_macro_castle`.
- **Multi-part block accounting (`MaterialManifest` + `SupportOrderSolver`)**: Doors and beds occupy two voxels per item. `MaterialManifest` counts only the primary voxel (`1` door = `1` item; `CastleMacro` produces `oak_door = 2` for its outer gate and keep entrance, 4 voxels -> 2 items). `SupportOrderSolver` emits one placement step on the base block while reserving the secondary voxel.
- **Pure-Java GZip NBT (`dev.mine3d.builder.nbt.NbtIo`)**: Zero Minecraft imports. Handles all 13 NBT tag types with safety limits (`MAX_DEPTH = 512`, `MAX_ARRAY_LENGTH = 16 MiB`, `MAX_LIST_LENGTH = 4 MiB`) and trailing-garbage rejection.
- **Sponge `.schem` v2 and v3 (`SpongeSchemCodec` + `VarIntCodec`)**: Supports root `Palette`/`BlockData` (v2) and nested `Schematic.Blocks.Palette`/`Data` (v3), Y-Z-X flat indexing (`y * (length * width) + z * width + x`), unsigned 7-bit LEB128 VarInts (tested with palettes > 128 entries), and `decodeAuto`.
- **Litematica `.litematic` (`LitematicCodec` + `BitPackedLongArray`)**: Format version `6`, sub-version `1`, multi-region merging, negative region `Size` normalization back to min-origin coordinates, Y-Z-X ordering, and unpadded LSB-first bit packing spanning 64-bit `long` boundaries.
- **Sandboxed schematic storage (`SchematicFileStore`)**: Restricts `export_blueprint` and `import_blueprint` strictly inside `mine3d/schematics/`, rejecting `..`, absolute paths, and traversal attempts.
- **Executor A: Creative / Instant (`CreativeBuildExecutor`, server-side)**:
  - Authority check first: requires integrated server access or OP + Creative authority. Unmodded dedicated servers or unauthorized clients return structured errors (`CREATIVE_AUTHORITY_UNAVAILABLE` / `PERMISSION_DENIED`) instead of crashing or hanging.
  - Two-pass order (solid structural blocks first, attached/multi-part blocks second) using `Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS` so doors and wall torches do not pop off mid-paste.
  - Tick-budgeted at `<= 1,024` blocks and `< 8 ms` per server tick (`END_SERVER_TICK`).
  - Deduplicated pre-build snapshots saved in `CreativeUndoStack` (FIFO depth `10`), replayed through the same tick-batched queue on `undo_last_creative_build`.
  - Marks affected `16x16x16` `CellKey`s priority-dirty in `SpatialCapturePipeline` so `query_spatial_map` and `lidar_scan` reflect the structure promptly.
- **Executor B: Survival / Regular Player (`SurvivalBuildExecutor`, client-side, 20 TPS)**:

```mermaid
stateDiagram-v2
    [*] --> PLANNING
    PLANNING --> RESTOCKING: Missing materials (or scaffold blocks)
    RESTOCKING --> PLANNING: Pulled needed stacks from chest/barrel
    RESTOCKING --> PAUSED_MISSING_MATERIALS: No mapped container can cover deficit
    PLANNING --> SCAFFOLDING: Support column or elevation stair needed
    SCAFFOLDING --> PLANNING: Scaffold placed & verified
    PLANNING --> BUILDING: Materials & support ready
    BUILDING --> SCAFFOLDING: Dynamic support / elevation stair / yaw-aligned stair needed
    BUILDING --> PLANNING: Step verified or retried
    PLANNING --> TEARDOWN: All blueprint steps finished & scaffolds remain
    TEARDOWN --> COMPLETED: All reachable temporary scaffolds removed top-down
    PLANNING --> COMPLETED: All steps finished & zero scaffolds remain
    PAUSED_MISSING_MATERIALS --> PLANNING: resume_survival_build
```

  - **Pre-flight restocking**: Compares remaining blueprint materials against inventory, searches `SpatialMemoryStore` within `48` blocks for chests/barrels/shulker boxes, probes unopened containers to populate cached summaries, navigates with strict LOS, turns using `AimActionGate`, pulls stacks with `ContainerInput`, closes, and resumes.
  - **Zero-AirPlace & underneath scaffolding**: `SupportOrderSolver` queues temporary scaffold columns from solid ground up to `(x, y-1, z)` clicking `Face.UP`. Live `isSolidSupport` checks fire before aiming and again immediately before `useItemOn`. Elevation stand-stairs live in `activeElevationPlan` scoped strictly to `stepCursor` (preventing orphan scaffolds from hijacking later steps), verify climbability and base reachability, support occluded 1-block wall step-ups, and align with `preferredYaw` for directional blocks like roof stairs.
  - **Directional placement & anti-loop caps**: `MAX_PLACEMENT_RETRIES = 3`, `VERIFY_WAIT_TICKS = 8`, `MAX_BREAK_TICKS = 400` (so bare-hand cobblestone teardown completes instead of resetting at tick 200), `MAX_SCAFFOLD_ATTEMPTS = 3`, `MAX_SCAFFOLD_TARGET_TICKS = 100`, `MAX_DYNAMIC_SCAFFOLD_HEIGHT = 16`, `MAX_ELEVATION_STAIR_HEIGHT = 4`. Sneak-places continuously across `AIMING -> SETTLE -> ACT_AND_SWING -> POST_HOLD` against interactable supports like `oak_door`.
  - **Atomic disk resume (`SurvivalBuildStore`)**: Saves checkpoints under `mine3d/builds/<worldId>.build.json.gz` every `20` steps (`CHECKPOINT_INTERVAL_STEPS = 20`) and on phase changes/pauses. `resume_survival_build` reconciles live in-world blocks and skips steps that already match.

### Module 4: `mine3d-bridge`

- **Transport**: `EmbeddedMcpServer` binds strictly to `127.0.0.1:8080` by default using JDK `HttpServer` and Java 25 virtual threads. Endpoints:
  - `GET /health`: readiness probe (`ok`, `worldReady`, `activeSessions`, `port`).
  - `POST /mcp`: MCP `2025-03-26` JSON-RPC (`initialize`, `notifications/initialized`, `tools/list`, `tools/call`). Issues `Mcp-Session-Id` header.
  - `DELETE /mcp`: closes session (HTTP `204`) and triggers `SessionFocusController` restore once active session count reaches zero.
  - `GET /mcp/sse`: `text/event-stream` emitting `event: ready`, `event: world_event` frames, and `: keepalive` comments every `15s` (`250 ms` poll).
- **Edge compaction (`CompactViewFormatter`)**: Keeps full-fidelity `SpatialCell` data internally while defaulting `get_ego_view` to `<= 4,096` chars and `query_spatial_map` to `<= 6,144` chars (`detail: "raw"` available for debugging). Caps list sections (`8` items, `6` ego landmarks, `16` map landmarks, `4` tags per cell) and truncates cleanly with `\n...[truncated]`.
- **Guardrails**: `RateLimiter` (`429` / `-32029`), `ChatSafetyGuard` (message length + slash command allowlist), `McpServerConfig` loopback check.
- **Addon SPI**: `AddonRegistry` accepts `Mine3DSensorAddon`, `Mine3DActionAddon`, `Mine3DMemoryListener`, and `Mine3DDecisionHook`, rejecting duplicate addon IDs and duplicate tool names atomically.

### Module 5: `mine3d-mc-adapter`

- **Split-source isolation**: `src/main` holds server-safe `Mine3DMod`, `CreativeBuildExecutor`, and `ServerBlockStateMapper`; `src/client` holds capture, audio radar, LiDAR, LOS, walkability, input actuation, and `SurvivalBuildExecutor`.
- **Strict `Level.clip` raycasting (`LineOfSightChecker`)**: Uses `ClipContext(eyePos, target, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, entity)` with a `0.02` inward face nudge for placements. Full opaque cubes require hitting the exact `supportPos` and `clickFace`; non-full render shapes (like `oak_door` and `chest`) pass as long as no intervening solid occluder blocks the ray.
- **Real walkability (`AdapterWalkabilityGrid`)**: Empty collision shapes pass (flowers, tall grass, torches); fences/walls (`collision max Y > 1.0`) block the cell above; `DoorBlock` marks the block directly above as `SOLID` so A* never walks across a `0.1875`-thick door top edge.
- **Zero raw OpenGL (`verifyVulkanSafety`)**: Keeps `mine3d-mc-adapter` free of `org.lwjgl.opengl.*` and `GL11` so Minecraft `26.4.1`'s Vulkan backend stays intact.
- **Budgeted spatial capture (`SpatialCapturePipeline`)**: Scans inner shell (`radius 5`), mid shell (`radius 20`), and priority-dirty invalidations (`radius 64`, burst budget `2 ms`). Runs a throttled background floor scan (`dirtySections.isEmpty() && tick % 10 == 0`) so heavy frames never starve new mid-shell discovery.

---

## Interactive MCP Quickstart and Tool Reference

### Copy-Paste `curl` Session

Run this after `/health` reports `"worldReady": true`:

```bash
# 1. Check health
curl -sf http://127.0.0.1:8080/health && echo

# 2. Initialize MCP session and capture Mcp-Session-Id (case-insensitive header)
SID=$(curl -sD - -o /dev/null -X POST http://127.0.0.1:8080/mcp \
  -H 'Content-Type: application/json' \
  -d '{
    "jsonrpc": "2.0",
    "id": 1,
    "method": "initialize",
    "params": {
      "protocolVersion": "2025-03-26",
      "capabilities": {},
      "clientInfo": {"name": "curl-demo", "version": "1.0"}
    }
  }' | awk 'tolower($1)=="mcp-session-id:"{print $2}' | tr -d '\r')
echo "Session: $SID"

# 3. Acknowledge initialization (expects HTTP 202)
curl -s -o /dev/null -w "initialized HTTP %{http_code}\n" -X POST http://127.0.0.1:8080/mcp \
  -H 'Content-Type: application/json' -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'

# 4. Read compact egocentric view (<= 4 KB)
curl -sf -X POST http://127.0.0.1:8080/mcp \
  -H 'Content-Type: application/json' -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"get_ego_view","arguments":{}}}' | python3 -m json.tool

# 5. Build a parametric castle in Creative (if integrated server or OP authority exists)
curl -sf -X POST http://127.0.0.1:8080/mcp \
  -H 'Content-Type: application/json' -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"build_macro_castle","arguments":{"width":15,"depth":15,"wall_height":6,"tower_count":4,"use_flat_site":true,"execute":true,"mode":"creative"}}}' | python3 -m json.tool

# 6. Poll progress, then stop inputs and close session cleanly (restores pauseOnLostFocus)
curl -sf -X POST http://127.0.0.1:8080/mcp \
  -H 'Content-Type: application/json' -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"stop_action","arguments":{}}}' > /dev/null
curl -s -o /dev/null -w "delete HTTP %{http_code}\n" -X DELETE http://127.0.0.1:8080/mcp -H "Mcp-Session-Id: $SID"
```

Subscribe to real-time events in a second terminal:

```bash
curl -N -H 'Accept: text/event-stream' http://127.0.0.1:8080/mcp/sse
```

### Minimal Python Agent Loop

<details>
<summary><b>Expand stdlib-only starter loop (zero pip packages)</b></summary>

```python
import json
import urllib.request

BASE = "http://127.0.0.1:8080/mcp"
sid = None

def rpc(method, params=None, req_id=1):
    global sid
    payload = {"jsonrpc": "2.0", "method": method}
    if req_id is not None:
        payload["id"] = req_id
    if params is not None:
        payload["params"] = params
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    if sid:
        headers["Mcp-Session-Id"] = sid
    req = urllib.request.Request(BASE, data=json.dumps(payload).encode(), headers=headers, method="POST")
    with urllib.request.urlopen(req, timeout=10) as resp:
        new_sid = resp.headers.get("Mcp-Session-Id")
        if new_sid:
            sid = new_sid
        raw = resp.read().decode()
        return json.loads(raw) if raw else {}

def call_tool(name, arguments=None, req_id=2):
    res = rpc("tools/call", {"name": name, "arguments": arguments or {}}, req_id)
    result = res.get("result", {})
    text = "\n".join(c.get("text", "") for c in result.get("content", []) if c.get("type") == "text")
    return bool(result.get("isError")), text

try:
    rpc("initialize", {
        "protocolVersion": "2025-03-26",
        "capabilities": {},
        "clientInfo": {"name": "py-starter", "version": "1.0"},
    }, 1)
    rpc("notifications/initialized", req_id=None)

    _, ego = call_tool("get_ego_view")
    print(ego)

    _, events = call_tool("poll_ephemeral_events", {"drain": True, "limit": 30})
    print("EVENTS:", events)

    err, move_res = call_tool("move_to", {"x": -180, "y": 66, "z": 180, "arrival_radius": 2.0})
    print("MOVE:", err, move_res)
finally:
    if sid:
        call_tool("stop_action")
        req = urllib.request.Request(BASE, headers={"Mcp-Session-Id": sid}, method="DELETE")
        urllib.request.urlopen(req, timeout=5).close()
```

</details>

### Compact Ego-View Decoder

Default `get_ego_view` output projects an `11x11` egocentric grid (`+5` ahead to `-5` behind, left to right relative to player facing) right below header lines for position, vitals, and autonomous body status:

```text
Ego pos=(-180,66,180) facing=NORTH dim=minecraft:overworld tick=1240
Vitals HP=20.0/20.0 food=20 air=300/300 mode=SURVIVAL
Body state=IDLE goal=none
+5|...#..^....|
+4|...#..^....|
+3|...........|
+2|.....~.....|
+1|...........|
+0|.....@.....|
-1|.....v.....|
-2|...........|
-3|..!...#....|
-4|...........|
-5|           |
Legend: @=self .=walk #=wall ^=up v=drop !=hazard ~=fluid ' '=unmapped
```

*(Illustrative grid layout matching the exact format emitted by `CompactViewFormatter.formatEgoView`.)*

| Symbol | Meaning |
| --- | --- |
| `@` | Player / agent position at `(forward=0, right=0)` |
| `.` | Walkable flat surface |
| `#` | Blocked / wall / non-jumpable obstacle |
| `^` | Step-up (+1 block) |
| `v` | Safe drop |
| `!` | Hazard (`LAVA`, `FIRE`, `CACTUS`, `POWDERED_SNOW`, `MAGMA`, `DEEP_DROP`) |
| `~` | Water / fluid |
| `' '` | Unmapped cell |

### Sensor Tools (9)

Registered in [CoreMcpTools.java](mine3d-bridge/src/main/java/dev/mine3d/bridge/mcp/CoreMcpTools.java). `*` marks required arguments.

<details open>
<summary><b>Expand all 9 sensor tools</b></summary>

| Tool | Arguments | Output / Purpose |
| --- | --- | --- |
| `get_ego_view` | `detail` (`"compact"` \| `"raw"`), `max_chars` (`256..16384`) | Egocentric ASCII walkability grid, hazards, interactables, entities, landmarks, mid-shell summary. Defaults to `4096` chars. |
| `query_spatial_map` | `center` (`{x,y,z}`), `landmark`, `radius` (`0..128`), `filter`, `detail`, `max_chars` (`256..24576`) | Persisted `16x16x16` spatial cell summaries and landmarks. Defaults to `6144` chars. |
| `poll_ephemeral_events` | `drain` (`bool`), `limit` (`1..100`) | Directional `audio_ping` threats, `chat_message`, `salience_event` (`CONTENTS_CHANGED`), and `reflex_interrupt` notices. |
| `lidar_scan` | `angles` (`[{yaw,pitch}]`), `horizontalCount`, `pitch`, `max_dist` | Bounded client-tick `ClipContext` raycasts returning distance, `blockId`, `pos`, and `faceNormal`. |
| `find_flat_site` | `width`*, `depth`*, `max_slope` | Deterministic flat-area search across explored cells in `SpatialMemoryStore`. |
| `tag_landmark` | `name`*, `pos` (`{x,y,z}`), `notes` | Pins a named location into persisted spatial memory. |
| `get_inventory_and_status` | `{}` | Dimension, position, yaw/pitch, facing, HP, food, air, gameMode, selectedSlot, inventory slots, `worldId`. |
| `get_body_status` | `{}` | Autonomous body state, active goal summary, current waypoint, remaining path length, stuck retries, active reflex, last interrupt reason, elapsed ticks. |
| `get_build_progress` | `{}` | `jobId`, `blueprintId`, `mode`, `state`, `placedBlocks`, `totalBlocks`, `failedBlocks`, `elapsedTicks`, `serverMspt`, `lastError`, `undoStackDepth`. |

</details>

### Action Tools (13)

<details open>
<summary><b>Expand all 18 action tools</b></summary>

| Tool | Arguments | Output / Purpose |
| --- | --- | --- |
| `send_chat` | `message`* | Sends chat. Slash commands are blocked unless allowlisted in `allowedChatCommands`. |
| `move_to` | `x`*, `y`*, `z`*, `arrival_radius` | Autonomous 3D A* travel with `Safety > Goal` reflexes. |
| `follow_entity` | `entity_id`*, `distance` | Tracks a visible entity UUID from `get_ego_view`. |
| `explore_radius` | `radius`* (`1..128`), `center` (`{x,y,z}`) | Explores outward in expanding compass legs. |
| `gather_resource` | `item_id`*, `count` (`1..256`) | Locates nearby matching blocks, auto-equips best tool via `BestToolSelector`, navigates, aim-gates, checks LOS in `ClientInputActuator`, mines, and collects. |
| `equip_item` | `item_id`*, `hand` (`"main"` \| `"offhand"`) | Selects or swaps a matching item into the main hotbar slot or offhand (`45`). |
| `equip_armor` | `auto_best` (`bool`, default `true`), `item_id` | Ranks armor via `DataComponents.EQUIPPABLE` and `ItemAttributeModifiers` and swaps safely without losing worn gear. |
| `drop_item` | `item_id`*, `count` (`1..2304`, default `1`), `toward_player` | Turns smoothly toward an optional visible player and drops the exact count via `ContainerInput.THROW`. |
| `chest_transfer` | `pos`* (`{x,y,z}`), `action`* (`"take"` \| `"store"`), `item_id`*, `count`* (`1..2304`) | Navigates into clear LOS, opens container via `AimActionGate`, transfers with paced clicks, syncs `CONTENTS_CHANGED`, and closes. |
| `craft_item` | `item_id`*, `count` (`1..256`, default `1`), `use_nearby_table` (`bool`, default `true`) | Plans and crafts 2x2 inventory or 3x3 crafting-table recipes (40 core recipes), returning `MISSING_INGREDIENTS` or `CRAFTING_TABLE_REQUIRED` on shortfalls. |
| `stop_action` | `{}` | Cancels active body goal or Survival build and releases all virtual movement/attack inputs. |
| `plan_blueprint` | `ops`*, `id`, `name` | Compiles `GeometryOp` DSL ops into a cached blueprint and returns its bounds and `MaterialManifest`. |
| `build_macro_castle` | `style`, `width` (`9..65`), `depth` (`9..65`), `wall_height` (`4..24`), `tower_count` (`0..8`), `keep_floors` (`1..6`), `palette`, `anchor`, `use_flat_site`, `execute`, `mode` | Parametric castle generator and optional immediate Creative or Survival executor. |
| `execute_blueprint` | `blueprint_id`*, `anchor` (`{x,y,z}`), `mode` (`"creative"` \| `"survival"`) | Executes a cached blueprint in tick-batched Creative mode or autonomous 20-TPS Survival mode. |
| `resume_survival_build` | `{}` | Reloads `mine3d/builds/<worldId>.build.json.gz`, reconciles against live world blocks, skips already-placed steps, and resumes. |
| `undo_last_creative_build` | `{}` | Replays the top `CreativeUndoStack` snapshot through the tick-batched server queue. |
| `export_blueprint` | `blueprint_id`*, `filename`*, `format`* (`"json"` \| `"schem_v2"` \| `"schem_v3"` \| `"litematic"`) | Writes safely inside `mine3d/schematics/`. Rejects path traversal. |
| `import_blueprint` | `filename`*, `format` (`"auto"` \| `"json"` \| `"schem_v2"` \| `"schem_v3"` \| `"litematic"`) | Loads a schematic from `mine3d/schematics/` into `BlueprintStore`. |

</details>

### `GeometryOp` DSL Reference (18 Ops)

<details>
<summary><b>Expand all 18 ops and a sample <code>plan_blueprint</code> payload</b></summary>

Positions use `"x,y,z"` strings. Materials use `{"blockId": "minecraft:...", "properties": {...}}` (`properties` optional). Exact record definitions live in [GeometryOp.java](mine3d-builder/src/main/java/dev/mine3d/builder/GeometryOp.java).

| `type` | Fields |
| --- | --- |
| `box` | `min`, `max`, `material` |
| `hollow_box` | `min`, `max`, `material`, `thickness` |
| `cylinder` | `centerBase`, `radius`, `height`, `material`, `hollow` |
| `cone` | `centerBase`, `radius`, `height`, `material`, `hollow` |
| `dome` | `center`, `radius`, `material`, `hollow` |
| `arch` | `centerBase`, `facing`, `span`, `height`, `depth`, `material` |
| `pitched_roof` | `min`, `max`, `ridgeAxis`, `stairMaterial`, `fillMaterial` |
| `staircase` | `start`, `direction`, `width`, `steps`, `stairMaterial`, `supportMaterial` |
| `spiral_stair` | `centerBase`, `radius`, `height`, `stepMaterial`, `pillarMaterial` |
| `battlement_wall` | `start`, `end`, `height`, `wallMaterial`, `merlonMaterial` |
| `window_cutout` | `min`, `max`, `paneMaterial` |
| `doorway` | `pos`, `facing`, `doorMaterial`, `frameMaterial` |
| `interior_floor` | `min`, `max`, `material` |
| `torch_grid` | `min`, `max`, `spacing`, `torchMaterial` |
| `grade_terrain` | `min`, `max`, `fillMaterial`, `topMaterial` |
| `mirror` | `pivot`, `axis`, `ops` (recursive) |
| `repeat_pattern` | `step`, `count`, `ops` (recursive) |
| `palette_swap` | `replacements`, `ops` (recursive) |

Sample `plan_blueprint` call (elevated overhang test structure):

```json
{
  "jsonrpc": "2.0",
  "id": 10,
  "method": "tools/call",
  "params": {
    "name": "plan_blueprint",
    "arguments": {
      "id": "demo-overhang",
      "name": "Demo Overhang",
      "ops": [
        {"type": "box", "min": "0,0,0", "max": "0,3,0", "material": {"blockId": "minecraft:stone_bricks"}},
        {"type": "box", "min": "1,3,0", "max": "1,3,0", "material": {"blockId": "minecraft:stone_bricks"}}
      ]
    }
  }
}
```

</details>

---

## Autonomous Brain Daemon (`mine3d-brain`)

A standalone Rust CLI daemon under `mine3d-brain/` pairs a fast System 1 SSE event gate with a provider-agnostic System 2 tool loop so Minecraft runs autonomously even when nobody is prompting an LLM.

### Build and Test

Run Cargo separately from Gradle and Minecraft on low-RAM hosts (`-j 2`):

```bash
cd mine3d-brain
cargo test -j 2
cargo build --release -j 2
```

The release binary is written to `mine3d-brain/target/release/mine3d-brain`.

### Configure

Copy [mine3d-brain/mine3d-brain.example.toml](mine3d-brain/mine3d-brain.example.toml) to `mine3d-brain.toml` (gitignored) and export your API key in the env var named by `api_key_env`:

```bash
cp mine3d-brain.example.toml mine3d-brain.toml
export OPENAI_API_KEY="your-key-here"   # or GEMINI_API_KEY when provider = "gemini"
./target/release/mine3d-brain --config mine3d-brain.toml
```

Supported providers:
- `openai_compat`: any OpenAI-compatible `/chat/completions` endpoint (OpenRouter, Groq, local `llama.cpp`, or mock HTTP servers). Loopback URLs allow omitting the API key.
- `gemini`: Gemini REST `generateContent` endpoint using the `x-goog-api-key` header (key is never placed in query strings).

### Runtime Architecture

- **System 1 gate (`src/system1.rs`)**: drops `ChatMessage` events with `isSelf: true`, drops blank chat and non-threatening audio pings, debounces multi-line player chat bursts (`chat_debounce_ms = 1500`), wakes immediately on damage, threatening audio (`<= threat_audio_distance`), `goal_completed`, `build_completed`, `reflex_interrupt`, and key salience alerts, and runs an adaptive heartbeat (`35s` idle, `90s` busy).
- **System 2 loop (`src/daemon.rs`, `src/llm.rs`)**: pulls compact `get_ego_view`, `get_body_status`, and buffered events, executes up to `max_tool_steps` (`6`) calling Mine3D's 27 discovered MCP tools plus 3 internal mind tools (`update_agenda`, `append_journal`, `update_social_note`), trims outgoing `send_chat` replies to single-line lowercase `<= 80` chars, and enforces a rolling 60s `max_llm_calls_per_minute` circuit breaker.
- **Persistent mind files (`src/mind.rs`)**: stored atomically per `world_id` under `mine3d/brain/<world_id>/` (gitignored): `persona.md`, `agenda.json`, `journal.md` (auto-trimmed to last `20` entries), and `social.json`.
- **Clean shutdown**: on `SIGINT` or `SIGTERM`, saves mind state, calls `stop_action`, and sends `DELETE /mcp` so `pauseOnLostFocus` restores cleanly.

---

## Portable Agent Skill

A model-agnostic Agent Skill sits in [skills/mine3d/SKILL.md](skills/mine3d/SKILL.md) alongside the condensed tool sheet [skills/mine3d/references/mcp-tools.md](skills/mine3d/references/mcp-tools.md). It walks any coding or tool-use agent through local build/launch, `/health`, the MCP handshake, SSE/polling, ASCII grid interpretation, Creative/Survival building, and clean shutdown.

Symlink it into your agent's skills directory:

```bash
# Generic .agents convention
ln -s "$(pwd)/skills/mine3d" ~/.agents/skills/mine3d

# Gemini / Antigravity / Claude-compatible global skill folder
ln -s "$(pwd)/skills/mine3d" ~/.gemini/config/skills/mine3d
```

---

## Gradle Tasks and Commands

| Command | What It Does |
| --- | --- |
| `./gradlew check :mine3d-mc-adapter:build --warning-mode=all` | Runs all pure JUnit tests, all 4 `verifyModuleIsolation` checks, `verifyVulkanSafety`, and builds the nested mod jar. |
| `./gradlew :mine3d-spatial:check` | Tests and checks only `mine3d-spatial`. |
| `./gradlew :mine3d-builder:check` | Tests and checks only `mine3d-builder` (DSL, macros, NBT, `.schem` v2/v3, `.litematic`, support solver, survival planner/store). |
| `./gradlew :mine3d-body:check` | Tests and checks only `mine3d-body` (reflexes, A*, watchdog, smooth look, `AimActionGate`, `StandTileSelector`). |
| `./gradlew :mine3d-bridge:check` | Tests and checks only `mine3d-bridge` (MCP server, SSE, rate limiter, chat guard, compact formatter, SPI). |
| `./gradlew :mine3d-mc-adapter:verifyVulkanSafety` | Verifies zero `org.lwjgl.opengl.` or `GL11` references in `mine3d-mc-adapter`. |
| `./gradlew :mine3d-mc-adapter:runClient` | Launches Minecraft `26.4.1` with Mine3D loaded (`--args="--quickPlaySingleplayer <world>"` skips title screen). |
| `jar tf mine3d-mc-adapter/build/libs/mine3d-0.1.0-SNAPSHOT.jar \| grep 'META-INF/jars/'` | Confirms the exact four bundled subproject jars. |

Add `--no-daemon -Dorg.gradle.jvmargs=-Xmx768m` on low-RAM machines.

---

## Testing, Benchmarks, and War Stories

### Automated Test Breakdown

Pure modules run without booting Minecraft:

| Module | Test Annotations (`@Test` / `@ParameterizedTest`) | What Is Covered |
| --- | --- | --- |
| `mine3d-spatial` | `21` | Section compression, heightmaps, feature tags, in-place write-gate overwrites, salience alerts, egocentric transforms, multi-agent reads, `EphemeralEventBuffer` eviction, `WorldId` codec round-trips. |
| `mine3d-builder` | `32` | 18-op DSL, `CastleMacro` / `HouseMacro`, multi-part door/bed manifests, `SupportOrderSolver` underneath scaffolding & zero-air-support invariants, GZip NBT (13 tags + depth/length/trailer guards), Sponge `.schem` v2/v3 (>128 palette VarInts), Litematica `.litematic` (negative region `Size`, multi-region, cross-`long` bit packing), path-traversal guards, `CreativeBatchPlanner` / `CreativeUndoStack`, `SurvivalBuildPlanner` / `SurvivalBuildStore`. |
| `mine3d-body` | `51` (incl. 2 `@ParameterizedTest` suites) | `SafetyReflexEngine` overrides, `NativeAStarPathfinder` hazards/drops/water fallback, `StuckWatchdog` nudge/replan/exhaust, `SmoothLookController`, `AimActionGate` tolerance/settle/target-reset/post-hold, `StandTileSelector` LOS rejection and facing cone, `AutonomousBodyController` `Safety > Goal` and `GatherMaterials`. |
| `mine3d-bridge` | `17` | `EmbeddedMcpServer` HTTP/JSON-RPC/SSE round-trips, `RateLimiter`, `ChatSafetyGuard`, `AudioDirection`, `CompactViewFormatter` size budgets, build/interchange MCP tools, sandbox checks. |

Across all four pure modules, the full Gradle suite executes `133` JUnit test cases (`121` annotated test methods plus parameterized expansions) with `verifyModuleIsolation` green on both `src/main/java` and `src/test/java`.

### Live Minecraft `26.4.1` Receipts

Every milestone and realism pass was verified live against Minecraft `26.4.1` (Vulkan backend, singleplayer world `mine3d_smoke`):

| Pass | Key Measurements |
| --- | --- |
| **M2 Live Bridge** | `WorldId`-keyed persistence saved `sp_mine3d_smoke-6494b25b7f7a.spatial.json.gz` (`7.5 KB` gzipped vs `282,869` JSON bytes for 8 cells); clean `SIGTERM` released port `8080`. |
| **M3 Compact Views & Body** | `get_ego_view`: `1,005` chars compact vs `160,063` raw (`159.3x` smaller). `query_spatial_map`: `595` chars compact vs `212,277` raw (`356.8x` smaller). Autonomous travel ran at `~19.8` TPS with zero follow-up MCP calls. |
| **M4 Creative Castle + Undo** | `castle-medieval-15x15` (`15x13x15`, `1,103` blocks, `oak_door = 2`): `COMPLETED 1103/1103 fail=0` in `28` server ticks (`mspt=32.94`, inside the `50 ms` 20-TPS budget). Exported `live_castle_v2.schem` (`632` bytes) and `live_castle_v3.schem` (`632` bytes), re-imported both cleanly. `undo_last_creative_build` restored `1103/1103` in `20` ticks (`mspt=37.36`). |
| **M5 Survival + `.litematic` + Resume** | Pre-flight restock paused cleanly in `2` ticks (`PAUSED_MISSING_MATERIALS`). Run 2 imported `m5_mini_house.litematic` and finished `COMPLETED 98/98 fail=0` in `388` ticks (`19.4s`). Bare-hand cobblestone teardown finished `3/3 fail=0` in `453` ticks (`22.5s`). Disk resume loaded `sp_mine3d_smoke-6494b25b7f7a.build.json.gz` (`348` bytes), skipped the already-placed block, finished `2/2 fail=0` in `12` ticks, and deleted the checkpoint. |
| **Natural Look (`b370b53`)** | Chest restock + scaffold (`3/3 fail=0`, chest detected in `0.5s`), `.litematic` `m5-mini-house` (`98/98 fail=0`, `1,358` ticks, `68.4s`), bare-hand cobblestone teardown (`3/3 fail=0`, `469` ticks, `24.0s`), sneak-place above `oak_door` with `yawErr=0.0 pitchErr=0.0 settleTicks=1 sneak=true`. |
| **SMP Realism (`5bfc968`)** | `T1` `smp-overhang`: `COMPLETED 5/5 fail=0` (`304` ticks, `15.6s`). `T2` through-wall chest restock: `COMPLETED 1/1 fail=0` (`41` ticks, `2.5s`, walked around wall to `(-171, 101, 177)`). `T3` through-wall placement: `COMPLETED 1/1 fail=0` (`29` ticks, `1.5s`, walked around wall to `(-172, 101, 182)`). `T4` `m5-mini-house`: reached `TEARDOWN 98/98` (`fail=3`, `wrong_block_break=0`). `T5` bare-hand cobblestone teardown: `COMPLETED 3/3 fail=0` (`813` ticks, `41.3s`). Extended `AIM_AUDIT`: `177/177` entries (`build_place: 106`, `scaffold_place: 50`, `teardown_break: 20`, `restock_open: 1`, `wrong_block_break: 0`), `MAX_YAW_ERR: 4.05`, `MAX_PITCH_ERR: 4.50`, `MIN_SETTLE_TICKS: 1`, `SNEAK_TRUE_COUNT: 2`, `AIR_PLACE_VIOLATIONS: 0`, `WALL_CLIP_VIOLATIONS: 0`, `AIM_VIOLATIONS: 0`. |

### Known Caveats

- In the SMP Realism `T4` run (`5bfc968`), enforcing strict zero-AirPlace plus strict `Level.clip` LOS plus zero `wrong_block_break` skipped 3 west-roof stair steps (`step=58` at `-171,104,183` occluded by self-standing on the placed stair, `step=59..60` at `-171,104,184..185` occluded by the temporary dirt scaffold at `-173,103,184`). During `TEARDOWN`, 3 interior scaffolds (`-168,103,186`, `-169,102,185`, `-168,102,186`) were skipped as unreachable behind the closed door/roof, and the test script's `285s` poll cap expired before `TEARDOWN` returned `COMPLETED`.
- `gather_resource` line-of-sight rejection is wired inside `ClientInputActuator` using `LineOfSightChecker.checkTarget`, but it was not exercised in the 5-test building script.
- Creative instant building requires integrated singleplayer server access or server-side OP + Creative authority. Client-only play on an unmodded SMP server supports perception, navigation, and Survival building, not `execute_blueprint(mode="creative")`.
- The repository has no `LICENSE` file yet (see [License and Legal Notice](#license-and-legal-notice)).

### War Stories: Bugs That Actually Happened on `26.4.1`

<details>
<summary><b>Expand 9 real failures we hit and fixed during live testing</b></summary>

1. **Eye height vs `Face.UP` geometry (`102.62 < 103.0`).** Standing on flat ground (`y=101`, eye `y=102.62`) and clicking the top face of a `y=102` block (`y=103.0`) is physically impossible without hitting its side first. Strict `Level.clip` caught it immediately, which drove `queueElevationStandScaffold` to build real climbable 1-block-per-tile dirt steps beside tall walls and overhangs.
2. **Block-edge standing (`player.blockPosition()` over air).** When the player stopped at `(-171.50, 102.00, 185.03)` overlapping the edge of a `(-172, 101, 184)` dirt block, Minecraft kept the player standing at `y=102.00` while `blockPosition()` rounded to `(-172, 102, 185)` above air. `NativeAStarPathfinder` rejected 34 steps in a row with `"Start position is not standable"`. Fixed by `resolveStandingTile`, which probes the player's `0.6x0.6` hitbox corners when `raw` fails `isStandable`.
3. **The `0.1875`-thick `oak_door` recessed pocket.** `AdapterWalkabilityGrid` treated a closed door as a full standable block, so A* walked over the doorway and slipped down to `(-168.70, 102.00, 187.50)` inside the door's recessed air gap, stalling 31 remaining steps. Marking the block directly above `DoorBlock` as `SOLID` stops A* from trying to stand on a door's top edge.
4. **Orphan elevation scaffolds hijacking later steps.** Dumping elevation stair blocks into `scaffoldTargets` caused `findNextScaffoldNeeded` to retry unplaced blocks from earlier skipped steps forever. Isolating them in `activeElevationPlan` scoped strictly to `stepCursor` killed both `T1` and `T4` timeouts.
5. **Backwards `spruce_stairs` place/break loops.** In `T4`, placing west-slope roof stairs from an east-side scaffold produced `facing=west` instead of `facing=east`, triggering repeated `wrong_block_break` retries. Teaching `queueElevationStandScaffold` to honor `preferredYaw` dropped `wrong_block_break` to `0`.
6. **Final-waypoint overshoot off 1-block pillars.** `followCurrentPath` stopped its `while` loop at `currentPath.size() - 1` and kept holding `forward=true, jump=true` on top of `(-168, 102, 179)`, walking the player off the pillar repeatedly. Tightening final arrival to `<= 0.22` horizontal with a 4-tick `arrivedIdleTicks` exit guard fixed the `T5` stall.
7. **Bare-hand cobblestone break cap (`200` ticks).** Vanilla bare-hand cobblestone breaking takes `200` ticks, so `MAX_BREAK_TICKS = 200` reset breaking right before the block popped. Raised to `400`.
8. **`dirtySections` starvation under heavy frames.** When `captureInnerShell` spent the full `1.5 ms` tick budget, newly `/setblock`ed chests in the mid shell waited too long to appear. Adding a `dirtySections.isEmpty() && tick % 10 == 0` background floor scan brought chest discovery down to `0.5s`.
9. **Empty client chests and `pauseOnLostFocus`.** Minecraft does not send container contents until a player opens a chest, so section scans never read tile entities for item counts; `ContainerSyncTracker` captures contents on screen open/update instead. Singleplayer also pauses silently when the window loses focus, so `SessionFocusController` temporarily flips `pauseOnLostFocus` off only during active MCP sessions.

</details>

---

## SMP and Multiplayer Deployment

Mine3D is designed to run cleanly as a local client-side mod against standard servers, with optional server-side installation for Creative instant builds.

| Mode / Capability | Singleplayer (Integrated) | Dedicated Server (Vanilla / Unmodded) | Dedicated Server (Mine3D + OP) |
| --- | --- | --- | --- |
| Spatial memory, ego view, audio radar, LiDAR | Yes | Yes | Yes |
| Container summaries (`ContainerSyncTracker`) | Yes (on open) | Yes (on open) | Yes (on open) |
| Autonomous movement, reflexes, `gather_resource` | Yes | Yes | Yes |
| Survival building, chest restock, disk resume | Yes | Yes | Yes |
| Creative instant build + undo | Yes | Returns `CREATIVE_AUTHORITY_UNAVAILABLE` | Yes (with OP + Creative) |

Before connecting to a multiplayer SMP server:

- Keep `"host": "127.0.0.1"`, `"allowNonLoopback": false`, and `"allowedChatCommands": []`.
- Leave `"naturalLookEnabled": true` (`aimToleranceDegrees >= 3.5`, `settleTicksBeforeAct >= 1`, `postActHoldTicks >= 3`).
- Inspect `AIM_AUDIT` lines in `logs/latest.log` if tuning aim thresholds:
  ```text
  AIM_AUDIT kind=build_place target=-169,104,187 yawErr=0.57 pitchErr=0.12 settleTicks=1 sneak=true supportBlock=minecraft:oak_door supportSolid=true losClear=true occluderBlock=none
  ```
- Note that server rules vary. Only run autonomous agents on servers where bot clients are explicitly allowed.

---

## Troubleshooting

<details>
<summary><b>Gradle fails with unsupported class file / wrong Java version</b></summary>

Mine3D targets Java `25`. If your default `java` is 21 or 17, export `JAVA_HOME` to a JDK 25 install before invoking `./gradlew`.

</details>

<details>
<summary><b><code>curl http://127.0.0.1:8080/health</code> returns connection refused</b></summary>

1. Check if Minecraft is still running and inspect `logs/latest.log` for `Mine3D MCP server listening on http://127.0.0.1:8080/mcp`.
2. Check if another process already holds port `8080` (`ss -tlnp | grep ':8080 '`). If so, change `port` in `config/mine3d.json`.
3. Confirm the mod jar is in the instance's `mods/` folder alongside Fabric API `0.170.1+26.4.1`.

</details>

<details>
<summary><b><code>/health</code> returns <code>"worldReady": false</code></b></summary>

The HTTP server starts during client initialization so agents can probe it early, but tool calls that read world state require an active world. Load into a singleplayer save or connect to a server and poll until `"worldReady": true`.

</details>

<details>
<summary><b>HTTP <code>429</code> / JSON-RPC error <code>-32029</code></b></summary>

Your client exceeded `maxRequestsPerSecond` (`30` req/s default). Add backoff or poll less frequently; the 20-TPS autonomous body continues running between calls.

</details>

<details>
<summary><b>Build pauses in <code>PAUSED_MISSING_MATERIALS</code></b></summary>

Call `get_build_progress` and `poll_ephemeral_events` to see the missing items. Either supply them directly in the player's inventory or open a stocked chest/barrel within `48` blocks so `ContainerSyncTracker` indexes its contents, then call `resume_survival_build`.

</details>

<details>
<summary><b><code>execute_blueprint(mode="creative")</code> returns <code>CREATIVE_AUTHORITY_UNAVAILABLE</code> or <code>PERMISSION_DENIED</code></b></summary>

Creative instant building executes on the server thread inside `CreativeBuildExecutor`. It requires either integrated singleplayer or a server with Mine3D installed and OP + Creative permissions. Switch to `mode="survival"` on unmodded SMP servers.

</details>

<details>
<summary><b><code>export_blueprint</code> / <code>import_blueprint</code> rejects a filename</b></summary>

`SchematicFileStore` confines reads and writes to `mine3d/schematics/`. Remove any `..`, leading `/`, or directory escape segments and pass a simple filename such as `castle.schem` or `house.litematic`.

</details>

<details>
<summary><b>Singleplayer freezes whenever you alt-tab to your terminal</b></summary>

Confirm `autoDisablePauseOnLostFocus` is `true` in `config/mine3d.json` and that your client has an active MCP session (`initialize` sent and `DELETE /mcp` not sent yet).

</details>

<details>
<summary><b>Gradle hangs resolving dependencies or using too much RAM</b></summary>

Run with `JAVA_TOOL_OPTIONS=-Djava.net.preferIPv4Stack=true ./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx768m ...`.

</details>

<details>
<summary><b><code>SurvivalBuildExecutor</code> skips blocks during <code>AIM_AUDIT</code></b></summary>

Search `logs/latest.log` for `BUILD_UNREACHABLE`, `ELEVATION_PLAN`, and `AIM_AUDIT`. `losClear=false` names the exact `occluderBlock`, which usually means a wall or temporary scaffold sits between the standing tile and target face.

</details>

---

## Addon SPI and Extensibility

Future addons plug into `AddonRegistry` in `mine3d-bridge` without editing Minecraft adapter internals. Exact interfaces under `mine3d-bridge/src/main/java/dev/mine3d/bridge/spi/`:

```java
public interface Mine3DSensorAddon {
    String id();
    List<ToolDescriptor> tools();
    ToolResult invoke(String toolName, String argsJson);
}

public interface Mine3DActionAddon {
    String id();
    List<ToolDescriptor> tools();
    ToolResult invoke(String toolName, String argsJson);
}

public interface Mine3DMemoryListener {
    String id();
    void onCellUpdated(SpatialCell cell);
}

public interface Mine3DDecisionHook {
    String id();
    Optional<String> beforeAction(String toolName, String argsJson);
    default void afterAction(String toolName, String argsJson, ToolResult result) {}
}
```

- `registerSensor` and `registerAction` roll back tool mappings atomically if a duplicate tool name is detected.
- `Mine3DDecisionHook.beforeAction` lets a fast classifier or safety policy intercept/veto a tool call before execution and observe the `ToolResult` in `afterAction`.
- `Mine3DMemoryListener.onCellUpdated` lets external consumers subscribe to live `SpatialCell` updates without polling MCP.

---

## Milestone History

<details>
<summary><b>Expand verified git commit log (<code>e14acaf</code> .. <code>5bfc968</code>)</b></summary>

| Commit | Scope | Summary |
| --- | --- | --- |
| `e14acaf` | Workspace | Scaffolded 5-module Gradle `9.8.0` and Fabric `26.4.1` project. |
| `3a54278` | `mine3d-spatial` | 3D `16x16x16` section compression, write-gate store, ego view, event ring, `WorldId` codec. |
| `3ae964e` | `mine3d-builder` | 18-op `GeometryOp` DSL, castle/house macros, multi-part manifest, JSON codec, support solver. |
| `cd72b5e` | `mine3d-body` | Safety reflex engine, `PathingBackend` SPI, native 3D A*, explicit JSON adapters. |
| `6c8de23` | `mine3d-bridge` | Virtual-thread MCP + SSE server, 8 M2 tools, rate limiter, chat guard, focus controller. |
| `e329d97` | `mine3d-mc-adapter` | Budgeted capture, audio radar, LiDAR, container sync, focus guard, Jar-in-Jar. |
| `c097b9a` | `mine3d-body` | `AutonomousBodyController`, `StuckWatchdog`, `SmoothLookController`, `GatherMaterials`. |
| `dc39fdf` | `mine3d-bridge` | `CompactViewFormatter` (`<= 4 KB` ego, `<= 6 KB` map) and 6 M3 body control tools. |
| `f24bc4d` | `mine3d-mc-adapter` | Wired 20-TPS `AutonomousBodyController`, `AdapterWalkabilityGrid`, `ClientInputActuator`, `BlockTargetFinder`. |
| `e0c12dc` | `mine3d-bridge` | Aligned inner-shell vertical offset with supporting ground blocks. |
| `9ffce0a` | `mine3d-builder` | Pure-Java GZip NBT, Sponge `.schem` v2/v3, `SchematicFileStore`, Creative batch/undo planner. |
| `5f908d8` | `mine3d-bridge` | `BlueprintStore`, `BuildProgressSnapshot`, 7 M4 build/interchange tools (`21` total). |
| `347750e` | `mine3d-mc-adapter` | `ServerBlockStateMapper`, tick-batched `CreativeBuildExecutor`, undo stack, dirty invalidation. |
| `7a33efc` | Chore | Ignored local `.aif/` memory and runtime schematic/spatial data. |
| `4ceab21` | `mine3d-builder` | Pure-Java Litematica `.litematic` codec, `BitPackedLongArray`, survival store/planner. |
| `fed6356` | `mine3d-bridge` | Enabled Survival blueprint tools, added `resume_survival_build` (`22` total), wired `.litematic`. |
| `678aa51` | `mine3d-mc-adapter` | Fixed `dirtySections` starvation, added 20-TPS `SurvivalBuildExecutor`. |
| `dfde84c` | `mine3d-mc-adapter` | Sneak-place on interactables, unopened-chest probing, stale error fix, `MAX_BREAK_TICKS = 400`. |
| `1217d34` | `mine3d-body` | Added `AimActionGate` state machine and gated gather mining behind settle/post-hold. |
| `b370b53` | `mine3d-mc-adapter` | Gated Survival interactions behind `AimActionGate`, aligned directional stand tiles, fixed mid-shell starvation. |
| `5f6b73c` | `mine3d-builder`, `mine3d-body` | Enforced underneath scaffolding and pure LOS-filtered `StandTileSelector`. |
| `f6d1077` | `mine3d-mc-adapter` | `LineOfSightChecker`, zero-AirPlace guards, `activeElevationPlan`, `resolveStandingTile`, `DoorBlock` top guard, `preferredYaw` stair scaffolds, arrival guard, extended `AIM_AUDIT`. |
| `5bfc968` | Docs | Added `skills/mine3d/SKILL.md`, `mcp-tools.md`, initial `README.md`, and `.gitignore` updates (`saves/`, `*.build.json.gz`). |

</details>

---

## Roadmap Ideas

Planned extensions built on top of the existing SPI and pure modules without modifying core internals:

- Clear the remaining 3 scaffold-occlusion roof stair skips and closed-door interior teardown path in `m5-mini-house` under strict zero-AirPlace + LOS.
- Add an optional `Baritone` backend implementing `PathingBackend` (alongside `NativeAStarPathfinder`) and an optional WorldEdit backend for Creative pasting.
- Add a fast System 1 decision-forwarder addon using `Mine3DDecisionHook`.
- Add Replay Mod / Flashback camera control and an ears-only audio adapter for human blind tests using `Mine3DSensorAddon` and `Mine3DActionAddon`.
- Wire multiple Mine3D instances into a shared multi-agent orchestrator reading one coordinate-indexed `SpatialMemoryStore`.

---

## License and Legal Notice

- **License**: No `LICENSE` file is committed in this repository yet. All rights remain with the repository author until a license file is added.
- **No Mojang assets or code**: A `git ls-files` audit confirms the only tracked binary in this repository is the Apache-licensed `gradle/wrapper/gradle-wrapper.jar`. It contains zero Minecraft jars, decompiled Minecraft source, textures, audio files, world saves, `.schem` files, `.litematic` files, or `.build.json.gz` / `.spatial.json.gz` runtime dumps. Gradle and Fabric Loom resolve Minecraft dependencies locally on the user's machine.
- **Non-affiliation**: Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.
