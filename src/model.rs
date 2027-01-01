//! Pure data model, NBT codec and safety helpers for Copy&Paste&Repeat.
//!
//! Everything in this file is independent of a live game host. The `Hooks` implementation in
//! `lib.rs` reads and writes the world; this module owns the clipboard format, size caps, UUID
//! rewriting, entity sanitising and multi-block placement plans so they can be unit-tested.

use std::sync::OnceLock;
use std::sync::atomic::{AtomicU64, Ordering};

use mod_api::{Compound, Tag};

pub const COMPONENT_CUSTOM_DATA: &str = "minecraft:custom_data";
pub const COMPONENT_CUSTOM_MODEL_DATA: &str = "minecraft:custom_model_data";
pub const CPR_ROOT_KEY: &str = "cpr";
pub const WAND_ITEM_ID: &str = "copy_paste_repeat:copy_paste_wand";
pub const IRON_INGOT_ID: &str = "minecraft:iron_ingot";
pub const VERSION: i32 = 1;
pub const MAX_NBT_DEPTH: usize = 512;

// ---------------------------------------------------------------------------
// Tiny NBT access helpers (Compound is BTreeMap<JavaString, Tag>; JavaString is
// intentionally not named by mods, so lookups compare lossy strings and inserts
// rely on `&str: Into<JavaString>` inference).
// ---------------------------------------------------------------------------

pub fn cget<'a>(compound: &'a Compound, key: &str) -> Option<&'a Tag> {
    compound
        .iter()
        .find_map(|(name, tag)| (name.to_string_lossy() == key).then_some(tag))
}

pub fn cset(compound: &mut Compound, key: &str, value: Tag) {
    compound.insert(key.into(), value);
}

pub fn cremove(compound: &mut Compound, key: &str) -> Option<Tag> {
    compound.remove(&key.into())
}

pub fn get_string(compound: &Compound, key: &str) -> Option<String> {
    match cget(compound, key)? {
        Tag::String(value) => Some(value.to_string_lossy()),
        _ => None,
    }
}

pub fn get_i32(compound: &Compound, key: &str) -> Option<i32> {
    match cget(compound, key)? {
        Tag::Byte(v) => Some(i32::from(*v)),
        Tag::Short(v) => Some(i32::from(*v)),
        Tag::Int(v) => Some(*v),
        Tag::Long(v) => i32::try_from(*v).ok(),
        _ => None,
    }
}

pub fn get_f32(compound: &Compound, key: &str) -> Option<f32> {
    match cget(compound, key)? {
        Tag::Float(bits) => Some(f32::from_bits(*bits)),
        Tag::Double(bits) => Some(f64::from_bits(*bits) as f32),
        Tag::Byte(v) => Some(f32::from(*v)),
        Tag::Short(v) => Some(f32::from(*v)),
        Tag::Int(v) => Some(*v as f32),
        _ => None,
    }
}

pub fn get_compound<'a>(compound: &'a Compound, key: &str) -> Option<&'a Compound> {
    match cget(compound, key)? {
        Tag::Compound(value) => Some(value),
        _ => None,
    }
}

pub fn get_list<'a>(compound: &'a Compound, key: &str) -> Option<&'a [Tag]> {
    match cget(compound, key)? {
        Tag::List(value) => Some(value),
        _ => None,
    }
}

pub fn tag_string(value: impl Into<String>) -> Tag {
    Tag::String(value.into().as_str().into())
}

pub fn int_list3(values: [i32; 3]) -> Tag {
    Tag::List(values.into_iter().map(Tag::Int).collect())
}

pub fn list_int3(compound: &Compound, key: &str) -> Option<[i32; 3]> {
    let list = get_list(compound, key)?;
    if list.len() != 3 {
        return None;
    }
    let mut out = [0; 3];
    for (slot, tag) in out.iter_mut().zip(list.iter()) {
        *slot = match tag {
            Tag::Int(v) => *v,
            Tag::Short(v) => i32::from(*v),
            Tag::Byte(v) => i32::from(*v),
            _ => return None,
        };
    }
    Some(out)
}

fn add_checked(a: [i32; 3], b: [i32; 3]) -> Option<[i32; 3]> {
    Some([
        a[0].checked_add(b[0])?,
        a[1].checked_add(b[1])?,
        a[2].checked_add(b[2])?,
    ])
}

// ---------------------------------------------------------------------------
// Clipboard payload model
// ---------------------------------------------------------------------------

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum WandMode {
    #[default]
    Copy,
    PasteBlock,
    PasteEntity,
}

impl WandMode {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Copy => "copy",
            Self::PasteBlock => "paste_block",
            Self::PasteEntity => "paste_entity",
        }
    }

    pub fn from_str(value: &str) -> Option<Self> {
        match value {
            "copy" => Some(Self::Copy),
            "paste_block" => Some(Self::PasteBlock),
            "paste_entity" => Some(Self::PasteEntity),
            _ => None,
        }
    }

    /// The string stored in `minecraft:custom_model_data.strings[0]`; this is exactly the
    /// value selected by `assets/copy_paste_repeat/items/copy_paste_wand.json`.
    pub fn model_key(self) -> &'static str {
        self.as_str()
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Copy => "COPY",
            Self::PasteBlock => "PASTE BLOCK",
            Self::PasteEntity => "PASTE ENTITY",
        }
    }
}

/// A copied block: exact `{Name, Properties}` state NBT plus optional companion and block entity
/// payload. Block entity data is stored exactly as `BlockEntity.saveWithoutMetadata` returned it
/// (with only positional/identity metadata stripped), so furnace timers, RecipesUsed, spawner
/// data and container inventories survive untouched.
#[derive(Clone, Debug, PartialEq)]
pub struct BlockPayload {
    pub state: Compound,
    pub companion_offset: Option<[i32; 3]>,
    pub companion_state: Option<Compound>,
    pub block_entity: Option<Compound>,
    pub display_name: String,
    pub summary: String,
}

#[derive(Clone, Debug, PartialEq)]
pub struct EntityPayload {
    pub kind: String,
    /// Sanitised entity NBT (without `id` or `UUID`; fresh UUIDs are assigned on every paste).
    pub nbt: Compound,
    pub display_name: String,
    pub width: f32,
    pub height: f32,
    pub summary: String,
}

