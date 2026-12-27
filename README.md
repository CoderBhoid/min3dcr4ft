# Mine3D

Modular Fabric `26.4.1` middleman engine that lets non-vision AI agents perceive, navigate, and build in Minecraft Java Edition over MCP JSON-RPC + SSE.

## Modules

Only `mine3d-mc-adapter` imports `net.minecraft.*` or `net.fabricmc.*` (`verifyModuleIsolation` checks `src/main/java` and `src/test/java`).

- `mine3d-spatial`: 3D `16x16x16` chunk-section spatial memory, write-gate salience alerts, foveated ego views, ephemeral event ring buffer, and `WorldId`-keyed disk persistence.
- `mine3d-builder`: 18-op parametric blueprint DSL, castle and house macros, pure-Java GZip NBT, Sponge `.schem` v2/v3 and Litematica `.litematic` codecs, support-order solver with underneath scaffolding, and Survival build checkpoint store.
- `mine3d-body`: 20-TPS safety reflex engine, native 3D A* pathfinder, stuck watchdog, smooth look controller, `AimActionGate`, `StandTileSelector` line-of-sight filter, and autonomous goal controller.
- `mine3d-bridge`: Virtual-thread MCP server (`127.0.0.1:8080/mcp`), SSE stream (`/mcp/sse`), compact view formatter, safety guards, addon SPI, and 22 core tools.
- `mine3d-mc-adapter`: Split-source Fabric `26.4.1` glue (Jar-in-Jar packaging, budgeted capture, audio radar, LiDAR, line-of-sight raycasting, tick-batched Creative executor, and 20-TPS Survival builder).

## Requirements & Build

- Java `25`
- Minecraft `26.4.1`, Fabric Loom `1.19.7`, Fabric Loader `0.20.1`, Fabric API `0.170.1+26.4.1`

Run all unit tests, isolation checks, Vulkan safety checks, and build the bundled jar:
```bash
JAVA_HOME=/path/to/jdk-25 ./gradlew check :mine3d-mc-adapter:build
```

The built mod jar is written to `mine3d-mc-adapter/build/libs/mine3d-0.1.0-SNAPSHOT.jar` with the four internal modules nested under `META-INF/jars/`.

Launch the development client:
```bash
JAVA_HOME=/path/to/jdk-25 ./gradlew :mine3d-mc-adapter:runClient
```

Verify the bridge once a world loads:
```bash
curl -sf http://127.0.0.1:8080/health
```

## Portable Agent Skill

A model-agnostic Agent Skill lives at [skills/mine3d/SKILL.md](skills/mine3d/SKILL.md) with a complete tool reference at [skills/mine3d/references/mcp-tools.md](skills/mine3d/references/mcp-tools.md).

Install it for local coding agents by symlinking `skills/mine3d` into your agent skills directory:
```bash
ln -s "$(pwd)/skills/mine3d" ~/.agents/skills/mine3d
# or for Claude Code / Antigravity:
ln -s "$(pwd)/skills/mine3d" ~/.gemini/config/skills/mine3d
```

## Legal Note

This repository contains only original Mine3D source code and the Apache-licensed Gradle wrapper. It includes no Mojang jars, decompiled Minecraft source, textures, audio, or world saves. Gradle/Fabric Loom resolves Minecraft dependencies locally on the user's machine. Not an official Minecraft product; not approved by or associated with Mojang or Microsoft.
