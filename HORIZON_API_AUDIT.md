# Horizon 26.3 API Audit — Copy&Paste&Repeat

**Pinned target:** Horizon build `c666da0ce8ba97d5542e9d321d40f9df10455e29` (short `c666da0`), **Minecraft 26.3**, Nightly 2026-12-20.
**SDK release:** <https://github.com/horizon-rust/horizon/releases/tag/sdk-c666da0ce8ba97d5542e9d321d40f9df10455e29>
**Mod API:** `0.2` (`horizon-mod-api` / `mod_api`), Rust edition 2024, pinned WASM toolchain `1.99.1`.
**Why 26.3:** upstream `main` moved to Minecraft **26.4.1** on 2026-12-20 (`fdbb47cf967b`, then `c79112827764`; current Nightly 2027-01-01 is `0632bb9`). `c666da0` is the latest 26.3 SDK-published build before that bump, so this project pins `c666da0`.

Verified against the real SDK source fetched into `.horizon/sdk/api/` and Horizon source at `c666da0` (`crates/horizon-mod-vocab`, `crates/horizon-assets`, `crates/horizon-client/src/save`). Nothing in this audit is guessed; every entry names the exact API item.

---

## 1. Decision gate

**Chosen mode:** **sandboxed WebAssembly `.hmod`** (`kind = "mod"`, `cargo horizon-mod build --wasm`), `side = "both"`.

Every core feature compiles using only `horizon-mod-api` + data/assets:
- no `[[inject]]`
- no `[[native.mixin]]`
- no `[native]` table
- no use of any API marked *Not on wasm* (the only host path marked *Not on wasm* in the touched areas is `Host::instance_dir`; not used).

**API gaps blocking the requested feature set:** **none** found in the `c666da0` SDK. Runtime caveats are listed at the end.

---

## 2. Feature matrix

