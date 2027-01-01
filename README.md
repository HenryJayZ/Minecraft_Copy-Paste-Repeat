# Minecraft_Copy&Paste&Repeat

Copy full block states, block-entity state (furnaces, containers, spawners, …) and entities with their passengers, then paste them as many times as you like.

This repository holds two independent editions because Java `.jar` mods and Horizon `.hmod` mods use different toolchains:

| Edition | Target | Toolchain | Branch |
| --- | --- | --- | --- |
| **Fabric (Java Edition)** | Minecraft 1.21.11, Fabric Loader 0.20.1, Fabric API 0.141.7+1.21.11, Yarn 1.21.11+build.6, Loom 1.15.5, Gradle 9.2.0, Java 21 | Gradle + Fabric Loom | [`fabric`](../../tree/fabric) |
| **Horizon (Rust)** | Horizon 26.3, pinned SDK `c666da0ce8ba97d5542e9d321d40f9df10455e29` (Nightly 2026-12-20), sandboxed WebAssembly `.hmod` | `cargo-horizon-mod` + `horizon-mod-api` | [`horizon`](../../tree/horizon) |

## Controls (shared design)

- **Shift + Right-Click a block** — copy its exact BlockState and full BlockEntity data (intercepted before furnaces/chests/openable blocks).
- **Shift + Right-Click an entity** — copy the entity and all passengers (intercepted before villager trade / mounting GUIs). Players are refused.
- **Right-Click a block face** — paste the clipboard onto the adjacent block:
  - Block loaded: exact copied state, full furnace/container/spawner data, safe multi-block placement (beds, doors, tall plants; double chests normalised to single).
  - Entity loaded: spawn a clone with fresh UUIDs for the root and every passenger, zeroed motion, and collision-checked placement.
- **Shift + Right-Click air** — clear the clipboard back to Copy mode (Paste modes only).
- **`/cpr give [player]`**, **`/cpr clear`**, **`/cpr status`**, **`/cpr mode copy`**, **`/cpr config <key> <value>`**.
- Pasting never clears the clipboard — Copy, Paste, Repeat.

## Safety defaults

`allowBedrock=true`, `allowSpawners=true`, `allowEntities=true`, `allowBosses=false`, `allowContainers=true`, `preserveFacing=true`, `maxPayloadBytes=200000`, `cooldownTicks=3`, `maxEntitiesPerChunk=64`, `consumeItemsInSurvival=false`.

## Branch layout

Each edition branch contains its complete project at the branch root, including `API_CONTRACT.md` (Fabric) or `HORIZON_API_AUDIT.md` + `README.md` (Horizon). The `fabric` and `horizon` branches are built by separate agents and merged into `main` once both are verified.