#[derive(Clone, Debug, PartialEq)]
pub struct WandData {
    pub mode: WandMode,
    pub block: Option<BlockPayload>,
    pub entity: Option<EntityPayload>,
    pub payload_bytes: usize,
}

impl Default for WandData {
    fn default() -> Self {
        Self {
            mode: WandMode::Copy,
            block: None,
            entity: None,
            payload_bytes: 0,
        }
    }
}

impl BlockPayload {
    pub fn to_nbt(&self) -> Compound {
        let mut out = Compound::new();
        cset(&mut out, "state", Tag::Compound(self.state.clone()));
        if let (Some(offset), Some(state)) = (self.companion_offset, &self.companion_state) {
            cset(&mut out, "companion_offset", int_list3(offset));
            cset(&mut out, "companion_state", Tag::Compound(state.clone()));
        }
        if let Some(be) = &self.block_entity {
            cset(&mut out, "block_entity", Tag::Compound(be.clone()));
        }
        cset(&mut out, "display_name", tag_string(&self.display_name));
        cset(&mut out, "summary", tag_string(&self.summary));
        out
    }

    pub fn from_nbt(nbt: &Compound) -> Option<Self> {
        let state = get_compound(nbt, "state")?.clone();
        let companion_offset = list_int3(nbt, "companion_offset");
        let companion_state = get_compound(nbt, "companion_state").cloned();
        let (companion_offset, companion_state) = match (companion_offset, companion_state) {
            (Some(offset), Some(state)) => (Some(offset), Some(state)),
            _ => (None, None),
        };
        Some(Self {
            state,
            companion_offset,
            companion_state,
            block_entity: get_compound(nbt, "block_entity").cloned(),
            display_name: get_string(nbt, "display_name").unwrap_or_else(|| "Block".into()),
            summary: get_string(nbt, "summary").unwrap_or_else(|| "Block".into()),
        })
    }
}

impl EntityPayload {
    pub fn to_nbt(&self) -> Compound {
        let mut out = Compound::new();
        cset(&mut out, "kind", tag_string(&self.kind));
        cset(&mut out, "nbt", Tag::Compound(self.nbt.clone()));
        cset(&mut out, "display_name", tag_string(&self.display_name));
        cset(&mut out, "width", Tag::Float(self.width.max(0.0).to_bits()));
        cset(&mut out, "height", Tag::Float(self.height.max(0.0).to_bits()));
        cset(&mut out, "summary", tag_string(&self.summary));
        out
    }

    pub fn from_nbt(nbt: &Compound) -> Option<Self> {
        Some(Self {
            kind: get_string(nbt, "kind")?,
            nbt: get_compound(nbt, "nbt")?.clone(),
            display_name: get_string(nbt, "display_name").unwrap_or_else(|| "Entity".into()),
            width: get_f32(nbt, "width").unwrap_or(0.6).clamp(0.0, 16.0),
            height: get_f32(nbt, "height").unwrap_or(1.8).clamp(0.0, 16.0),
            summary: get_string(nbt, "summary").unwrap_or_else(|| "Entity".into()),
        })
    }
}

impl WandData {
    pub fn empty_copy() -> Self {
        Self::default()
    }

    fn payload_nbt(&self) -> Compound {
        let mut out = Compound::new();
        cset(&mut out, "version", Tag::Int(VERSION));
        cset(&mut out, "mode", tag_string(self.mode.as_str()));
        if let Some(block) = &self.block {
            cset(&mut out, "block", Tag::Compound(block.to_nbt()));
        }
        if let Some(entity) = &self.entity {
            cset(&mut out, "entity", Tag::Compound(entity.to_nbt()));
        }
        out
    }

    /// Approximate binary NBT size of the clipboard payload (everything except the size field).
    pub fn compute_payload_bytes(&self) -> usize {
        nbt_size(&Tag::Compound(self.payload_nbt())).unwrap_or(usize::MAX)
    }

    /// Serialize for `minecraft:custom_data.cpr` and refresh `payload_bytes`.
    pub fn encode(&mut self) -> Compound {
        self.payload_bytes = self.compute_payload_bytes();
        let mut out = self.payload_nbt();
        let stored = i32::try_from(self.payload_bytes).unwrap_or(i32::MAX);
        cset(&mut out, "payload_bytes", Tag::Int(stored));
        out
    }

    pub fn from_nbt(nbt: &Compound) -> Self {
        let mode = get_string(nbt, "mode")
            .and_then(|m| WandMode::from_str(&m))
            .unwrap_or(WandMode::Copy);
        let block = get_compound(nbt, "block").and_then(BlockPayload::from_nbt);
        let entity = get_compound(nbt, "entity").and_then(EntityPayload::from_nbt);
        let mut data = Self {
            mode,
            block,
            entity,
            payload_bytes: 0,
        };
        // Normalise: a mode must have its matching payload, and the two clipboards are exclusive.
        match data.mode {
            WandMode::PasteBlock if data.block.is_some() => data.entity = None,
            WandMode::PasteEntity if data.entity.is_some() => data.block = None,
            _ => {
                data.mode = WandMode::Copy;
                data.block = None;
                data.entity = None;
            }
        }
        data.payload_bytes = data.compute_payload_bytes();
        data
    }

    pub fn is_empty_clipboard(&self) -> bool {
        self.mode == WandMode::Copy || (self.block.is_none() && self.entity.is_none())
    }

    /// Short tooltip/lore lines describing the clipboard.
    pub fn tooltip_lines(&self) -> Vec<String> {
        let mut lines = vec![format!("Mode: {}", self.mode.label())];
        match (self.mode, &self.block, &self.entity) {
            (WandMode::PasteBlock, Some(block), _) => {
                lines.push(format!("Stored: {}", block.summary));
                lines.push(format!("Payload: {} bytes", self.payload_bytes));
                lines.push("Right-Click a block face to paste".into());
                lines.push("Shift+Right-Click air to clear".into());
            }
            (WandMode::PasteEntity, _, Some(entity)) => {
                lines.push(format!("Stored: {}", entity.summary));
                lines.push(format!("Payload: {} bytes", self.payload_bytes));
                lines.push("Right-Click a block face to paste entity".into());
                lines.push("Shift+Right-Click air to clear".into());
            }
            _ => {
                lines.push("Clipboard is empty".into());
                lines.push("Shift+Right-Click a block or entity to copy".into());
            }
        }
        lines
    }
}