| Requested feature | Status | Verified API / implementation |
| --- | --- | --- |
| Register custom item `copy_paste_repeat:copy_paste_wand` | **SUPPORTED** | Data-driven declaration `data/copy_paste_repeat/horizon/item/copy_paste_wand.json` (`template: minecraft:stick`, `max_stack_size: 1`, `minecraft:unbreakable: {}`). In code: `Registrar::item_key("copy_paste_repeat:copy_paste_wand") -> ItemKey` + `Registrar::item_part(item, CopyWandPart)`. Both sides. |
| Crafting recipe: 8 iron ingots + 1 stick | **SUPPORTED** | 26.3 data-pack shaped recipe at `data/copy_paste_repeat/recipe/copy_paste_wand.json`: `type: minecraft:crafting_shaped`, pattern `III/ISI/III`, `result.id = copy_paste_repeat:copy_paste_wand`, `count = 1`. Matches Horizon's verified `crafting_shaped` loader (`data/<ns>/recipe/*.json`). |
| Three dynamic item icons via `custom_model_data` | **SUPPORTED** | `assets/copy_paste_repeat/items/copy_paste_wand.json`: `type: minecraft:select`, `property: minecraft:custom_model_data`, default `index 0`; cases `"copy"`, `"paste_block"`, `"paste_entity"`. Verified in `horizon-assets/src/item_model.rs`: `SelectProperty::CustomModelData(i)` reads `minecraft:custom_model_data.strings[i]` (`select_value`, lines ≈1917–1927). No custom client model hook needed. We write `{"strings":["<mode>"]}` into `minecraft:custom_model_data` on every mode change. |
| Intercept Shift+Right-Click on a block **before** opening furnace/chest GUI | **SUPPORTED** | `Hooks::use_item_on_block(host: HostSide, &mut UseItemOnBlockEvent) -> Flow`, phase `UsePhase::ItemBeforeBlock`. This fires before the item's `on_item_use_first` and before the block is asked anything (ahead of the sneak gate). Returning `Flow::Cancel` with `*event.cancellation_result = SuccessServer/Consume` ends the click. `BlockClick { dimension, pos, hit.face, hand, stack, player, player_entity_id, side }`. Client also cancels with `Consume` so no GUI prediction or off-hand fallback runs. |
| Intercept Shift+Right-Click on a mob/entity **before** trade/mount GUI | **SUPPORTED** | `Hooks::entity_interact(host: HostSide, &mut EntityInteractEvent) -> Option<InteractionResult>` (side both, v2, replace). Runs where `Player.interactOn` starts, before the entity's own interact and before `Item.interactLivingEntity`. Event: `dimension`, `hand`, `entity: i32` (network id), `kind`, `stack`. Server resolves `EntityRef` with `host.entity(id as u32)` and the player with `host.players().acting_player()`. Client returns `Some(Consume)`. |
| Read/write full BlockState (lit, eye, half, facing, waterlogged, type, …) | **SUPPORTED** | `Host::block_state_nbt(BlockState) -> Option<Compound>` writes `{Name, Properties}`; `Host::block_state_from_nbt(&Compound) -> Option<BlockState>` reconstructs the exact state. `LevelRef::block_state(host, pos)`. `LevelRef::set_block(host, pos, state, BlockUpdateFlags) -> Result<bool, LevelWriteError>` with `NEIGHBORS | CLIENTS`. `HostBlockStates::block_states()` → `BlockStates::replaceable`, `has_block_entity`, `block_entity_type`. |
| Read/write full BlockEntity state, especially furnaces, chests, spawners, signs, shulkers | **SUPPORTED** | `Host::block_entity(level, pos) -> Option<BlockEntityRef>`; `BlockEntityRef::data(host) -> Option<Compound>` = `BlockEntity.saveWithoutMetadata`; `BlockEntityRef::replace_data(host, data) -> Result<bool, BlockEntityError>` = transactional replace-load + client update, retaining identity/position. Exact 26.3 furnace keys verified in `horizon-client/src/save/block_entity_encode.rs:49–65` / `save.rs:1310–1330`: `Items`, `lit_time_remaining`, `lit_total_time`, `cooking_time_spent`, `cooking_total_time`, `speed_multiplier`, `RecipesUsed`; `CustomName` rides in the same compound. Spawner data (`SpawnData`, `SpawnPotentials`, `Delay`) saves through `BlockEntity::Spawner(s) => s.save()`. Chest pairing is a blockstate `type=left/right` (not BE NBT) and is normalised to `type=single`. |
| Serialize, clone, regenerate fresh UUIDs, spawn arbitrary entities/mobs with passengers, equipment, variants, villager trades | **SUPPORTED** | `EntityRef::nbt(&mut ServerHost) -> Option<Compound>` (`saveWithoutId`; mob branch uses `mob_tree_nbt` and includes `Passengers`, villager `Offers`/`Xp`). `ServerHost::summon(dimension, kind, pos, nbt) -> Option<u32>` is the `/summon` path: sets root `id`, strips `horizon:finalize`, calls `place_summoned` on the root and all `Passengers`, spawns the full tree. Before storing we strip `UUID`, `leash`/`Leash`, `RootVehicle`, `Brain`, `home_pos`/`HomePos`, `hive_pos`, hurt memories, legacy `TileX/Y/Z`, `block_pos` (hanging entities reattach from the new Pos), zero `Motion`, and set `DragonPhase = 0` for the dragon. On **every** paste we recursively add fresh UUID v4 int arrays (version + RFC 4122 variant bits) for root and every passenger. Dimensions from `Host::entity_type_dimensions(kind) -> EntityTypeDimensions { width, height, eye_height }`. |
| Drop-in per-item custom data storage | **SUPPORTED** | `minecraft:custom_data` component holds root key `cpr` (version, mode, block/entity payload, summary metadata); read via `ItemStack::components().as_nbt()`, write via `ItemStack::apply_components(&Compound)`. `minecraft:custom_model_data` set in the same patch. Stored payload is size-checked (`nbt_size` over the real NBT tree) before writing. |
| Dynamic item tooltip / action bar / sounds / particles | **SUPPORTED** | Client tooltip: `ItemPart::tooltip(&self, &dyn ClientHost, &mut TooltipEvent)` adds colored lines (ABGR-packed colors; `TooltipEvent.lines: &mut Vec<(Text, u32)>`). Action bar: `PlayerRef::action_bar(&mut ServerHost, Text) -> Result<bool, TextFormError>`. Sounds: `LevelRef::play_sound(host, sound, at, SoundSource, volume, pitch)` and `PlayerRef::play_sound`. Particles: `LevelRef::send_particles(host, &ParticleOptions, state, at, spread, speed, count)` with keys from `Registrar::particle_key("minecraft:…")` and `ParticleOptions::simple(key)`. |
| Commands `/cpr give`, `clear`, `status`, `config` | **SUPPORTED** | `Hooks::register_commands` → `Command::new("cpr give [player:player]")`, `Command::new("cpr clear")`, `Command::new("cpr status")`, `Command::new("cpr mode copy")`, `Command::op("cpr config <key:cpr_key> <value:word>", 2)`. `Registrar::register_command_argument("cpr_key", ChoiceArgument::new(CONFIG_KEYS))`. `Hooks::run_mod_command` receives `CommandInvocation`; `CommandArgumentValue::{Player, String, Custom}`; feedback via `host.commands().feedback(Text)` and `host.mod_command_fail(Text)`. |
| Persistent config (JSON/TOML) | **SUPPORTED** (TOML file) | `Hooks::register_configs` pushes `Config::new("copy_paste_repeat", ConfigKind::Common, DEFAULT).file("copy_paste_repeat.toml")`. `config_loading` / `config_reloading` deliver `ConfigFile { mod_id, kind, file, text }`. `/cpr config` writes through `host.config_files().write(&ConfigPath::new("copy_paste_repeat.toml")?, bytes)` (checked atomic config service, 4 MiB cap). **Deviation:** Horizon config service uses checked text files under `config/`; this mod uses `config/copy_paste_repeat.toml` (TOML-shaped, camelCase keys per prompt; parser also accepts snake_case) instead of `copy_paste_repeat.json`. |
| Multiplayer / dedicated-server splitting | **SUPPORTED** | Manifest `side = "both"` (required because the item declaration + client tooltip are client-visible). All mutations are in `HostSide::Server` / `&mut dyn ServerHost`; `HostSide::Client` branches only consume clicks. No client-only imports, no filesystem assumptions, no native-only calls. |
| Safe multi-block beds/doors/tall plants + single chest conversion | **SUPPORTED** (mod logic) | Pure `plan_block_placement`: bed → `part=foot` base + `part=head` companion at horizontal `facing` offset; `half=upper/lower` states (doors, tall plants, etc.) → `half=lower` base + `half=upper` at `[0,1,0]`; beds/doors clicked on the upper/head half are normalised to a lower/foot base. Paste validates both target cells and rolls the base back if the companion fails. Double chest `type=left/right` → `type=single`; pairing keys stripped from BE data. |
| Safety caps (payload bytes, cooldown, chunk entity cap, boss/bedrock/spawner/container flags, player-copy rejection) | **SUPPORTED** (mod logic) | `maxPayloadBytes` checked with pure NBT size accounting before writing the item; per-player cooldown decremented in `Hooks::server_tick` (`ServerTickPhase::ServerTickStart { world_running: true }`); `maxEntitiesPerChunk` checked via `LevelRef::entities_in` over the target chunk; `allowBosses` gates Wither/Ender Dragon; `allowBedrock`, `allowSpawners`, `allowContainers` gate copy and paste; players rejected by `kind == "minecraft:player"`. `consumeItemsInSurvival` (optional, default false) charges 1 `minecraft:iron_ingot` per successful copy/paste in Survival via `PlayerRef::inventory_slots` + `set_inventory_slot`. |
| Collision-safe entity paste position | **SUPPORTED** | Pure `find_spawn_y` moves up in 0.25-block steps (max 4 blocks) until `LevelRef::has_collisions(host, aabb) == Some(false)`. If none, paste is refused with a friendly message. Exact AABB uses stored `EntityTypeDimensions` width/height. |

