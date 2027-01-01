//! Copy&Paste&Repeat for Horizon 26.3 (Minecraft 26.3, Rust mod API 0.2).
//!
//! A sandboxed WebAssembly `.hmod` that adds `copy_paste_repeat:copy_paste_wand`. The wand stores
//! a clipboard inside `minecraft:custom_data.cpr`, switches its icon through
//! `minecraft:custom_model_data.strings[0]`, and copies/pastes full block states, block-entity
//! data (furnaces, containers, spawners, …) and entities with recursive passengers.
//!
//! Side: both. All world mutations are server-only; the client branch of the two-sided hooks
//! merely consumes the click so no vanilla GUI prediction or off-hand fallback runs.

#![allow(clippy::too_many_arguments)]

mod config;
mod model;

use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};

use mod_api::{
    self, BlockUpdateFlags, ChoiceArgument, ClientHost, Command, CommandArgumentValue,
    CommandSource, Compound, ConfigKind, EntityInteractEvent, Flow, GameMode, Hand,
    HostBlockStates, HostSide, HostTransaction, Hooks, InteractionResult, ItemKey, ItemPart,
    ItemPlace, ItemStack, LevelRef, ParticleKey, ParticleOptions, PlayerRef, Registrar,
    RegistrationContext, RightClickItemEvent, RunModCommandEvent, ServerHost, ServerTickEvent,
    ServerTickPhase, SoundSource, Tag, Text, TooltipEvent, UseItemOnBlockEvent, UsePhase,
};

use crate::config::{
    CONFIG_FILE, DEFAULT_CONFIG_TOML, MOD_ID, Config,
};
use crate::model::{
    BlockPayload, COMPONENT_CUSTOM_DATA, COMPONENT_CUSTOM_MODEL_DATA, CPR_ROOT_KEY,
    EntityPayload, IRON_INGOT_ID, WAND_ITEM_ID, WandData, WandMode, block_center, cget, cset,
    companion_target, entity_spawn_base, face_target, find_spawn_y, fresh_uuid_ints,
    is_boss, is_container_block_entity, is_spawner, overlaps_player_cell,
    plan_block_placement, prepare_entity_for_spawn, pretty_name, sanitize_block_entity,
    sanitize_entity_for_clipboard, state_block_id, summarize_block, summarize_entity,
};

// ---------------------------------------------------------------------------
// Colors (ABGR packed, as tooltip lines take them)
// ---------------------------------------------------------------------------

const fn abgr(r: u8, g: u8, b: u8) -> u32 {
    0xFF00_0000 | ((b as u32) << 16) | ((g as u32) << 8) | r as u32
}

const COLOR_AQUA: u32 = abgr(85, 255, 255);
const COLOR_GREEN: u32 = abgr(85, 255, 140);
const COLOR_AMBER: u32 = abgr(255, 190, 60);
const COLOR_WHITE: u32 = abgr(255, 255, 255);
const COLOR_GRAY: u32 = abgr(170, 170, 170);

// ---------------------------------------------------------------------------
// Saved sound and particle keys
// ---------------------------------------------------------------------------

#[derive(Clone, Copy)]
struct ParticleKeys {
    copy: ParticleKey,
    paste: ParticleKey,
    clear: ParticleKey,
}

#[derive(Clone, Copy)]
enum ParticleKind {
    Copy,
    Paste,
    Clear,
}

// ---------------------------------------------------------------------------
// The mod
// ---------------------------------------------------------------------------

#[derive(Default)]
struct CopyPasteRepeat {
    item: OnceLock<ItemKey>,
    iron: OnceLock<ItemKey>,
    particles: OnceLock<ParticleKeys>,
    config: Mutex<Config>,
    cooldowns: Mutex<HashMap<u128, u32>>,
}

impl CopyPasteRepeat {
    fn config_snapshot(&self) -> Config {
        self.config
            .lock()
            .map(|guard| guard.clone())
            .unwrap_or_default()
    }

    fn is_wand(&self, stack: Option<&ItemStack>) -> bool {
        self.item
            .get()
            .zip(stack)
            .is_some_and(|(item, stack)| stack.item() == *item)
    }

    fn on_cooldown(&self, player: u128) -> bool {
        self.cooldowns
            .lock()
            .map(|map| map.get(&player).is_some_and(|ticks| *ticks > 0))
            .unwrap_or(false)
    }

    fn start_cooldown(&self, player: u128, ticks: u32) {
        if ticks == 0 {
            return;
        }
        if let Ok(mut map) = self.cooldowns.lock() {
            map.insert(player, ticks);
        }
    }

    fn tick_cooldowns(&self) {
        if let Ok(mut map) = self.cooldowns.lock() {
            map.retain(|_, ticks| {
                *ticks = ticks.saturating_sub(1);
                *ticks > 0
            });
        }
    }

    fn action_bar(&self, host: &mut dyn ServerHost, player: PlayerRef, line: impl Into<String>) {
        let _ = player.action_bar(host, Text::literal(line.into()));
    }

    fn sound_at(
        &self,
        host: &mut dyn ServerHost,
        level: LevelRef,
        at: [f64; 3],
        sound: &str,
        source: SoundSource,
        pitch: f32,
    ) {
        let _ = level.play_sound(host, sound, at, source, 1.0, pitch);
    }

    fn particle_at(
        &self,
        host: &mut dyn ServerHost,
        level: LevelRef,
        kind: ParticleKind,
        at: [f64; 3],
    ) {
        let Some(keys) = self.particles.get() else {
            return;
        };
        let key = match kind {
            ParticleKind::Copy => keys.copy,
            ParticleKind::Paste => keys.paste,
            ParticleKind::Clear => keys.clear,
        };
        let options = ParticleOptions::simple(key);
        let _ = level.send_particles(
            host,
            &options,
            None,
            at,
            [0.35, 0.35, 0.35],
            0.02,
            12,
        );
    }