// ---------------------------------------------------------------------------
// Size accounting
// ---------------------------------------------------------------------------

fn value_size(tag: &Tag, depth: usize) -> Option<usize> {
    if depth > MAX_NBT_DEPTH {
        return None;
    }
    let size = match tag {
        Tag::End => 0,
        Tag::Byte(_) => 1,
        Tag::Short(_) => 2,
        Tag::Int(_) => 4,
        Tag::Long(_) => 8,
        Tag::Float(_) => 4,
        Tag::Double(_) => 8,
        Tag::ByteArray(bytes) => 4usize.checked_add(bytes.len())?,
        Tag::String(value) => 2usize.checked_add(value.0.len().checked_mul(2)?)?,
        Tag::List(values) => {
            let mut total = 5usize; // element type + length
            for value in values {
                total = total.checked_add(value_size(value, depth + 1)?)?;
            }
            total
        }
        Tag::Compound(entries) => {
            let mut total = 0usize;
            for (key, value) in entries {
                // type byte + UTF-16 name length + UTF-16 name + payload
                total = total.checked_add(3)?;
                total = total.checked_add(key.0.len().checked_mul(2)?)?;
                total = total.checked_add(value_size(value, depth + 1)?)?;
            }
            total
        }
        Tag::IntArray(values) => 4usize.checked_add(values.len().checked_mul(4)?)?,
        Tag::LongArray(values) => 4usize.checked_add(values.len().checked_mul(8)?)?,
    };
    Some(size)
}

/// Exact binary NBT payload size for the subset this mod writes. `None` for nesting deeper than
/// the game's 512-level bound or arithmetic overflow.
pub fn nbt_size(tag: &Tag) -> Option<usize> {
    let body = value_size(tag, 0)?;
    match tag {
        // Root compound: type byte + empty root name + body.
        Tag::Compound(_) => body.checked_add(3),
        _ => Some(body),
    }
}

// ---------------------------------------------------------------------------
// Human-readable names and summaries
// ---------------------------------------------------------------------------

pub fn pretty_name(id: &str) -> String {
    let path = id.rsplit(':').next().unwrap_or(id);
    let mut out = String::with_capacity(path.len());
    for word in path.split('_').filter(|word| !word.is_empty()) {
        if !out.is_empty() {
            out.push(' ');
        }
        let mut chars = word.chars();
        if let Some(first) = chars.next() {
            out.extend(first.to_uppercase());
            out.push_str(chars.as_str());
        }
    }
    if out.is_empty() {
        id.to_owned()
    } else {
        out
    }
}

pub fn strip_namespace(id: &str) -> &str {
    id.rsplit(':').next().unwrap_or(id)
}

fn item_counts(block_entity: &Compound) -> Vec<(String, i32)> {
    let mut counts: Vec<(String, i32)> = Vec::new();
    let Some(items) = get_list(block_entity, "Items") else {
        return counts;
    };
    for tag in items {
        let Tag::Compound(item) = tag else { continue };
        let Some(item_id) = get_string(item, "id") else {
            continue;
        };
        let count = get_i32(item, "count").or_else(|| get_i32(item, "Count")).unwrap_or(1);
        if count <= 0 {
            continue;
        }
        if let Some(existing) = counts.iter_mut().find(|(id, _)| *id == item_id) {
            existing.1 = existing.1.saturating_add(count);
        } else {
            counts.push((item_id, count));
        }
    }
    counts
}

/// Summary for a copied block, e.g. `Blast Furnace (LIT; 4x Iron Ore, 1x Coal)`.
pub fn summarize_block(block_id: &str, state: &Compound, block_entity: Option<&Compound>) -> String {
    let name = pretty_name(block_id);
    let mut notes: Vec<String> = Vec::new();
    if let Some(props) = get_compound(state, "Properties") {
        if get_string(props, "lit").as_deref() == Some("true") {
            notes.push("LIT".into());
        }
        if get_string(props, "eye").as_deref() == Some("true") {
            notes.push("Eye of Ender".into());
        }
    }
    if let Some(be) = block_entity {
        let counts = item_counts(be);
        if !counts.is_empty() {
            let shown: Vec<String> = counts
                .iter()
                .take(3)
                .map(|(id, count)| format!("{count}x {}", pretty_name(id)))
                .collect();
            let mut joined = shown.join(", ");
            if counts.len() > 3 {
                joined.push_str(", …");
            }
            notes.push(joined);
        }
    }
    if notes.is_empty() {
        name
    } else {
        format!("{name} ({})", notes.join("; "))
    }
}

/// Count the root entity plus all nested `Passengers` compounds.
pub fn count_entity_tree(nbt: &Compound) -> usize {
    let mut count = 1usize;
    if let Some(Tag::List(passengers)) = cget(nbt, "Passengers") {
        for passenger in passengers {
            if let Tag::Compound(passenger) = passenger {
                count = count.saturating_add(count_entity_tree(passenger));
            }
        }
    }
    count
}

pub fn summarize_entity(kind: &str, name: &str, nbt: &Compound) -> String {
    let base = if name.trim().is_empty() {
        pretty_name(kind)
    } else {
        name.trim().to_owned()
    };
    let baby = get_i32(nbt, "Age").is_some_and(|age| age < 0);
    let riders = count_entity_tree(nbt).saturating_sub(1);
    let mut out = String::new();
    if baby {
        out.push_str("Baby ");
    }
    out.push_str(&base);
    if riders > 0 {
        out.push_str(&format!(
            " + {riders} passenger{}",
            if riders == 1 { "" } else { "s" }
        ));
    }
    out
}

// ---------------------------------------------------------------------------
// Block state helpers and multi-block placement plans
// ---------------------------------------------------------------------------

#[derive(Clone, Debug, PartialEq)]
pub struct BlockPlan {
    /// State placed at the clicked face target.
    pub base: Compound,
    /// Optional partner (upper door/tall-plant half, bed head) and its offset from the target.
    pub companion: Option<([i32; 3], Compound)>,
    /// The position offset where the companion is placed from a target position.
    pub companion_offset: Option<[i32; 3]>,
}

fn set_prop(properties: &mut Compound, key: &str, value: &str) {
    cset(properties, key, tag_string(value));
}