---

## 3. Exact API signatures relied on

All paths relative to `.horizon/sdk/api/crates/horizon-mod-vocab/` unless noted.

```rust
// Hooks (generated/mod_api_generated.rs)
fn register(&self, r: &mut dyn Registrar, context: &RegistrationContext);
fn register_configs(&self, host: HostSide, event: &mut RegisterConfigsEvent<'_>);
fn config_loading(&self, host: HostSide, event: &mut ConfigLoadingEvent<'_>);
fn config_reloading(&self, host: HostSide, event: &mut ConfigReloadingEvent<'_>);
fn server_tick(&self, host: &mut dyn ServerHost, event: &mut ServerTickEvent<'_>);
fn register_commands(&self, host: &mut dyn ServerHost, event: &mut RegisterCommandsEvent<'_>);
fn run_mod_command(&self, host: &mut dyn ServerHost, event: &mut RunModCommandEvent<'_>) -> Flow;
fn use_item_on_block(&self, host: HostSide, event: &mut UseItemOnBlockEvent<'_>) -> Flow;
fn entity_interact(&self, host: HostSide, event: &mut EntityInteractEvent<'_>) -> Option<InteractionResult>;
fn right_click_item(&self, host: HostSide, event: &mut RightClickItemEvent<'_>) -> Flow;

// Block state + block entity
Host::block_state_nbt(&self, state: BlockState) -> Option<Compound>
Host::block_state_from_nbt(&self, nbt: &Compound) -> Option<BlockState>
LevelRef::block_state(&self /* host */, pos: [i32; 3]) -> Option<BlockState>
LevelRef::in_world_bounds(host, pos) -> Option<bool>
LevelRef::is_loaded(host, pos) -> bool
LevelRef::height(host) -> Option<(i32, i32)>
LevelRef::has_collisions(host, aabb: [f64; 6]) -> Option<bool>
LevelRef::set_block(host, pos, state: BlockState, flags: BlockUpdateFlags) -> Result<bool, LevelWriteError>
Host::block_entity(level: LevelRef, pos: [i32; 3]) -> Option<BlockEntityRef>
BlockEntityRef::data(host: &dyn Host) -> Option<Compound>
BlockEntityRef::replace_data(host: &mut dyn ServerHost, data: Compound) -> Result<bool, BlockEntityError>
BlockStates::replaceable(state) -> Option<bool>
BlockStates::has_block_entity(state) -> Option<bool>
BlockStates::block_entity_type(state) -> Option<String>

// Entities
EntityRef::nbt(self, host: &mut dyn ServerHost) -> Option<Compound>
EntityRef::kind(host) -> Option<EntityTypeKey>; EntityTypeKey::id(host) -> String
EntityRef::name(host) -> Option<String>; EntityRef::position(host) -> Option<[f64; 3]>
Host::entity_type_dimensions(&self, entity_type: &str) -> Option<EntityTypeDimensions>
Host::entity(&self, id: u32) -> Option<EntityRef>
ServerHost::summon(&mut self, dimension: &str, kind: &str, pos: [f64; 3], nbt: Compound) -> Option<u32>
LevelRef::entities_in(host, min: [f64; 3], max: [f64; 3]) -> Option<Vec<EntityRef>>
LevelRef::random(host) -> Option<LegacyRandom>; LegacyRandom::state() -> u64

// Item stack + components
ItemStack::components(&self) -> Option<&Components>; Components::as_nbt(&self) -> &Compound
ItemStack::apply_components(&mut self, patch: &Compound) -> Result<(), StackError>
ItemStack::set_count(&mut self, count: u32) -> Result<(), StackError>
ItemPlace::PlayerHand { player: u128, hand: Hand }
ItemPlace::edit(host, tx, |stack: &mut ItemStack| …) -> bool
ServerHost::transaction(|host, tx| -> Result<_, _>)

// Config service (content/config_files.rs, host/config.rs)
Config::new(mod_id, ConfigKind::Common, default).file("copy_paste_repeat.toml")
ConfigFiles::write(&self, file: &ConfigPath, bytes: &[u8]) -> Result<(), ConfigFileError>
ConfigPath::new(path: &str) -> Result<ConfigPath, ConfigFileError>
```