    // -- wand stack helpers -------------------------------------------------

    fn fresh_wand_stack(&self) -> Option<ItemStack> {
        let item = *self.item.get()?;
        let mut stack = ItemStack::of(item);
        let mut data = WandData::empty_copy();
        apply_wand_components(&mut stack, &mut data);
        Some(stack)
    }

    fn write_wand_data(
        &self,
        host: &mut dyn ServerHost,
        player: PlayerRef,
        hand: Hand,
        template: &ItemStack,
        data: &mut WandData,
    ) -> bool {
        let mut stack = template.clone();
        apply_wand_components(&mut stack, data);
        write_held_stack(host, player, hand, stack)
    }

    // -- optional survival cost --------------------------------------------

    fn can_pay_survival(
        &self,
        host: &mut dyn ServerHost,
        player: PlayerRef,
        cfg: &Config,
    ) -> bool {
        if !cfg.consume_items_in_survival || player.game_mode(host) != Some(GameMode::Survival) {
            return true;
        }
        let Some(iron) = self.iron.get().copied() else {
            return false;
        };
        player
            .inventory_slots(host)
            .is_some_and(|slots| slots.iter().any(|(_, stack)| stack.item() == iron))
    }

    fn charge_survival(&self, host: &mut dyn ServerHost, player: PlayerRef, cfg: &Config) {
        if !cfg.consume_items_in_survival || player.game_mode(host) != Some(GameMode::Survival) {
            return;
        }
        let Some(iron) = self.iron.get().copied() else {
            return;
        };
        let Some(slots) = player.inventory_slots(host) else {
            return;
        };
        for (slot, stack) in slots {
            if stack.item() != iron {
                continue;
            }
            if stack.count() > 1 {
                let mut remaining = stack.clone();
                if remaining.set_count(stack.count() - 1).is_ok() {
                    let _ = player.set_inventory_slot(host, slot, Some(remaining));
                }
            } else {
                let _ = player.set_inventory_slot(host, slot, None);
            }
            break;
        }
    }

    fn survival_cost_message(&self, host: &mut dyn ServerHost, player: PlayerRef) {
        self.action_bar(
            host,
            player,
            "Copy&Paste&Repeat needs 1 Iron Ingot in your inventory (consumeItemsInSurvival=true).",
        );
    }

    // -- block copy ---------------------------------------------------------

    fn copy_block(
        &self,
        host: &mut dyn ServerHost,
        player: PlayerRef,
        level: LevelRef,
        pos: [i32; 3],
        hand: Hand,
        template: &ItemStack,
        cfg: &Config,
    ) -> InteractionResult {
        let Some(state) = level.block_state(host, pos) else {
            self.action_bar(host, player, "That block is not loaded.");
            return InteractionResult::Consume;
        };
        let block_id = state.block().id(host);

        if block_id == "minecraft:bedrock" && !cfg.allow_bedrock {
            self.action_bar(host, player, "Copying bedrock is disabled (allowBedrock=false).");
            return InteractionResult::Consume;
        }

        let (has_block_entity, be_type) = {
            let metadata = host.block_states();
            (
                metadata.has_block_entity(state) == Some(true),
                metadata.block_entity_type(state),
            )
        };
        let be_type_ref = be_type.as_deref();
        if is_spawner(&block_id, be_type_ref) && !cfg.allow_spawners {
            self.action_bar(host, player, "Copying spawners is disabled (allowSpawners=false).");
            return InteractionResult::Consume;
        }
        let container_be = be_type_ref.is_some_and(is_container_block_entity);
        if container_be && !cfg.allow_containers {
            self.action_bar(host, player, "Copying containers is disabled (allowContainers=false).");
            return InteractionResult::Consume;
        }

        // Full BlockEntity payload: saveWithoutMetadata carries Items, furnace timers,
        // RecipesUsed, SpawnData/SpawnPotentials, sign text, banner patterns, etc.
        let block_entity = if has_block_entity {
            let Some(entity) = host.block_entity(level, pos) else {
                self.action_bar(host, player, "Couldn't find that block's block entity.");
                return InteractionResult::Consume;
            };
            let Some(raw) = entity.data(host) else {
                self.action_bar(host, player, "Couldn't read that block's block-entity data.");
                return InteractionResult::Consume;
            };
            Some(sanitize_block_entity(&block_id, &raw))
        } else {
            None
        };

        let Some(state_nbt) = host.block_state_nbt(state) else {
            self.action_bar(host, player, "This block state cannot be serialized.");
            return InteractionResult::Consume;
        };
        let yaw = if cfg.preserve_facing {
            None
        } else {
            player.entity().rotation(host).map(|rotation| rotation[0])
        };
        let Some(plan) = plan_block_placement(&state_nbt, yaw) else {
            self.action_bar(host, player, "This block state cannot be copied.");
            return InteractionResult::Consume;
        };
        let summary = summarize_block(&block_id, &plan.base, block_entity.as_ref());
        let payload = BlockPayload {
            state: plan.base,
            companion_offset: plan.companion_offset,
            companion_state: plan.companion.as_ref().map(|(_, state)| state.clone()),
            block_entity,
            display_name: pretty_name(&block_id),
            summary: summary.clone(),
        };
        let mut data = WandData {
            mode: WandMode::PasteBlock,
            block: Some(payload),
            entity: None,
            payload_bytes: 0,
        };
        let bytes = data.compute_payload_bytes();
        if bytes > cfg.max_payload_bytes {
            self.action_bar(
                host,
                player,
                format!(
                    "Block payload is {bytes} bytes, over maxPayloadBytes={} — nothing was copied.",
                    cfg.max_payload_bytes
                ),
            );
            return InteractionResult::Consume;
        }
        if !self.can_pay_survival(host, player, cfg) {
            self.survival_cost_message(host, player);
            return InteractionResult::Consume;
        }
        if !self.write_wand_data(host, player, hand, template, &mut data) {
            self.action_bar(host, player, "Couldn't update the wand — try again.");
            return InteractionResult::Consume;
        }
        self.charge_survival(host, player, cfg);
        self.start_cooldown(player.uuid(), cfg.cooldown_ticks);
        self.action_bar(
            host,
            player,
            format!("Copied {summary}. Right-Click a block face to paste."),
        );
        let center = block_center(pos);
        self.sound_at(
            host,
            level,
            center,
            "minecraft:entity.experience_orb.pickup",
            SoundSource::Players,
            1.35,
        );
        self.particle_at(host, level, ParticleKind::Copy, center);
        InteractionResult::SuccessServer
    }