fn horizontal_facing(yaw: f32) -> &'static str {
    // Minecraft yaw: 0 = south, 90 = west, 180 = north, -90 = east.
    let yaw = yaw.rem_euclid(360.0);
    if !(45.0..135.0).contains(&yaw) && !(225.0..315.0).contains(&yaw) {
        if yaw < 45.0 || yaw >= 315.0 {
            "south"
        } else {
            "north"
        }
    } else if (45.0..135.0).contains(&yaw) {
        "west"
    } else {
        "east"
    }
}

fn facing_offset(facing: &str) -> [i32; 3] {
    match facing {
        "north" => [0, 0, -1],
        "south" => [0, 0, 1],
        "east" => [1, 0, 0],
        "west" => [-1, 0, 0],
        _ => [0, 0, -1],
    }
}

fn axis_from_facing(facing: &str) -> &'static str {
    match facing {
        "east" | "west" => "x",
        _ => "z",
    }
}

fn rotation_from_facing(facing: &str) -> &'static str {
    match facing {
        "south" => "0",
        "west" => "4",
        "north" => "8",
        "east" => "12",
        _ => "0",
    }
}

/// Apply `preserveFacing = false` rotation: horizontal `facing`, log `axis` and sign `rotation`
/// are turned toward the player's look direction. Other properties stay untouched.
pub fn rotate_horizontal_properties(properties: &mut Compound, yaw: f32) {
    let facing = horizontal_facing(yaw);
    if get_string(properties, "facing")
        .is_some_and(|f| matches!(f.as_str(), "north" | "south" | "east" | "west"))
    {
        set_prop(properties, "facing", facing);
    }
    if get_string(properties, "axis").is_some_and(|a| matches!(a.as_str(), "x" | "z")) {
        set_prop(properties, "axis", axis_from_facing(facing));
    }
    if get_string(properties, "rotation").is_some_and(|r| r.parse::<u8>().is_ok()) {
        set_prop(properties, "rotation", rotation_from_facing(facing));
    }
}

/// Compute the exact placement plan for a copied state. Beds become a foot base with a head
/// companion at `facing`; doors and tall plants with `half=upper/lower` become a lower base with
/// an upper companion at +1 Y. Left/right double-chest states are normalised to `type=single`.
pub fn plan_block_placement(state: &Compound, rotate_yaw: Option<f32>) -> Option<BlockPlan> {
    let name = get_string(state, "Name")?;
    let mut properties = get_compound(state, "Properties").cloned().unwrap_or_default();
    if let Some(yaw) = rotate_yaw {
        rotate_horizontal_properties(&mut properties, yaw);
    }

    // Chests: never create a half that points at a neighbour that may not exist.
    if name.ends_with("chest")
        && let Some(kind) = get_string(&properties, "type")
        && (kind == "left" || kind == "right")
    {
        set_prop(&mut properties, "type", "single");
    }

    // Bed: always base on the foot half, partner one block toward `facing`.
    if name.ends_with("_bed")
        && get_string(&properties, "part").is_some_and(|part| part == "head" || part == "foot")
    {
        let facing = get_string(&properties, "facing").unwrap_or_else(|| "north".into());
        let offset = facing_offset(&facing);
        let mut companion_props = properties.clone();
        set_prop(&mut properties, "part", "foot");
        set_prop(&mut companion_props, "part", "head");
        let base = state_with(&name, &properties);
        let companion = state_with(&name, &companion_props);
        return Some(BlockPlan {
            base,
            companion: Some((offset, companion)),
            companion_offset: Some(offset),
        });
    }

    // Doors, tall flowers/grass and other vertically stacked halves.
    if let Some(half) = get_string(&properties, "half")
        && (half == "upper" || half == "lower")
    {
        let mut companion_props = properties.clone();
        set_prop(&mut properties, "half", "lower");
        set_prop(&mut companion_props, "half", "upper");
        let base = state_with(&name, &properties);
        let companion = state_with(&name, &companion_props);
        return Some(BlockPlan {
            base,
            companion: Some(([0, 1, 0], companion)),
            companion_offset: Some([0, 1, 0]),
        });
    }

    Some(BlockPlan {
        base: state_with(&name, &properties),
        companion: None,
        companion_offset: None,
    })
}

pub fn state_with(name: &str, properties: &Compound) -> Compound {
    let mut state = Compound::new();
    cset(&mut state, "Name", tag_string(name));
    if !properties.is_empty() {
        cset(&mut state, "Properties", Tag::Compound(properties.clone()));
    }
    state
}

pub fn state_block_id(state: &Compound) -> Option<String> {
    get_string(state, "Name")
}

#[cfg(test)]
pub fn state_property(state: &Compound, key: &str) -> Option<String> {
    get_compound(state, "Properties").and_then(|props| get_string(props, key))
}

/// Strip identity/position metadata from saved block entity data and drop chest pairing hints.
/// Randomizable containers' loot tables are dropped so the copied inventory in `Items` is the
/// authoritative payload when the data is loaded onto the new block entity.
pub fn sanitize_block_entity(block_id: &str, data: &Compound) -> Compound {
    let mut out = data.clone();
    for key in ["id", "x", "y", "z", "keepPacked", "pairlead", "pairLead", "PairLead"] {
        cremove(&mut out, key);
    }
    if strip_namespace(block_id).ends_with("chest") {
        for key in ["pairlead", "pairLead", "PairLead"] {
            cremove(&mut out, key);
        }
    }
    if is_container_block_entity(&format!("minecraft:{}", strip_namespace(block_id))) {
        cremove(&mut out, "LootTable");
        cremove(&mut out, "LootTableSeed");
    }
    out
}

pub fn is_container_block_entity(be_id: &str) -> bool {
    let path = strip_namespace(be_id);
    path.ends_with("chest")
        || path.ends_with("shulker_box")
        || matches!(
            path,
            "furnace"
                | "blast_furnace"
                | "smoker"
                | "hopper"
                | "brewing_stand"
                | "crafter"
                | "dispenser"
                | "dropper"
                | "barrel"
                | "chiseled_bookshelf"
        )
}

pub fn is_spawner(block_id: &str, be_id: Option<&str>) -> bool {
    let block = strip_namespace(block_id);
    block == "spawner"
        || block == "trial_spawner"
        || be_id.is_some_and(|id| matches!(strip_namespace(id), "mob_spawner" | "trial_spawner"))
}

pub fn is_boss(kind: &str) -> bool {
    matches!(kind, "minecraft:wither" | "minecraft:ender_dragon")
}