### NBT keys verified in Horizon 26.3 for furnaces

`horizon-client/src/save/block_entity_encode.rs` encodes `BlockEntity::Furnace(f)` as:

| NBT key | Tag | Meaning |
| --- | --- | --- |
| `Items` | List&lt;Compound&gt; | 3 furnace slots (`Slot` 0 input, 1 fuel, 2 output), standard item compounds |
| `lit_time_remaining` | Int | burn ticks left |
| `lit_total_time` | Int | full burn duration of current fuel |
| `cooking_time_spent` | Int | cook progress |
| `cooking_total_time` | Int | cook duration (200 default, 100 blast/smoker) |
| `speed_multiplier` | Float | recipe speed multiplier |
| `RecipesUsed` | Compound | recipe id → count, experience owed |
| `CustomName` | String/Text component | display name if renamed |

`horizon-client/src/save.rs` loads exactly the same fields (`lit_time_remaining`, `lit_total_time`, `cooking_time_spent`, `cooking_total_time`, `speed_multiplier`, `RecipesUsed`). The blockstate property `lit=true/false` is copied through `block_state_nbt` / `block_state_from_nbt`; `replace_data` reloads the timers/items after the lit state is placed.

### `/summon` path used for entity paste

Verified in `horizon-client/src/game/modding/native_entities.rs::summon` and `game/administration/commands/data.rs::place_summoned`:

1. Rejects exhausted entity ids, non-finite/outside `/summon` bounds, unloaded chunks, non-simulated dimensions.
2. Inserts root `id = kind`.
3. Strips `horizon:finalize` recursively (`strip_finalize_tree`).
4. Calls `place_summoned(pos)` on root and every compound in `Passengers` (overwrites `Pos`, fills `Fire` / `Rotation` defaults if absent).
5. Loads through `spawn_entity_from_nbt` (`EntityType.loadEntityRecursive` path), which refuses a tree containing a live UUID — hence fresh UUIDs are mandatory and are generated per paste.
6. Returns the new root entity id, or `None`.