    // -- block paste --------------------------------------------------------

    fn paste_block(
        &self,
        host: &mut dyn ServerHost,
        player: PlayerRef,
        level: LevelRef,
        target: [i32; 3],
        hand: Hand,
        template: &ItemStack,
        block: &BlockPayload,
        cfg: &Config,
    ) -> InteractionResult {
        // Re-evaluate the plan at paste time so preserveFacing=false can rotate toward this
        // player's current look direction, and so beds/doors always derive matching halves.
        let yaw = if cfg.preserve_facing {
            None
        } else {
            player.entity().rotation(host).map(|rotation| rotation[0])
        };
        let Some(plan) = plan_block_placement(&block.state, yaw) else {
            self.action_bar(host, player, "The stored block state is invalid.");
            return InteractionResult::Consume;
        };
        let block_id = state_block_id(&plan.base).unwrap_or_else(|| "minecraft:air".into());
        if block_id == "minecraft:bedrock" && !cfg.allow_bedrock {
            self.action_bar(host, player, "Pasting bedrock is disabled (allowBedrock=false).");
            return InteractionResult::Consume;
        }
        let container_be = is_container_block_entity(&block_id);
        if block.block_entity.is_some() && !cfg.allow_containers && container_be {
            self.action_bar(host, player, "Pasting containers is disabled (allowContainers=false).");
            return InteractionResult::Consume;
        }
        if is_spawner(&block_id, None) && !cfg.allow_spawners {
            self.action_bar(host, player, "Pasting spawners is disabled (allowSpawners=false).");
            return InteractionResult::Consume;
        }
        let Some(base_state) = host.block_state_from_nbt(&plan.base) else {
            self.action_bar(host, player, "The stored block state is not valid in this game build.");
            return InteractionResult::Consume;
        };

        let Some(base_prev) = level.block_state(host, target) else {
            self.action_bar(host, player, "Target chunk is not loaded.");
            return InteractionResult::Consume;
        };
        if level.in_world_bounds(host, target) != Some(true) || !level.is_loaded(host, target) {
            self.action_bar(host, player, "Target is outside the world build bounds.");
            return InteractionResult::Consume;
        }
        let replaceable = |state| host.block_states().replaceable(state) == Some(true);
        if !replaceable(base_prev) {
            self.action_bar(host, player, "Target position is blocked — paste into air or a replaceable block.");
            return InteractionResult::Consume;
        }
        let player_pos = player.entity().position(host).unwrap_or([0.0, -1000.0, 0.0]);
        if overlaps_player_cell(player_pos, target) {
            self.action_bar(host, player, "You're standing in the way — step back before pasting.");
            return InteractionResult::Consume;
        }

        let companion = if let (Some(offset), Some(companion_nbt)) =
            (plan.companion_offset, plan.companion.as_ref().map(|(_, state)| state))
        {
            let Some(companion_pos) = companion_target(target, Some(offset)) else {
                self.action_bar(host, player, "Companion block position overflowed.");
                return InteractionResult::Consume;
            };
            let Some(companion_state) = host.block_state_from_nbt(companion_nbt) else {
                self.action_bar(host, player, "The stored companion block state is invalid.");
                return InteractionResult::Consume;
            };
            let Some(companion_prev) = level.block_state(host, companion_pos) else {
                self.action_bar(host, player, "Companion target chunk is not loaded.");
                return InteractionResult::Consume;
            };
            if level.in_world_bounds(host, companion_pos) != Some(true)
                || !level.is_loaded(host, companion_pos)
            {
                self.action_bar(host, player, "There is no room for the companion half.");
                return InteractionResult::Consume;
            }
            if !replaceable(companion_prev) || overlaps_player_cell(player_pos, companion_pos) {
                self.action_bar(host, player, "There is no room for the companion half.");
                return InteractionResult::Consume;
            }
            Some((companion_pos, companion_state, companion_prev))
        } else {
            None
        };

        if !self.can_pay_survival(host, player, cfg) {
            self.survival_cost_message(host, player);
            return InteractionResult::Consume;
        }

        let flags = BlockUpdateFlags::NEIGHBORS | BlockUpdateFlags::CLIENTS;
        match level.set_block(host, target, base_state, flags) {
            Ok(true) => {}
            _ => {
                self.action_bar(host, player, "Couldn't place the block here.");
                return InteractionResult::Consume;
            }
        }
        if let Some((companion_pos, companion_state, companion_prev)) = companion
            && !matches!(
                level.set_block(host, companion_pos, companion_state, flags),
                Ok(true)
            )
        {
            // Roll the base block back so a door/bed never remains as a dangling half.
            let _ = level.set_block(host, target, base_prev, flags);
            let _ = companion_prev;
            self.action_bar(
                host,
                player,
                "Couldn't place the companion half — nothing was pasted.",
            );
            return InteractionResult::Consume;
        }

        // Re-apply full BlockEntity data onto the freshly placed block entity. `replace_data`
        // retains the new position identity and loads the whole compound, including all furnace
        // timers/items/RecipesUsed, chest inventories, spawner SpawnData/SpawnPotentials, etc.
        if let Some(be_data) = &block.block_entity {
            match host.block_entity(level, target) {
                Some(entity) => match entity.replace_data(host, be_data.clone()) {
                    Ok(_) => {}
                    Err(_) => {
                        self.action_bar(
                            host,
                            player,
                            "Block was placed, but its block-entity data was refused by the game.",
                        );
                    }
                },
                None => {
                    self.action_bar(
                        host,
                        player,
                        "Block was placed, but no block entity exists at the target to receive its data.",
                    );
                }
            }
        }

        self.charge_survival(host, player, cfg);
        self.start_cooldown(player.uuid(), cfg.cooldown_ticks);
        self.action_bar(host, player, format!("Pasted {}.", block.summary));
        let center = block_center(target);
        self.sound_at(
            host,
            level,
            center,
            "minecraft:block.stone.place",
            SoundSource::Blocks,
            1.15,
        );
        self.particle_at(host, level, ParticleKind::Paste, center);
        // The wand is intentionally NOT cleared or consumed: Copy, Paste, Repeat.
        let _ = (hand, template);
        InteractionResult::SuccessServer
    }