/// Player/cell self-embed guard: true when `pos` is the block cell containing the player's feet
/// or head. `player_pos` is the player's feet position.
pub fn overlaps_player_cell(player_pos: [f64; 3], pos: [i32; 3]) -> bool {
    if !player_pos.iter().all(|v| v.is_finite()) {
        return false;
    }
    let feet_x = player_pos[0].floor() as i32;
    let feet_y = player_pos[1].floor() as i32;
    let feet_z = player_pos[2].floor() as i32;
    pos[0] == feet_x && pos[2] == feet_z && (pos[1] == feet_y || pos[1] == feet_y + 1)
}

// ---------------------------------------------------------------------------
// Entity sanitising, fresh UUIDs and spawn preparation
// ---------------------------------------------------------------------------

static UUID_COUNTER: AtomicU64 = AtomicU64::new(0x9e3779b97f4a7c15);
static UUID_SEED: OnceLock<u64> = OnceLock::new();

fn process_uuid_seed() -> u64 {
    *UUID_SEED.get_or_init(|| {
        use std::hash::{BuildHasher, Hasher};
        let mut hasher = std::collections::hash_map::RandomState::new().build_hasher();
        hasher.write_u64(&UUID_COUNTER as *const _ as usize as u64);
        hasher.write_u64(0x4350_5257_414e_4431); // "CPRWAND1"
        hasher.finish()
    })
}

fn splitmix64(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9e3779b97f4a7c15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xbf58476d1ce4e5b9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94d049bb133111eb);
    z ^ (z >> 31)
}

/// A fresh RFC 4122 version-4 UUID as four Java `int`s (most significant first).
/// `extra_seed` lets the caller mix in a world-dependent value.
pub fn fresh_uuid_ints(extra_seed: u64) -> [i32; 4] {
    let counter = UUID_COUNTER.fetch_add(0x9e3779b97f4a7c15, Ordering::Relaxed);
    let mut state = process_uuid_seed()
        ^ extra_seed.wrapping_mul(0xd6e8feb86659fd93)
        ^ counter.rotate_left(23);
    let hi = splitmix64(&mut state);
    let lo = splitmix64(&mut state);
    let mut uuid = ((hi as u128) << 64) | u128::from(lo);
    uuid &= !(0xFu128 << 76);
    uuid |= 0x4u128 << 76; // version 4
    uuid &= !(0x3u128 << 62);
    uuid |= 0x2u128 << 62; // RFC 4122 variant
    [
        ((uuid >> 96) as u32) as i32,
        ((uuid >> 64) as u32) as i32,
        ((uuid >> 32) as u32) as i32,
        (uuid as u32) as i32,
    ]
}

const STALE_ENTITY_KEYS: [&str; 16] = [
    "UUID",
    "leash",
    "Leash",
    "RootVehicle",
    "Brain",
    "home_pos",
    "HomePos",
    "hive_pos",
    "last_hurt_by_player",
    "last_hurt_by_mob",
    "HurtBy",
    "TileX",
    "TileY",
    "TileZ",
    "block_pos", // hanging entities: recomputed from the new Pos instead of staying on the old block
    "Passengers", // handled recursively, never simply removed
];

fn zero_motion() -> Tag {
    Tag::List(vec![
        Tag::Double(0.0f64.to_bits()),
        Tag::Double(0.0f64.to_bits()),
        Tag::Double(0.0f64.to_bits()),
    ])
}

fn strip_entity_fields(compound: &mut Compound, kind: &str) {
    for key in STALE_ENTITY_KEYS {
        if key == "Passengers" {
            continue;
        }
        cremove(compound, key);
    }
    cset(compound, "Motion", zero_motion());
    if kind == "minecraft:ender_dragon" {
        // A copied dragon starts calm instead of resuming an attack phase.
        cset(compound, "DragonPhase", Tag::Int(0));
    }
    let passengers = match cget(compound, "Passengers").cloned() {
        Some(Tag::List(passengers)) => passengers,
        Some(_) => {
            cremove(compound, "Passengers");
            Vec::new()
        }
        None => Vec::new(),
    };
    if !passengers.is_empty() {
        let mut prepared = Vec::with_capacity(passengers.len());
        for passenger in passengers {
            match passenger {
                Tag::Compound(mut rider) => {
                    let rider_kind =
                        get_string(&rider, "id").unwrap_or_else(|| "minecraft:pig".into());
                    strip_entity_fields(&mut rider, &rider_kind);
                    prepared.push(Tag::Compound(rider));
                }
                other => prepared.push(other),
            }
        }
        cset(compound, "Passengers", Tag::List(prepared));
    }
}

/// Sanitise a copied entity tree before storing it on the wand: drop stale references (leash,
/// brain memories, home/hive positions, hurt memories, root vehicle), zero motion and remove
/// every UUID. Fresh UUIDs are added per paste by [`prepare_entity_for_spawn`].
pub fn sanitize_entity_for_clipboard(nbt: &Compound, kind: &str) -> Compound {
    let mut out = nbt.clone();
    cremove(&mut out, "id");
    strip_entity_fields(&mut out, kind);
    out
}

fn assign_fresh_uuids(compound: &mut Compound, kind: &str, uuid_gen: &mut impl FnMut() -> [i32; 4]) {
    strip_entity_fields(compound, kind);
    cset(compound, "UUID", Tag::IntArray(uuid_gen().to_vec()));
    let passengers = match cget(compound, "Passengers").cloned() {
        Some(Tag::List(passengers)) => passengers,
        _ => Vec::new(),
    };
    if !passengers.is_empty() {
        let mut prepared = Vec::with_capacity(passengers.len());
        for passenger in passengers {
            match passenger {
                Tag::Compound(mut rider) => {
                    let rider_kind =
                        get_string(&rider, "id").unwrap_or_else(|| "minecraft:pig".into());
                    assign_fresh_uuids(&mut rider, &rider_kind, uuid_gen);
                    prepared.push(Tag::Compound(rider));
                }
                other => prepared.push(other),
            }
        }
        cset(compound, "Passengers", Tag::List(prepared));
    }
}