### Item model switching path

- Item definition: `assets/copy_paste_repeat/items/copy_paste_wand.json`
  - root key `"model"` (matches Horizon's 26.3 template item definition)
  - `type: "minecraft:select"`, `property: "minecraft:custom_model_data"` (no `index` → default 0)
  - `cases[].when` is a JSON string; `SwitchCase::decode` uses `compactListCodec` and `SelectProperty::CustomModelData(0)` compares against `strings[0]` of the component.
- Models: `assets/copy_paste_repeat/models/item/wand_copy.json` etc., `parent: minecraft:item/generated`, `layer0: copy_paste_repeat:item/wand_*`.
- Textures: 16×16 RGBA PNGs generated by `tools/generate_icons.py`; `icon.png` is a 64×64 nearest-neighbour upscale of the copy clipboard.

---

## 4. Deviations / caveats (honest, not silent stubs)

1. **Config file name/format:** `config/copy_paste_repeat.toml` (TOML-shaped key/value text) instead of `config/copy_paste_repeat.json`, because Horizon's checked config-file service and config hooks are text-file based (`ConfigFiles::write`, `Config::new`). All ten requested keys exist with the requested defaults; camelCase is canonical and snake_case is also accepted.
2. **Wasm/runtime:** `cargo horizon-mod build --wasm` compiles and packs the `.hmod`; this Kaggle box has no Horizon launcher/instance installed, so the runtime checklist in `README.md` must be executed in-game. The SDK does not ship a fake-host harness for this mod's server hooks (not added to Cargo to keep the wasm package dependency-free).
3. **Entity kinds:** `ServerHost::summon` returns `None` for entity kinds Horizon 26.3 cannot load (it returns a friendly action-bar error, never crashes). All vanilla mobs, armor stands, item frames, boats, minecarts, crystals, etc. that `/summon` accepts take the same path.
4. **`replace_data`:** returns `Ok(false)` for unsupported data or no change; an `Err` surfaces a friendly message and never unpacks the tick loop. The mod calls it after `set_block` creates the target block entity. Block entity data from `saveWithoutMetadata` has no `x/y/z/id`; `replace_data` retains the new position identity and ignores those keys, so no coordinate rewrite is required.
5. **Bosses:** default refused (`allowBosses=false`). If enabled, the dragon's `DragonPhase` is reset to `0`; Wither has no special phase.
6. **`consumeItemsInSurvival`:** default `false` (infinite Wisp-style Repeat). When set `true`, each successful copy or paste in Survival consumes 1 `minecraft:iron_ingot` from the player's inventory (documented interpretation; not explicitly specified in the prompt).
7. **Both-sided hooks run on the client too (`use_item_on_block` / `entity_interact` / `right_click_item`):** the client branch always consumes with `InteractionResult::Consume` without mutating anything; the server branch is authoritative. No client prediction desync is expected because the wand never invokes vanilla block/entity/item use.
8. **`right_click_item` air-clear:** Shift+Right-Click air in Paste mode clears to Copy mode; non-sneaking air clicks only show a hint. `entity_interact` consumes non-sneaking right-clicks on entities with the wand with a hint (so the wand does not open trades/mounts even when empty).

---

## 5. Build/test commands

```sh
cargo test
cargo clippy --all-targets -- -D warnings
cargo horizon-mod build --wasm
cargo horizon-mod check target/horizon-mod/copy_paste_repeat.hmod
```

Verified locally against SDK `c666da0` on 2027-01-01:
- `cargo test`: **19 passed, 0 failed**.
- `cargo clippy --all-targets -- -D warnings`: **exit 0**, no warnings.
- `cargo horizon-mod build --wasm`: built `target/horizon-mod/copy_paste_repeat.hmod` (mod.wasm 16,987,112 bytes; Rust 1.99.1).
- `cargo horizon-mod check target/horizon-mod/copy_paste_repeat.hmod`: **exit 0**, `copy_paste_repeat 1.0.0 (mod, API 0.2, both)`, **3,875,804 bytes**, SHA-256 `310f3b9757d7145951e4aa280bba94b92d10c7c95237cc778c46c4c452a836c5`, no warnings; sandboxed WASM, unsigned.
- Artifact copy backed up on branch `horizon` at `dist/copy_paste_repeat.hmod` (same size/SHA-256).