    // -- entity copy --------------------------------------------------------

    fn copy_entity(
        &self,
        host: &mut dyn ServerHost,
        player: PlayerRef,
        entity_id: i32,
        event_kind: &str,
        hand: Hand,
        template: &ItemStack,
        cfg: &Config,
    ) -> InteractionResult {
        let mut kind = event_kind.to_owned();
        if kind == "minecraft:player" {
            self.action_bar(host, player, "Can't copy players.");
            return InteractionResult::Consume;
        }
        if !cfg.allow_entities {
            self.action_bar(host, player, "Copying entities is disabled (allowEntities=false).");
            return InteractionResult::Consume;
        }
        let Ok(network_id) = u32::try_from(entity_id) else {
            self.action_bar(host, player, "That entity is no longer available.");
            return InteractionResult::Consume;
        };
        let Some(entity) = host.entity(network_id) else {
            self.action_bar(host, player, "That entity is no longer available.");
            return InteractionResult::Consume;
        };
        if let Some(kind_key) = entity.kind(host) {
            kind = kind_key.id(host);
        }
        if kind == "minecraft:player" {
            self.action_bar(host, player, "Can't copy players.");
            return InteractionResult::Consume;
        }
        if is_boss(&kind) && !cfg.allow_bosses {
            self.action_bar(host, player, "Bosses are disabled (allowBosses=false).");
            return InteractionResult::Consume;
        }
        let Some(raw_nbt) = entity.nbt(host) else {
            self.action_bar(host, player, "Couldn't read that entity's saved data.");
            return InteractionResult::Consume;
        };
        // Sanitise once for storage (removes stale refs and UUIDs); each paste adds fresh UUIDs.
        let clean = sanitize_entity_for_clipboard(&raw_nbt, &kind);
        let (width, height) = host
            .entity_type_dimensions(&kind)
            .map(|dimensions| (dimensions.width, dimensions.height))
            .unwrap_or((0.6, 1.8));
        let name = entity
            .name(host)
            .filter(|name| !name.trim().is_empty())
            .unwrap_or_else(|| pretty_name(&kind));
        let summary = summarize_entity(&kind, &name, &clean);
        let payload = EntityPayload {
            kind: kind.clone(),
            nbt: clean,
            display_name: name,
            width,
            height,
            summary: summary.clone(),
        };
        let mut data = WandData {
            mode: WandMode::PasteEntity,
            block: None,
            entity: Some(payload),
            payload_bytes: 0,
        };
        let bytes = data.compute_payload_bytes();
        if bytes > cfg.max_payload_bytes {
            self.action_bar(
                host,
                player,
                format!(
                    "Entity payload is {bytes} bytes, over maxPayloadBytes={} — nothing was copied.",
                    cfg.max_payload_bytes
                ),
            );
            return InteractionResult::Consume;
        }
        if !self.can_pay_survival(host, player, cfg) {
            self.survival_cost_message(host, player);
            return InteractionResult::Consume;
        }
        if !self.write_wand_data(host, player, hand, template, &mut data) {
            self.action_bar(host, player, "Couldn't update the wand — try again.");
            return InteractionResult::Consume;
        }
        self.charge_survival(host, player, cfg);
        self.start_cooldown(player.uuid(), cfg.cooldown_ticks);
        self.action_bar(
            host,
            player,
            format!("Copied {summary}. Right-Click a block face to paste."),
        );
        if let Some(level) = player.level(host) {
            let at = entity.position(host).unwrap_or([0.0, 64.0, 0.0]);
            self.sound_at(
                host,
                level,
                at,
                "minecraft:entity.experience_orb.pickup",
                SoundSource::Neutral,
                1.45,
            );
            self.particle_at(host, level, ParticleKind::Copy, at);
        }
        InteractionResult::SuccessServer
    }

    // -- entity paste -------------------------------------------------------

