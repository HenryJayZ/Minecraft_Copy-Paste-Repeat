# Copy&Paste&Repeat

A survival-friendly **Fabric 1.21.11** mod that adds one wand capable of copying complete block states,
complete BlockEntity data (including a smelting furnace's inventory, burn time and cook progress),
and entire entities with passengers.

- **Mod ID:** `copy_paste_repeat`
- **Item:** `copy_paste_repeat:copy_paste_wand` — "Copy & Paste Wand"
- **Environment:** `*` (common/server only, dedicated-server safe, no client entrypoint)
- **Artifact:** `build/libs/copy_paste_repeat-1.0.0.jar`

## Controls

| Input | Action |
|---|---|
| **Shift + Right-Click a block** | Copy that block, its exact BlockState and (if present) its full BlockEntity state. Intercepted before chest/furnace/etc. GUIs. |
| **Shift + Right-Click an entity** | Copy that entity and all of its passengers (inventory, equipment, trades, XP/level, profession, effects, attributes, custom name, variant/color, size, etc.). Intercepted before villagers, horses, boats, minecarts, armor stands, item frames, etc. can react. Players are refused. |
| **Right-Click (not sneaking) with a block stored** | Paste onto the adjacent block at the clicked face. Exact copied state is preserved by default (`lit`, `waterlogged`, `eye`, `powered`, `facing`, etc.). |
| **Right-Click (not sneaking) with an entity stored** | Spawn a clone in the adjacent target cell at the clicked face, shifted upward/outward using the entity's original width & height so it does not suffocate. |
| **Shift + Right-Click air** | Clear the wand to COPY mode (only when something is stored; otherwise reports it is already empty). |
| **Pasting repeatedly** | Pasting **never clears** the wand. Use it as many times as you like. |

Every copy/paste/clear gives an action-bar message, a vanilla sound cue, and server-spawned particles.
The item tooltip shows the current mode (`COPY` / `PASTE BLOCK` / `PASTE ENTITY`), stored payload
summary, payload size and a short controls hint. The wand switches between three generated 16×16
pixel-art textures through `minecraft:custom_model_data`.

A 3-tick cooldown (configurable) prevents a single click from double-firing two actions.

## Recipe

Default survival recipe: 8 iron ingots surrounding 1 stick in a 3×3 crafting grid.

```
III
ISI
III
```

`I` = `minecraft:iron_ingot`, `S` = `minecraft:stick` → 1× `copy_paste_repeat:copy_paste_wand`.
A recipe-unlock advancement is included so it appears in the recipe book normally.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/cpr give [player]` | Gamemasters (op) | Gives a Copy & Paste Wand; drops it if the inventory is full. |
| `/cpr clear` | Any player | Clears the wand in your hand (or first wand in inventory). |
| `/cpr status` | Any player | Shows mode, stored payload summary, config values and config keys. |
| `/cpr mode copy\|paste_block\|paste_entity` | Any player | Switches the mode. `copy` clears payloads; paste modes require a stored payload of that kind. The inactive payload is retained when copying the other kind, so you can switch back. |
| `/cpr config` | Gamemasters (op) | Lists current config and keys. |
| `/cpr config <key> <value>` | Gamemasters (op) | Updates and saves `config/copy_paste_repeat.json`. |

## Config (`config/copy_paste_repeat.json`)

| Key | Default | Meaning |
|---|---|---|
| `allowBedrock` | `true` | Allow copying/pasting bedrock. |
| `allowSpawners` | `true` | Allow spawners, trial spawners and vaults. Full spawner NBT (SpawnData, SpawnPotentials, delays, etc.) is preserved. |
| `allowEntities` | `true` | Allow entity copy/spawn. |
| `allowBosses` | `false` | Allow Ender Dragon, Wither and Warden. Gated on copy, passenger scan and spawn. Dragon `DragonPhase` is reset when enabled. |
| `allowContainers` | `true` | When false, copying container BlockEntities (and pasting container payloads) is refused. Furnaces count as containers. |
| `preserveFacing` | `true` | Preserve exact copied BlockState. When false, `HORIZONTAL_FACING` blocks are rotated to face the player (`player.getHorizontalFacing().getOpposite()`). |
| `maxPayloadBytes` | `200000` | NBT payload size limit (range 1024..2,000,000). Oversized copies/pastes are refused with a friendly message. |
| `cooldownTicks` | `3` | Tick cooldown after each handled interaction (range 0..200). |
| `maxEntitiesPerChunk` | `64` | Refuses entity pastes that would push the target chunk above this count (range 1..1000). |
| `consumeItemsInSurvival` | `false` | When true in survival: pasting a block consumes 1 of the block's item form when one exists; spawning an entity consumes 1 matching spawn egg when one exists (free if the entity has no spawn egg). Creative mode is exempt. |
| `allowOverwriteBlocks` | `false` | Extra safety key. When false, target blocks must be replaceable (air/water/lava/grass/etc.). When true, existing blocks are broken with drops before placement. |
| `allowSelfEmbedding` | `false` | Extra safety key. When false, a solid pasted block may not intersect the player's bounding box. |

Malformed config values are clamped/ignored safely; missing fields use defaults.

## What is preserved

- **Exact BlockState** via `BlockState.CODEC` (facing, axis, half, waterlogged, powered, age, lit,
  end-portal-frame `eye`, chest type, bed color/facing, etc.).
- **Full BlockEntity NBT** via `createNbtWithIdentifyingData(registries)`; old `x`/`y`/`z` are stripped
  and rewritten to the target position on paste. Covers chests, barrels, shulker boxes, hoppers,
  droppers/dispensers, furnaces/smokers/blast furnaces, brewing stands, crafters, chiseled bookshelves,
  decorated pots, signs, banners, beehives, spawners, jukeboxes, campfires, loot tables, etc.
- **Furnaces/Smokers/Blast Furnaces:** `Items`, `cooking_time_spent`, `cooking_total_time`,
  `lit_time_remaining`, `lit_total_time`, `RecipesUsed`, `CustomName`, `Lock`, `components`, and the
  `lit` blockstate. Verified at runtime in a real server: a copied LIT furnace with
  4× Raw Iron + 1× Coal at 100/200 cook progress continued ticking after paste and produced
  `minecraft:iron_ingot` into slot 2, recording `iron_ingot_from_smelting_raw_iron` in `RecipesUsed`.
- **Entities:** full `Entity.saveSelfData(WriteView)` NBT including recursive `Passengers`; fresh UUIDs
  for root + every passenger; Motion zeroed; leash removed; old home/POI/attacker/sleeping references
  and villager brain POI memories cleared; player/owner UUIDs on tamed animals intentionally preserved;
  original width/height stored and used for spawn placement/clearance.
- **Multi-block blocks:** beds (FOOT at target, HEAD at target + facing), doors and tall plants /
  tall seagrass / small dripleaf / pitcher crop (LOWER at target, UPPER at target.up()). Both cells are
  validated before placing and rolled back together on failure.
- **Double chests:** the clicked half is normalized to `type=single` before storing and copying, so it
  carries its own inventory without pointing at a nonexistent neighbor. (Only the clicked half's
  inventory is copied; the other half is not.)
- **Build/protection checks:** build height, world border, loaded chunk, `canEntityModifyAt`
  (spawn protection/world border), occupied target, self-embedding, per-chunk entity cap, and payload
  size are validated before mutation. BlockEntity data is pre-validated with
  `BlockEntity.createFromNbt(...)`; failures roll back instead of leaving a broken block.

## Limitations / notes

- Players cannot be copied (`Can't copy players`), including as passengers of a copied entity.
  Copying a ridden horse with a player rider is refused for that reason.
- Pasting blocks requires replaceable targets by default. Enable `allowOverwriteBlocks` to replace
  solid blocks (existing blocks are broken with drops).
- Ender Dragon/Wither/Warden copying is gated by `allowBosses=false` by default. Ender Dragon spawn
  with bosses enabled is best-effort (phase reset; not part of the automated runtime self-test).
- `preserveFacing=false` rotates any block with `HORIZONTAL_FACING` toward the player; wall-attached
  blocks may then break off due to vanilla support rules. Default is `true` (exact state).
- `consumeItemsInSurvival` is a simple optional cost model, not a full economy: blocks consume their
  item form, entities consume a matching spawn egg only when that entity has one.
- No client code is loaded on dedicated servers; no Mixins are used. The item model switch relies on
  the vanilla 1.21.11 client item definition select property `minecraft:custom_model_data`.

## Build & verify

```bash
./gradlew build                      # compiles, runs unit tests, remaps the jar
python3 scripts/verify_build.py      # inspects jar assets/classes and prints size + SHA-256
python3 scripts/generate_assets.py   # regenerates the 3 pixel-art PNGs + 64x64 icon (optional)
```

Requirements: JDK 21. Gradle wrapper 9.2.0, Loom 1.15.5, Yarn `1.21.11+build.6`, Fabric Loader 0.20.1,
Fabric API `0.141.7+1.21.11`.

Unit tests cover NBT size capping, recursive UUID stripping, exact furnace NBT keys, multi-block
companion offsets, and texture PNG integrity/distinctness. See `API_CONTRACT.md` for the verified
1.21.11 API contract and `RUNTIME_VERIFICATION.md` for the dedicated-server smoke test and in-world
runtime self-test results.
