# Copy&Paste&Repeat — Horizon 26.3 edition

A sandboxed WebAssembly `.hmod` for **Horizon 26.3** (Minecraft 26.3 rewritten in Rust), pinned to SDK build `c666da0ce8ba97d5542e9d321d40f9df10455e29` (Nightly 2026-12-20). It adds `copy_paste_repeat:copy_paste_wand`, a clipboard wand that copies full block states, block-entity data and entities (with passengers) and pastes them repeatedly.

> Fabric/Java `.jar` mods cannot run in Horizon. The Java edition lives on the `fabric` branch of this repository.

## Build

Requires `cargo-horizon-mod` installed from the pinned Horizon commit and Rustup (the wasm build auto-installs the SDK's pinned Rust `1.99.1` with `rust-src` and the wasm target on first use):

```sh
cargo install --locked --git https://github.com/horizon-rust/horizon \
  --rev c666da0ce8ba97d5542e9d321d40f9df10455e29 cargo-horizon-mod

cargo test
cargo clippy --all-targets -- -D warnings
cargo horizon-mod build --wasm
cargo horizon-mod check target/horizon-mod/copy_paste_repeat.hmod
```

Artifact: `target/horizon-mod/copy_paste_repeat.hmod`.

## Install (WebAssembly mod — no native trust prompt)

1. Complete a Horizon 26.3 instance (install the instance's Horizon build first).
2. Copy `target/horizon-mod/copy_paste_repeat.hmod` into the instance's `horizon-mods/` folder.
3. Add this line to `horizon-mods.txt` beside `options.txt` (create the file if missing):

   ```text
   mod.copy_paste_repeat:true
   ```

4. Start the game. **The mod must be enabled on both the server/LAN host and joining clients** (`side = "both"`), because it registers an item and a client tooltip.
5. In-game: `/cpr give` (or craft 8 iron ingots around 1 stick; or use `/give @s copy_paste_repeat:copy_paste_wand`).

## Controls

| Input | Action |
| --- | --- |
| **Shift + Right-Click a block** | Copy exact BlockState + full BlockEntity state (intercepted before furnaces/chests/etc. open). |
| **Shift + Right-Click an entity** | Copy entity + all passengers, inventory/equipment, trades, effects, attributes (intercepted before trade/mount GUIs). Players are refused. |
| **Right-Click a block face** | Block clipboard: paste on the adjacent block position, preserving facing/rotation/lit/eye/waterlogged and block-entity data. Entity clipboard: spawn a clone at that face with fresh UUIDs and collision-checked position. |
| **Shift + Right-Click air** | Clear the clipboard to **Copy Mode** (only when a Paste mode is loaded). |
| **`/cpr give [player]`** | Give a fresh Copy & Paste Wand. |
| **`/cpr clear`** / **`/cpr mode copy`** | Clear the held wand (or first wand in inventory). |
| **`/cpr status`** | Print mode, stored content summary and payload byte size. |
| **`/cpr config <key> <value>`** | Operator (level 2) config update, saved to `config/copy_paste_repeat.toml`. |

Pasting never clears the clipboard: **Copy, Paste, Repeat.**

## Config — `config/copy_paste_repeat.toml`

```toml
allowBedrock = true
allowSpawners = true
allowEntities = true
allowBosses = false
allowContainers = true
preserveFacing = true
maxPayloadBytes = 200000
cooldownTicks = 3
maxEntitiesPerChunk = 64
consumeItemsInSurvival = false
```

- `preserveFacing = false` rotates horizontal `facing`, `axis` (x/z) and sign `rotation` toward the player's look direction at paste time; other properties stay untouched. Default `true` preserves the exact copied state.
- `allowBosses` gates Wither and Ender Dragon. With it enabled, a copied dragon starts with `DragonPhase = 0`.
- `allowContainers` gates copying/pasting container block entities (chests, furnaces, hoppers, shulkers, barrels, brewing stands, crafters, dispensers/droppers, chiseled bookshelves).
- `maxPayloadBytes` caps the serialized `custom_data.cpr` payload before it is written to the item component (1024–2,000,000; default 200,000).
- `maxEntitiesPerChunk` is checked over the target chunk's bounding box before spawning.
- `consumeItemsInSurvival = true` charges 1 `minecraft:iron_ingot` from the player's inventory for each successful copy/paste in Survival.
- Keys are camelCase as above; snake_case spellings are also accepted by the parser. `/cpr config` rewrites the file with camelCase.

## What gets copied

- **Blocks:** exact `{Name, Properties}` state NBT (facing, axis, half, part, lit, eye, waterlogged, powered, age, type, …) plus full `BlockEntity.saveWithoutMetadata` data.
- **Furnaces / blast furnaces / smokers:** `Items` (input, fuel, output), `lit_time_remaining`, `lit_total_time`, `cooking_time_spent`, `cooking_total_time`, `speed_multiplier`, `RecipesUsed`, `CustomName`, and the `lit` blockstate property. The block entity data is re-applied after the lit state is placed, so smelting continues with remaining fuel and progress.
- **Containers:** chest/barrel/shulker/hopper inventories. Clicked double-chest halves are normalised to `type=single` so a half never points at a missing neighbour.
- **Spawners:** `SpawnData`, `SpawnPotentials`, `Delay` and the rest of the spawner compound.
- **End portal frames:** `eye=true` is part of the copied blockstate.
- **Beds:** foot base + head companion at the horizontal `facing` offset; clicking either half normalises to a foot base.
- **Doors / tall plants / any `half=upper|lower` state:** lower base + upper companion at `[0, 1, 0]`; both cells must be replaceable.
- **Entities:** full `saveWithoutId` tree including nested `Passengers`, equipment, attributes, effects, custom names, villager `Offers`/`Xp`, variants, slime size, charged creeper, etc. Stored sanitised (no UUIDs, no stale leash/brain/home/hive/hurt memories, zero `Motion`). Every paste recursively assigns fresh UUID v4 values to the root and every passenger. Players are rejected; bosses are gated by `allowBosses`; non-living entities that `/summon` accepts (boats, minecarts, armor stands, item frames, crystals, …) use the same path.

## Runtime test checklist (Horizon 26.3)

1. `/cpr give` → wand appears with the **copy clipboard** icon and a dynamic tooltip.
2. Shift+Right-Click a **lit furnace** with iron ore + coal → toolbar changes to **paste block** icon; action bar says `Copied Blast Furnace (LIT; …)`.
3. Right-Click the top/side of a solid block with a clear adjacent cell → furnace appears lit and **continues smelting**; check input/fuel/output slots and that cook/burn progress did not reset. Repeat paste 2–3 times without re-copying.
4. Shift+Right-Click an **End Portal Frame with an Eye of Ender** → paste it → eye is preserved.
5. Shift+Right-Click a **spawner with a mob set** → paste → spawner keeps its mob configuration.
6. Shift+Right-Click a **chest with items** (including a double chest) → paste into air → single chest with the same items; no crash or item loss.
7. Shift+Right-Click a **villager with trades** and a **mob riding another mob / chested mule** → trade/mount GUI does not open; icon switches to **paste entity**; Right-Click a block face → clone spawns with trades/riders and a fresh UUID (paste twice to confirm independent copies; `/data get entity @e[type=villager,limit=1]` or compare `/data get entity` UUIDs).
8. Shift+Right-Click a **bed** and a **door** → paste → both halves appear correctly; blocks with no room refuse cleanly.
9. Shift+Right-Click **bedrock** / **dragon egg** → allowed by default; set `allowBedrock=false` and confirm refusal.
10. Shift+Right-Click a **player** → `Can't copy players.`
11. Shift+Right-Click **air** while in Paste mode → clipboard clears to **copy** icon (`Wand cleared — Copy Mode.`); Right-Click air does not clear.
12. `/cpr status` shows mode, stored summary and payload bytes. `/cpr config allowBosses true` persists to `config/copy_paste_repeat.toml`; `/cpr config allowBedrock false` refuses bedrock copy/paste. Restart the world and confirm config reloads.
13. Set `maxPayloadBytes` low (e.g. 1024) and try copying a full double chest → friendly size error, no crash.
14. `/cpr clear` clears either held hand wand or the first wand in inventory.
15. Test with two clients/LAN: toggling the click with the wand opens no furnace/chest/trade GUI on either side; off-hand item is not used.

## Layout

```text
horizon-mod.toml                  mod manifest (id copy_paste_repeat, side both)
Cargo.toml                        horizon-mod-api path dependency + SDK pin
src/lib.rs                        Hooks, commands, world actions, tooltip ItemPart
src/model.rs                      pure clipboard codec, NBT size, UUIDs, plans, summaries, tests
src/config.rs                     config parse/write + tests
assets/copy_paste_repeat/         item definition, 3 models, 3 16×16 PNGs, lang
data/copy_paste_repeat/           item declaration + shaped recipe
tools/generate_icons.py           deterministic Pillow pixel-art generator
icon.png                          64×64 mod icon (nearest-neighbour upscale)
HORIZON_API_AUDIT.md              verified 26.3 SDK API mapping and caveats
```