    fn paste_entity(
        &self,
        host: &mut dyn ServerHost,
        player: PlayerRef,
        level: LevelRef,
        target: [i32; 3],
        entity: &EntityPayload,
        cfg: &Config,
    ) -> InteractionResult {
        if !cfg.allow_entities {
            self.action_bar(host, player, "Pasting entities is disabled (allowEntities=false).");
            return InteractionResult::Consume;
        }
        if entity.kind == "minecraft:player" {
            self.action_bar(host, player, "Can't paste players.");
            return InteractionResult::Consume;
        }
        if is_boss(&entity.kind) && !cfg.allow_bosses {
            self.action_bar(host, player, "Bosses are disabled (allowBosses=false).");
            return InteractionResult::Consume;
        }
        let Some(current) = level.block_state(host, target) else {
            self.action_bar(host, player, "Target chunk is not loaded.");
            return InteractionResult::Consume;
        };
        if level.in_world_bounds(host, target) != Some(true) || !level.is_loaded(host, target) {
            self.action_bar(host, player, "Target is outside the world build bounds.");
            return InteractionResult::Consume;
        }
        if host.block_states().replaceable(current) != Some(true) {
            self.action_bar(host, player, "Target position is blocked — paste into an open block space.");
            return InteractionResult::Consume;
        }

        // Per-chunk entity cap before spawning (protects against accidental mob-spam crashes).
        let chunk_x = target[0].div_euclid(16);
        let chunk_z = target[2].div_euclid(16);
        let (min_y, max_y) = level.height(host).unwrap_or((-64, 320));
        let entities_in_chunk = level
            .entities_in(
                host,
                [
                    f64::from(chunk_x * 16),
                    f64::from(min_y) - 1.0,
                    f64::from(chunk_z * 16),
                ],
                [
                    f64::from((chunk_x + 1) * 16),
                    f64::from(max_y) + 1.0,
                    f64::from((chunk_z + 1) * 16),
                ],
            )
            .map(|list| list.len())
            .unwrap_or(0);
        if entities_in_chunk >= cfg.max_entities_per_chunk {
            self.action_bar(
                host,
                player,
                format!(
                    "This chunk already has {entities_in_chunk} entities (maxEntitiesPerChunk={}).",
                    cfg.max_entities_per_chunk
                ),
            );
            return InteractionResult::Consume;
        }

        let base = entity_spawn_base(target);
        let Some(spawn_pos) = find_spawn_y(base, entity.width, entity.height, 16, |aabb| {
            // Treat an unavailable collision query as blocked so we never spawn inside a wall.
            level.has_collisions(host, aabb) != Some(false)
        }) else {
            self.action_bar(host, player, "No room to paste that entity here — try a more open spot.");
            return InteractionResult::Consume;
        };

        if !self.can_pay_survival(host, player, cfg) {
            self.survival_cost_message(host, player);
            return InteractionResult::Consume;
        }

        // Fresh UUIDs for root and every passenger on EVERY paste. The stored payload remains
        // untouched, so repeated pastes produce independent clones. Mixing world state, the
        // player UUID and an atomic counter keeps values distinct across sessions and players.
        let world_seed = level.random(host).map(|random| random.state()).unwrap_or(0)
            ^ (level.game_time(host).unwrap_or(0) as u64).rotate_left(17)
            ^ (player.uuid() as u64).rotate_left(31)
            ^ ((player.uuid() >> 64) as u64).rotate_left(47);
        let mut uuid_gen = || fresh_uuid_ints(world_seed);
        let spawn_nbt = prepare_entity_for_spawn(&entity.nbt, &entity.kind, &mut uuid_gen);
        let dimension = host.dimension();
        let Some(spawned_id) = host.summon(dimension, &entity.kind, spawn_pos, spawn_nbt) else {
            self.action_bar(
                host,
                player,
                format!(
                    "Horizon could not spawn {} here (unsupported entity or blocked spawn).",
                    entity.kind
                ),
            );
            return InteractionResult::Consume;
        };
        let _ = spawned_id;

        self.charge_survival(host, player, cfg);
        self.start_cooldown(player.uuid(), cfg.cooldown_ticks);
        self.action_bar(host, player, format!("Pasted {}.", entity.summary));
        let at = [
            spawn_pos[0],
            spawn_pos[1] + f64::from(entity.height.max(0.5)) * 0.5,
            spawn_pos[2],
        ];
        self.sound_at(
            host,
            level,
            at,
            "minecraft:entity.item.pickup",
            SoundSource::Neutral,
            1.1,
        );
        self.particle_at(host, level, ParticleKind::Paste, at);
        InteractionResult::SuccessServer
    }

    // -- air click / clear --------------------------------------------------

    fn handle_air_click(
        &self,
        host: &mut dyn ServerHost,
        player: PlayerRef,
        hand: Hand,
        stack: &ItemStack,
        cfg: &Config,
    ) -> InteractionResult {
        if self.on_cooldown(player.uuid()) {
            return InteractionResult::Consume;
        }
        let data = read_wand_data(stack);
        let sneaking = player.is_secondary_use_active(host) == Some(true);
        if !sneaking {
            if data.mode == WandMode::Copy {
                self.action_bar(
                    host,
                    player,
                    "Clipboard is empty — Shift+Right-Click a block or entity to copy.",
                );
            } else {
                self.action_bar(host, player, "Right-Click a block face to paste your clipboard.");
            }
            return InteractionResult::Consume;
        }
        if data.mode == WandMode::Copy || data.is_empty_clipboard() {
            self.action_bar(host, player, "Clipboard is already empty (Copy mode).");
            return InteractionResult::Consume;
        }
        let mut cleared = WandData::empty_copy();
        if !self.write_wand_data(host, player, hand, stack, &mut cleared) {
            self.action_bar(host, player, "Couldn't clear the wand — try again.");
            return InteractionResult::Consume;
        }
        self.start_cooldown(player.uuid(), cfg.cooldown_ticks);
        self.action_bar(host, player, "Wand cleared — Copy Mode.");
        if let Some(level) = player.level(host) {
            let at = player.entity().position(host).unwrap_or([0.0, 64.0, 0.0]);
            self.sound_at(
                host,
                level,
                at,
                "minecraft:entity.generic.extinguish_fire",
                SoundSource::Players,
                1.5,
            );
            self.particle_at(host, level, ParticleKind::Clear, at);
        }
        InteractionResult::SuccessServer
    }