/// Return a spawn-ready copy of the stored entity NBT with fresh UUIDs for the root and every
/// passenger. The stored payload is never mutated, so it can be pasted repeatedly.
pub fn prepare_entity_for_spawn(
    nbt: &Compound,
    kind: &str,
    uuid_gen: &mut impl FnMut() -> [i32; 4],
) -> Compound {
    let mut out = nbt.clone();
    cremove(&mut out, "id");
    assign_fresh_uuids(&mut out, kind, uuid_gen);
    out
}

/// Collect every UUID in an entity tree for tests/audits.
#[cfg(test)]
pub fn collect_entity_uuids(nbt: &Compound) -> Vec<[i32; 4]> {
    let mut out = Vec::new();
    fn visit(compound: &Compound, out: &mut Vec<[i32; 4]>) {
        if let Some(Tag::IntArray(uuid)) = cget(compound, "UUID")
            && uuid.len() == 4
        {
            out.push([uuid[0], uuid[1], uuid[2], uuid[3]]);
        }
        if let Some(Tag::List(passengers)) = cget(compound, "Passengers") {
            for passenger in passengers {
                if let Tag::Compound(passenger) = passenger {
                    visit(passenger, out);
                }
            }
        }
    }
    visit(nbt, &mut out);
    out
}

/// Spawn position search helper: start at `base` and move upward in 0.25-block steps while the
/// entity's bounding box collides, up to `max_steps`. Pure so tests can drive it with a fake
/// collision predicate.
pub fn find_spawn_y(
    base: [f64; 3],
    width: f32,
    height: f32,
    max_steps: u32,
    mut collides: impl FnMut([f64; 6]) -> bool,
) -> Option<[f64; 3]> {
    if !base.iter().all(|v| v.is_finite()) || !width.is_finite() || !height.is_finite() {
        return None;
    }
    let half = (width.max(0.1) * 0.5) as f64;
    let h = height.max(0.1) as f64;
    for step in 0..=max_steps {
        let y = base[1] + f64::from(step) * 0.25;
        let box_ = [
            base[0] - half,
            y,
            base[2] - half,
            base[0] + half,
            y + h,
            base[2] + half,
        ];
        if !collides(box_) {
            return Some([base[0], y, base[2]]);
        }
    }
    None
}

/// Block target from a clicked block and face. Returns `None` for a zero/odd face or overflow.
pub fn face_target(pos: [i32; 3], face: [i32; 3]) -> Option<[i32; 3]> {
    let magnitude = face[0].abs() + face[1].abs() + face[2].abs();
    if magnitude != 1 {
        return None;
    }
    add_checked(pos, face)
}

/// Companion target for a planned base target.
pub fn companion_target(base: [i32; 3], offset: Option<[i32; 3]>) -> Option<[i32; 3]> {
    match offset {
        Some(offset) => add_checked(base, offset),
        None => None,
    }
}

/// Target center used for effects/particles at a block position.
pub fn block_center(pos: [i32; 3]) -> [f64; 3] {
    [
        f64::from(pos[0]) + 0.5,
        f64::from(pos[1]) + 0.5,
        f64::from(pos[2]) + 0.5,
    ]
}

/// The entity spawn base at the target block's bottom center, slightly above the face.
pub fn entity_spawn_base(target: [i32; 3]) -> [f64; 3] {
    [
        f64::from(target[0]) + 0.5,
        f64::from(target[1]) + 0.05,
        f64::from(target[2]) + 0.5,
    ]
}

// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::*;

    fn state(name: &str, props: &[(&str, &str)]) -> Compound {
        let mut p = Compound::new();
        for (k, v) in props {
            cset(&mut p, k, tag_string(*v));
        }
        state_with(name, &p)
    }

    fn furnace_be() -> Compound {
        let mut be = Compound::new();
        cset(
            &mut be,
            "Items",
            Tag::List(vec![Tag::Compound({
                let mut item = Compound::new();
                cset(&mut item, "Slot", Tag::Byte(0));
                cset(&mut item, "id", tag_string("minecraft:iron_ore"));
                cset(&mut item, "count", Tag::Int(4));
                item
            })]),
        );
        cset(&mut be, "lit_time_remaining", Tag::Int(240));
        cset(&mut be, "lit_total_time", Tag::Int(1600));
        cset(&mut be, "cooking_time_spent", Tag::Int(120));
        cset(&mut be, "cooking_total_time", Tag::Int(200));
        cset(&mut be, "speed_multiplier", Tag::Float(1.0f32.to_bits()));
        cset(
            &mut be,
            "RecipesUsed",
            Tag::compound([("minecraft:iron_ingot", Tag::Int(2))]),
        );
        cset(&mut be, "CustomName", tag_string("Fast Furnace"));
        be
    }

    #[test]
    fn wand_codec_round_trips_block_payload_with_furnace_state() {
        let state = state("minecraft:blast_furnace", &[("lit", "true"), ("facing", "north")]);
        let be = furnace_be();
        let payload = BlockPayload {
            state: state.clone(),
            companion_offset: None,
            companion_state: None,
            block_entity: Some(be.clone()),
            display_name: "Blast Furnace".into(),
            summary: summarize_block("minecraft:blast_furnace", &state, Some(&be)),
        };
        let mut data = WandData {
            mode: WandMode::PasteBlock,
            block: Some(payload.clone()),
            entity: None,
            payload_bytes: 0,
        };
        let nbt = data.encode();
        let decoded = WandData::from_nbt(&nbt);
        assert_eq!(decoded.mode, WandMode::PasteBlock);
        let block = decoded.block.expect("block payload");
        assert_eq!(block, payload);
        let stored = block.block_entity.expect("furnace data");
        // Exact 26.3 furnace keys survive encode/decode.
        assert_eq!(get_i32(&stored, "lit_time_remaining"), Some(240));
        assert_eq!(get_i32(&stored, "lit_total_time"), Some(1600));
        assert_eq!(get_i32(&stored, "cooking_time_spent"), Some(120));
        assert_eq!(get_i32(&stored, "cooking_total_time"), Some(200));
        assert!(get_f32(&stored, "speed_multiplier").is_some());
        assert!(get_compound(&stored, "RecipesUsed").is_some());
        assert_eq!(get_string(&stored, "CustomName").as_deref(), Some("Fast Furnace"));
        assert_eq!(state_property(&block.state, "lit").as_deref(), Some("true"));
        assert!(block.summary.contains("Blast Furnace"));
        assert!(block.summary.contains("LIT"));
        assert!(block.summary.contains("4x Iron Ore"));
    }

    #[test]
    fn wand_codec_round_trips_entity_payload_and_rejects_mismatched_mode() {
        let mut nbt = Compound::new();
        cset(&mut nbt, "Health", Tag::Float(20.0f32.to_bits()));
        let payload = EntityPayload {
            kind: "minecraft:villager".into(),
            nbt: nbt.clone(),
            display_name: "Villager".into(),
            width: 0.6,
            height: 1.95,
            summary: "Villager".into(),
        };
        let mut data = WandData {
            mode: WandMode::PasteEntity,
            block: Some(BlockPayload {
                state: state("minecraft:stone", &[]),
                companion_offset: None,
                companion_state: None,
                block_entity: None,
                display_name: "Stone".into(),
                summary: "Stone".into(),
            }),
            entity: Some(payload.clone()),
            payload_bytes: 0,
        };
        let decoded = WandData::from_nbt(&data.encode());
        assert_eq!(decoded.mode, WandMode::PasteEntity);
        assert_eq!(decoded.entity, Some(payload));
        assert!(decoded.block.is_none(), "mismatched block payload is dropped on decode");

        let mut broken = data.encode();
        cremove(&mut broken, "entity");
        let normalised = WandData::from_nbt(&broken);
        assert_eq!(normalised.mode, WandMode::Copy);
        assert!(normalised.block.is_none() && normalised.entity.is_none());
        data = WandData::empty_copy();
        assert_eq!(data, WandData::empty_copy());
    }

    #[test]
    fn payload_cap_computes_size_and_overflow_is_rejected() {
        let data = WandData::default();
        let small = data.compute_payload_bytes();
        assert!(small > 0 && small < 200_000);
        let huge = WandData {
            mode: WandMode::PasteBlock,
            block: Some(BlockPayload {
                state: state("minecraft:stone", &[]),
                companion_offset: None,
                companion_state: None,
                block_entity: None,
                display_name: "Stone".into(),
                summary: "x".repeat(200_000),
            }),
            entity: None,
            payload_bytes: 0,
        };
        assert!(huge.compute_payload_bytes() > 200_000);
        // u64/array size arithmetic must not panic or wrap for reasonable inputs.
        let bytes = Tag::ByteArray(vec![0; 1024]);
        assert_eq!(nbt_size(&bytes), Some(1028));
        // Deep nesting beyond the NBT bound is refused instead of recursing forever.
        let mut deep = Tag::Int(1);
        for _ in 0..(MAX_NBT_DEPTH + 2) {
            deep = Tag::List(vec![deep]);
        }
        assert_eq!(nbt_size(&deep), None);
    }

    #[test]
    fn furnace_summary_handles_empty_and_unlit() {
        let smoker_state = state("minecraft:smoker", &[("lit", "false")]);
        assert_eq!(summarize_block("minecraft:smoker", &smoker_state, None), "Smoker");
        let frame_state = state("minecraft:end_portal_frame", &[("eye", "true")]);
        assert_eq!(
            summarize_block("minecraft:end_portal_frame", &frame_state, None),
            "End Portal Frame (Eye of Ender)"
        );
    }

    #[test]
    fn bed_plan_uses_foot_base_and_facing_offset() {
        let head = state(
            "minecraft:red_bed",
            &[("part", "head"), ("facing", "east"), ("occupied", "false")],
        );
        let plan = plan_block_placement(&head, None).unwrap();
        assert_eq!(state_property(&plan.base, "part").as_deref(), Some("foot"));
        let (offset, companion) = plan.companion.unwrap();
        assert_eq!(offset, [1, 0, 0]);
        assert_eq!(state_property(&companion, "part").as_deref(), Some("head"));
        assert_eq!(state_property(&companion, "facing").as_deref(), Some("east"));
        assert_eq!(companion_target([10, 64, 10], plan.companion_offset), Some([11, 64, 10]));
    }

    #[test]
    fn door_and_tall_plant_plan_places_lower_then_upper() {
        for (name, props) in [
            ("minecraft:oak_door", vec![("half", "upper"), ("facing", "north")]),
            ("minecraft:tall_grass", vec![("half", "upper")]),
            ("minecraft:peony", vec![("half", "lower")]),
        ] {
            let plan = plan_block_placement(&state(name, &props), None).unwrap();
            assert_eq!(state_property(&plan.base, "half").as_deref(), Some("lower"));
            let (offset, companion) = plan.companion.unwrap();
            assert_eq!(offset, [0, 1, 0]);
            assert_eq!(state_property(&companion, "half").as_deref(), Some("upper"));
        }
    }

    #[test]
    fn double_chest_is_normalised_to_single_and_pairing_keys_stripped() {
        let chest = state("minecraft:chest", &[("type", "left"), ("facing", "west")]);
        let plan = plan_block_placement(&chest, None).unwrap();
        assert_eq!(state_property(&plan.base, "type").as_deref(), Some("single"));
        assert!(plan.companion.is_none());
        let mut be = Compound::new();
        cset(&mut be, "pairlead", Tag::Byte(1));
        cset(&mut be, "x", Tag::Int(12));
        cset(&mut be, "Items", Tag::List(vec![]));
        let clean = sanitize_block_entity("minecraft:chest", &be);
        assert!(cget(&clean, "pairlead").is_none());
        assert!(cget(&clean, "x").is_none());
        assert!(cget(&clean, "Items").is_some());
    }

    #[test]
    fn bedrock_spawner_boss_and_container_classifiers() {
        assert!(is_spawner("minecraft:spawner", None));
        assert!(is_spawner("minecraft:spawner", Some("minecraft:mob_spawner")));
        assert!(!is_spawner("minecraft:stone", None));
        assert!(is_container_block_entity("minecraft:blast_furnace"));
        assert!(is_container_block_entity("minecraft:shulker_box"));
        assert!(is_container_block_entity("minecraft:hopper"));
        assert!(!is_container_block_entity("minecraft:sign"));
        assert!(is_boss("minecraft:wither"));
        assert!(is_boss("minecraft:ender_dragon"));
        assert!(!is_boss("minecraft:warden"));
    }

    #[test]
    fn preserve_facing_toggle_rotates_horizontal_properties_only() {
        let state = state(
            "minecraft:furnace",
            &[("facing", "north"), ("lit", "false")],
        );
        // yaw 0 = south, yaw 90 = west, yaw 180 = north.
        let plan = plan_block_placement(&state, Some(90.0)).unwrap();
        assert_eq!(state_property(&plan.base, "facing").as_deref(), Some("west"));
        assert_eq!(state_property(&plan.base, "lit").as_deref(), Some("false"));
        let untouched = plan_block_placement(&state, None).unwrap();
        assert_eq!(state_property(&untouched.base, "facing").as_deref(), Some("north"));
    }

    #[test]
    fn entity_sanitise_strips_stale_refs_and_paste_adds_unique_fresh_uuids() {
        let mut passenger = Compound::new();
        cset(&mut passenger, "id", tag_string("minecraft:pig"));
        cset(&mut passenger, "UUID", Tag::IntArray(vec![1, 2, 3, 4]));
        cset(&mut passenger, "leash", Tag::compound([("UUID", Tag::IntArray(vec![9, 9, 9, 9]))]));
        cset(&mut passenger, "Motion", Tag::List(vec![Tag::Double(0.5f64.to_bits()); 3]));
        let mut root = Compound::new();
        cset(&mut root, "UUID", Tag::IntArray(vec![5, 6, 7, 8]));
        cset(
            &mut root,
            "Brain",
            Tag::compound([("memories", Tag::Compound(Compound::new()))]),
        );
        cset(&mut root, "home_pos", Tag::IntArray(vec![1, 2, 3]));
        cset(&mut root, "block_pos", Tag::IntArray(vec![9, 9, 9]));
        cset(&mut root, "leash", Tag::compound([("UUID", Tag::IntArray(vec![7, 7, 7, 7]))]));
        cset(&mut root, "Passengers", Tag::List(vec![Tag::Compound(passenger)]));

        let clean = sanitize_entity_for_clipboard(&root, "minecraft:villager");
        assert!(cget(&clean, "UUID").is_none());
        assert!(cget(&clean, "Brain").is_none());
        assert!(cget(&clean, "home_pos").is_none());
        assert!(cget(&clean, "block_pos").is_none());
        assert!(cget(&clean, "leash").is_none());
        let Some(Tag::List(riders)) = cget(&clean, "Passengers") else { panic!() };
        let Tag::Compound(rider) = &riders[0] else { panic!() };
        assert!(cget(rider, "UUID").is_none());
        assert!(cget(rider, "leash").is_none());

        let mut counter = 100u64;
        let mut generator = || {
            counter += 1;
            fresh_uuid_ints(counter)
        };
        let first = prepare_entity_for_spawn(&clean, "minecraft:villager", &mut generator);
        let second = prepare_entity_for_spawn(&clean, "minecraft:villager", &mut generator);
        let first_uuids = collect_entity_uuids(&first);
        let second_uuids = collect_entity_uuids(&second);
        assert_eq!(first_uuids.len(), 2);
        assert_eq!(second_uuids.len(), 2);
        assert_ne!(first_uuids[0], first_uuids[1]);
        assert_ne!(second_uuids[0], second_uuids[1]);
        assert_ne!(first_uuids[0], second_uuids[0]);
        assert_ne!(first_uuids[1], second_uuids[1]);
        // root and passenger both moved to fresh UUIDs
        for uuid in first_uuids.iter().chain(second_uuids.iter()) {
            assert!(*uuid != [5, 6, 7, 8] && *uuid != [1, 2, 3, 4]);
        }
        // Stored payload can be pasted repeatedly; second call must keep working.
        assert_eq!(collect_entity_uuids(&clean).len(), 0);
    }

    #[test]
    fn fresh_uuid_sets_version_and_variant_bits() {
        let uuid = fresh_uuid_ints(1);
        let value = ((uuid[0] as u32 as u128) << 96)
            | ((uuid[1] as u32 as u128) << 64)
            | ((uuid[2] as u32 as u128) << 32)
            | (uuid[3] as u32 as u128);
        assert_eq!((value >> 76) & 0xF, 4);
        assert_eq!((value >> 62) & 0x3, 2);
        let many: std::collections::HashSet<_> =
            (0..1000).map(fresh_uuid_ints).collect();
        assert_eq!(many.len(), 1000);
    }

    #[test]
    fn entity_summary_detects_babies_and_passengers() {
        let mut nbt = Compound::new();
        cset(&mut nbt, "Age", Tag::Int(-1200));
        let mut passenger = Compound::new();
        cset(&mut passenger, "id", tag_string("minecraft:chicken"));
        cset(&mut nbt, "Passengers", Tag::List(vec![Tag::Compound(passenger)]));
        assert_eq!(count_entity_tree(&nbt), 2);
        assert_eq!(
            summarize_entity("minecraft:zombie", "Zombie", &nbt),
            "Baby Zombie + 1 passenger"
        );
    }

    #[test]
    fn spawn_y_search_moves_up_until_clear_and_rejects_nonfinite() {
        let base = [10.5, 64.05, -3.5];
        let mut calls = 0;
        let found = find_spawn_y(base, 0.6, 1.8, 8, |box_| {
            calls += 1;
            box_[1] < 65.0 // blocked below y=65
        });
        let found = found.expect("clear spot above floor");
        assert!(found[1] >= 65.0);
        assert!(calls > 1);
        assert_eq!(find_spawn_y([f64::NAN, 64.0, 0.0], 0.6, 1.8, 4, |_| false), None);
        assert_eq!(find_spawn_y(base, 0.6, 1.8, 0, |_| true), None);
    }

    #[test]
    fn face_target_and_self_embed_guards() {
        assert_eq!(face_target([10, 64, 10], [0, 1, 0]), Some([10, 65, 10]));
        assert_eq!(face_target([10, 64, 10], [0, 0, 0]), None);
        assert_eq!(face_target([10, 64, 10], [1, 1, 0]), None);
        assert_eq!(face_target([i32::MAX, 64, 10], [1, 0, 0]), None);
        assert!(overlaps_player_cell([10.5, 64.0, 10.5], [10, 64, 10]));
        assert!(overlaps_player_cell([10.5, 64.0, 10.5], [10, 65, 10]));
        assert!(!overlaps_player_cell([10.5, 64.0, 10.5], [10, 66, 10]));
        assert!(!overlaps_player_cell([10.5, 64.0, 10.5], [11, 64, 10]));
        assert_eq!(entity_spawn_base([1, 2, 3]), [1.5, 2.05, 3.5]);
    }
}
