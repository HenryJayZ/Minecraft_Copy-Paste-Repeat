# Minecraft_Copy&Paste&Repeat

Copy full block states, block-entity state (furnaces, containers, spawners, …) and entities with their passengers, then paste them as many times as you like.

This repository holds two independent editions because Java `.jar` mods and Horizon `.hmod` mods use different toolchains:

| Edition | Target / toolchain | Branch | Built artifact |
| --- | --- | --- | --- |
| **Fabric (Java Edition)** | Minecraft 1.21.11, Fabric Loader 0.20.1, Fabric API 0.141.7+1.21.11, Yarn 1.21.11+build.6, Loom 1.15.5, Gradle 9.2.0, Java 21 | [`fabric`](../../tree/fabric) | `build/libs/copy_paste_repeat-1.0.0.jar` — 72,639 bytes, SHA-256 `2317017f917570804bcb4827b8ad38b431dc69bbf73ce60de4a3e9fc2f3f8d6a` |
| **Horizon (Rust)** | Horizon 26.3, pinned SDK `c666da0ce8ba97d5542e9d321d40f9df10455e29` (Nightly 2026-12-20), sandboxed WebAssembly `.hmod` | [`horizon`](../../tree/horizon) | `dist/copy_paste_repeat.hmod` — 3,875,804 bytes, SHA-256 `310f3b9757d7145951e4aa280bba94b92d10c7c95237cc778c46c4c452a836c5` |

The two edition branches are the authoritative sources (each holds its complete project at its branch root, built and verified by a separate agent). `main` is only this index page.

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

## Which branch should I use?

- **Minecraft 1.21.11 with Fabric Loader** → build `fabric` and drop `copy_paste_repeat-1.0.0.jar` into your `mods/` folder.
- **Horizon 26.3** → copy `horizon`'s `dist/copy_paste_repeat.hmod` into the instance's `horizon-mods/` folder and add `mod.copy_paste_repeat:true` to `horizon-mods.txt` beside `options.txt`. Fabric `.jar` mods do not run in Horizon.