    // -- command helpers ----------------------------------------------------

    fn find_wand_stack(&self, host: &mut dyn ServerHost, player: PlayerRef) -> Option<ItemStack> {
        for hand in [Hand::Main, Hand::Off] {
            let place = ItemPlace::PlayerHand {
                player: player.uuid(),
                hand,
            };
            if let Some(stack) = place.stack(host)
                && self.is_wand(Some(&stack))
            {
                return Some(stack);
            }
        }
        player
            .inventory_slots(host)
            .and_then(|slots| slots.into_iter().find_map(|(_, stack)| self.is_wand(Some(&stack)).then_some(stack)))
    }

    fn clear_wand_in_inventory(
        &self,
        host: &mut dyn ServerHost,
        player: PlayerRef,
    ) -> Result<String, String> {
        for hand in [Hand::Main, Hand::Off] {
            let place = ItemPlace::PlayerHand {
                player: player.uuid(),
                hand,
            };
            if let Some(stack) = place.stack(host)
                && self.is_wand(Some(&stack))
            {
                let mut cleared = WandData::empty_copy();
                if self.write_wand_data(host, player, hand, &stack, &mut cleared) {
                    self.start_cooldown(player.uuid(), self.config_snapshot().cooldown_ticks);
                    return Ok("Wand cleared — Copy Mode.".into());
                }
                return Err("Couldn't clear the held wand.".into());
            }
        }
        let Some(slots) = player.inventory_slots(host) else {
            return Err("No Copy & Paste Wand found in your inventory.".into());
        };
        for (slot, stack) in slots {
            if !self.is_wand(Some(&stack)) {
                continue;
            }
            let mut new_stack = stack.clone();
            let mut cleared = WandData::empty_copy();
            apply_wand_components(&mut new_stack, &mut cleared);
            match player.set_inventory_slot(host, slot, Some(new_stack)) {
                Ok(()) => return Ok("Wand cleared — Copy Mode.".into()),
                Err(_) => return Err("Couldn't clear the wand in that inventory slot.".into()),
            }
        }
        Err("No Copy & Paste Wand found in your inventory.".into())
    }

    fn wand_status(&self, host: &mut dyn ServerHost, player: PlayerRef) -> Result<String, String> {
        let Some(stack) = self.find_wand_stack(host, player) else {
            return Err("No Copy & Paste Wand found in your inventory.".into());
        };
        let data = read_wand_data(&stack);
        let stored = match (data.mode, &data.block, &data.entity) {
            (WandMode::PasteBlock, Some(block), _) => format!("block ({})", block.summary),
            (WandMode::PasteEntity, _, Some(entity)) => format!("entity ({})", entity.summary),
            _ => "nothing".into(),
        };
        Ok(format!(
            "Copy&Paste&Repeat: mode={} stored={} payload_bytes={}",
            data.mode.label(),
            stored,
            data.payload_bytes
        ))
    }
}

// ---------------------------------------------------------------------------
// Item component encoding/decoding
// ---------------------------------------------------------------------------

fn apply_wand_components(stack: &mut ItemStack, data: &mut WandData) {
    let cpr = data.encode();
    let custom = Tag::compound([(CPR_ROOT_KEY, Tag::Compound(cpr))]);
    let mut patch = Compound::new();
    cset(&mut patch, COMPONENT_CUSTOM_DATA, custom);
    cset(
        &mut patch,
        COMPONENT_CUSTOM_MODEL_DATA,
        Tag::compound([(
            "strings",
            Tag::List(vec![tag_string(data.mode.model_key())]),
        )]),
    );
    let _ = stack.apply_components(&patch);
}

fn read_wand_data(stack: &ItemStack) -> WandData {
    let Some(components) = stack.components() else {
        return WandData::empty_copy();
    };
    let Some(Tag::Compound(custom)) = cget(components.as_nbt(), COMPONENT_CUSTOM_DATA) else {
        return WandData::empty_copy();
    };
    let Some(Tag::Compound(cpr)) = cget(custom, CPR_ROOT_KEY) else {
        return WandData::empty_copy();
    };
    WandData::from_nbt(cpr)
}

fn write_held_stack(
    host: &mut dyn ServerHost,
    player: PlayerRef,
    hand: Hand,
    new_stack: ItemStack,
) -> bool {
    let place = ItemPlace::PlayerHand {
        player: player.uuid(),
        hand,
    };
    let mut replacement = Some(new_stack);
    host.transaction(|host, tx| {
        let edited = place.edit(host, tx, |stack| {
            if let Some(replacement) = replacement.take() {
                *stack = replacement;
            }
        });
        if edited { Ok(()) } else { Err(()) }
    })
    .is_ok()
}

fn tag_string(value: impl Into<String>) -> Tag {
    Tag::String(value.into().as_str().into())
}

// ---------------------------------------------------------------------------
// Client tooltip ItemPart
// ---------------------------------------------------------------------------

struct CopyWandPart;

#[mod_api::horizon_part]
impl ItemPart for CopyWandPart {
    fn tooltip(&self, _host: &dyn ClientHost, event: &mut TooltipEvent<'_>) {
        let data = read_wand_data(event.stack);
        let mode_color = match data.mode {
            WandMode::Copy => COLOR_AQUA,
            WandMode::PasteBlock => COLOR_GREEN,
            WandMode::PasteEntity => COLOR_AMBER,
        };
        for (index, line) in data.tooltip_lines().into_iter().enumerate() {
            let color = if index == 0 {
                mode_color
            } else if line.starts_with("Stored:") {
                COLOR_WHITE
            } else {
                COLOR_GRAY
            };
            event.lines.push((Text::literal(line), color));
        }
    }
}

// ---------------------------------------------------------------------------
// Hooks
// ---------------------------------------------------------------------------

#[mod_api::horizon_mod]
impl Hooks for CopyPasteRepeat {
    fn register(&self, r: &mut dyn Registrar, _: &RegistrationContext) {
        let item = r.item_key(WAND_ITEM_ID);
        let _ = self.item.set(item);
        let _ = self.iron.set(r.item_key(IRON_INGOT_ID));
        r.item_part(item, CopyWandPart);
        let _ = self.particles.set(ParticleKeys {
            copy: r.particle_key("minecraft:enchanted_hit"),
            paste: r.particle_key("minecraft:happy_villager"),
            clear: r.particle_key("minecraft:cloud"),
        });
        // A choice argument makes /cpr config tab-complete keys while still accepting any word
        // as the value (booleans and integers share the same command usage).
        r.register_command_argument("cpr_key", ChoiceArgument::new(config::CONFIG_KEYS));
    }

    fn register_configs(&self, _: HostSide, event: &mut mod_api::RegisterConfigsEvent<'_>) {
        event.configs.push(
            mod_api::Config::new(MOD_ID, ConfigKind::Common, DEFAULT_CONFIG_TOML).file(CONFIG_FILE),
        );
    }

    fn config_loading(&self, _: HostSide, event: &mut mod_api::ConfigLoadingEvent<'_>) {
        let file = event.config;
        if file.mod_id != MOD_ID || file.file != CONFIG_FILE {
            return;
        }
        let (parsed, _warnings) = Config::from_text(&file.text);
        if let Ok(mut guard) = self.config.lock() {
            *guard = parsed;
        }
    }

    fn config_reloading(&self, _: HostSide, event: &mut mod_api::ConfigReloadingEvent<'_>) {
        let file = event.config;
        if file.mod_id != MOD_ID || file.file != CONFIG_FILE {
            return;
        }
        let (parsed, _warnings) = Config::from_text(&file.text);
        if let Ok(mut guard) = self.config.lock() {
            *guard = parsed;
        }
    }

    fn server_tick(&self, _host: &mut dyn ServerHost, event: &mut ServerTickEvent<'_>) {
        if let ServerTickPhase::ServerTickStart {
            world_running: true,
        } = event.phase
        {
            self.tick_cooldowns();
        }
    }

    fn register_commands(&self, _host: &mut dyn ServerHost, event: &mut mod_api::RegisterCommandsEvent<'_>) {
        event.commands.push(Command::new("cpr give [player:player]"));
        event.commands.push(Command::new("cpr clear"));
        event.commands.push(Command::new("cpr status"));
        event.commands.push(Command::new("cpr mode copy"));
        event.commands.push(Command::op(
            "cpr config <key:cpr_key> <value:word>",
            2,
        ));
    }

    fn run_mod_command(&self, host: &mut dyn ServerHost, event: &mut RunModCommandEvent<'_>) -> Flow {
        let literals: Vec<&str> = event.command.literals.iter().map(String::as_str).collect();
        let source_player = match event.source {
            CommandSource::Player { player, .. } => Some(*player),
            _ => None,
        };
        let fail = |host: &mut dyn ServerHost, message: String| {
            let _ = host.mod_command_fail(Text::literal(message));
            Flow::Cancel
        };
        let feedback = |host: &mut dyn ServerHost, message: String| {
            let _ = host.commands().feedback(Text::literal(message));
            Flow::Cancel
        };

        match literals.as_slice() {
            ["cpr", "give"] => {
                let target = match event.command.argument("player") {
                    Some(CommandArgumentValue::Player(player)) => Some(*player),
                    _ => source_player,
                };
                let Some(target) = target else {
                    return fail(host, "Console usage: /cpr give <player>".into());
                };
                let Some(stack) = self.fresh_wand_stack() else {
                    return fail(host, "Wand item is not available in this world.".into());
                };
                match target.give_stack(host, stack) {
                    Ok(()) => feedback(host, "Gave a Copy & Paste Wand.".into()),
                    Err(error) => fail(host, format!("Couldn't give the wand: {error:?}")),
                }
            }
            ["cpr", "clear"] | ["cpr", "mode", "copy"] => {
                let Some(player) = source_player else {
                    return fail(host, "Only a player can use this command (no held wand on the console).".into());
                };
                match self.clear_wand_in_inventory(host, player) {
                    Ok(message) => feedback(host, message),
                    Err(message) => fail(host, message),
                }
            }
            ["cpr", "status"] => {
                let Some(player) = source_player else {
                    return fail(host, "Only a player can check their held wand.".into());
                };
                match self.wand_status(host, player) {
                    Ok(message) => feedback(host, message),
                    Err(message) => fail(host, message),
                }
            }
            ["cpr", "config"] => {
                let key = match event.command.argument("key") {
                    Some(CommandArgumentValue::String(value)) => value.clone(),
                    Some(CommandArgumentValue::Custom { value, .. }) => value.clone(),
                    _ => return fail(host, "Usage: /cpr config <key> <value>".into()),
                };
                let value = match event.command.argument("value") {
                    Some(CommandArgumentValue::String(value)) => value.clone(),
                    _ => return fail(host, "Usage: /cpr config <key> <value>".into()),
                };
                let mut config = self.config_snapshot();
                if let Err(reason) = config.set(&key, &value) {
                    return fail(host, format!("Config error: {reason}"));
                }
                let path = match mod_api::ConfigPath::new(CONFIG_FILE) {
                    Ok(path) => path,
                    Err(error) => return fail(host, format!("Config path error: {error:?}")),
                };
                let text = config.to_toml();
                if let Err(error) = host.config_files().write(&path, text.as_bytes()) {
                    return fail(host, format!("Couldn't save config: {error:?}"));
                }
                if let Ok(mut guard) = self.config.lock() {
                    *guard = config;
                }
                let display = crate::config::CONFIG_KEYS
                    .iter()
                    .find(|candidate| candidate.eq_ignore_ascii_case(&key))
                    .copied()
                    .unwrap_or(key.as_str());
                feedback(
                    host,
                    format!("Config saved: {display} = {value} ({CONFIG_FILE})."),
                )
            }
            _ => Flow::Continue,
        }
    }

    fn use_item_on_block(&self, host: HostSide, event: &mut UseItemOnBlockEvent<'_>) -> Flow {
        if event.phase != UsePhase::ItemBeforeBlock {
            return Flow::Continue;
        }
        let Some(stack) = event.click.stack else {
            return Flow::Continue;
        };
        if !self.is_wand(Some(stack)) {
            return Flow::Continue;
        }
        match host {
            HostSide::Client(_) => {
                // Consume on the client too: the wand never opens a block GUI, and consuming
                // stops the client's off-hand prediction.
                *event.cancellation_result = InteractionResult::Consume;
                Flow::Cancel
            }
            HostSide::Server(server) => {
                let Some(player) = server.player(event.click.player) else {
                    *event.cancellation_result = InteractionResult::Consume;
                    return Flow::Cancel;
                };
                let hand = event.click.hand;
                let cfg = self.config_snapshot();
                let result = if self.on_cooldown(player.uuid()) {
                    InteractionResult::Consume
                } else {
                    let Some(level) = player.level(server) else {
                        self.action_bar(server, player, "No level is loaded for this player.");
                        *event.cancellation_result = InteractionResult::Consume;
                        return Flow::Cancel;
                    };
                    let sneaking = player.is_secondary_use_active(server) == Some(true);
                    if sneaking {
                        let pos = event.click.pos;
                        self.copy_block(server, player, level, pos, hand, stack, &cfg)
                    } else {
                        let data = read_wand_data(stack);
                        match face_target(event.click.pos, event.click.hit.face) {
                            Some(target) => match (data.mode, &data.block, &data.entity) {
                                (WandMode::PasteBlock, Some(block), _) => self.paste_block(
                                    server, player, level, target, hand, stack, block, &cfg,
                                ),
                                (WandMode::PasteEntity, _, Some(entity)) => {
                                    self.paste_entity(server, player, level, target, entity, &cfg)
                                }
                                _ => {
                                    self.action_bar(
                                        server,
                                        player,
                                        "Clipboard is empty — Shift+Right-Click a block or entity to copy.",
                                    );
                                    InteractionResult::Consume
                                }
                            },
                            None => {
                                self.action_bar(server, player, "Couldn't determine the clicked face.");
                                InteractionResult::Consume
                            }
                        }
                    }
                };
                *event.cancellation_result = result;
                Flow::Cancel
            }
        }
    }

    fn entity_interact(
        &self,
        host: HostSide,
        event: &mut EntityInteractEvent<'_>,
    ) -> Option<InteractionResult> {
        let stack = event.stack?;
        if !self.is_wand(Some(stack)) {
            return None;
        }
        match host {
            HostSide::Client(_) => Some(InteractionResult::Consume),
            HostSide::Server(server) => {
                let Some(player) = server.players().acting_player() else {
                    return Some(InteractionResult::Consume);
                };
                if self.on_cooldown(player.uuid()) {
                    return Some(InteractionResult::Consume);
                }
                let cfg = self.config_snapshot();
                if player.is_secondary_use_active(server) != Some(true) {
                    self.action_bar(
                        server,
                        player,
                        "Shift+Right-Click an entity to copy it, or Right-Click a block face to paste.",
                    );
                    return Some(InteractionResult::Consume);
                }
                Some(self.copy_entity(
                    server,
                    player,
                    event.entity,
                    event.kind,
                    event.hand,
                    stack,
                    &cfg,
                ))
            }
        }
    }

    fn right_click_item(&self, host: HostSide, event: &mut RightClickItemEvent<'_>) -> Flow {
        if !self.is_wand(Some(event.click.stack)) {
            return Flow::Continue;
        }
        match host {
            HostSide::Client(_) => {
                *event.cancellation_result = InteractionResult::Consume;
                Flow::Cancel
            }
            HostSide::Server(server) => {
                let Some(player) = server.player(event.click.player) else {
                    *event.cancellation_result = InteractionResult::Consume;
                    return Flow::Cancel;
                };
                let cfg = self.config_snapshot();
                let result = self.handle_air_click(
                    server,
                    player,
                    event.click.hand,
                    event.click.stack,
                    &cfg,
                );
                *event.cancellation_result = result;
                Flow::Cancel
            }
        }
    }
}


