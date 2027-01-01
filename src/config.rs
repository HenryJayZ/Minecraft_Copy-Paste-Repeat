//! Persistent configuration for Copy&Paste&Repeat.
//!
//! Horizon's config service gives every mod checked text files under `config/`; this mod keeps a
//! single TOML-shaped file, `config/copy_paste_repeat.toml`, and parses/writes the tiny subset it
//! needs without pulling a TOML crate into the WebAssembly build.

/// The registered config file name under `config/`.
pub const CONFIG_FILE: &str = "copy_paste_repeat.toml";
/// The registered mod id.
pub const MOD_ID: &str = "copy_paste_repeat";

pub const DEFAULT_CONFIG_TOML: &str = "\
# Copy&Paste&Repeat configuration (Horizon 26.3)
# Booleans are true/false; integers are decimal.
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
";

/// All user-tunable switches. Defaults match the documented Wisp-style Repeat experience.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Config {
    pub allow_bedrock: bool,
    pub allow_spawners: bool,
    pub allow_entities: bool,
    pub allow_bosses: bool,
    pub allow_containers: bool,
    pub preserve_facing: bool,
    pub max_payload_bytes: usize,
    pub cooldown_ticks: u32,
    pub max_entities_per_chunk: usize,
    pub consume_items_in_survival: bool,
}

impl Default for Config {
    fn default() -> Self {
        Self {
            allow_bedrock: true,
            allow_spawners: true,
            allow_entities: true,
            allow_bosses: false,
            allow_containers: true,
            preserve_facing: true,
            max_payload_bytes: 200_000,
            cooldown_ticks: 3,
            max_entities_per_chunk: 64,
            consume_items_in_survival: false,
        }
    }
}

/// Keys accepted by `/cpr config`, in display order.
pub const CONFIG_KEYS: [&str; 10] = [
    "allowBedrock",
    "allowSpawners",
    "allowEntities",
    "allowBosses",
    "allowContainers",
    "preserveFacing",
    "maxPayloadBytes",
    "cooldownTicks",
    "maxEntitiesPerChunk",
    "consumeItemsInSurvival",
];

pub const MIN_PAYLOAD_BYTES: usize = 1_024;
pub const MAX_PAYLOAD_BYTES: usize = 2_000_000;
pub const MAX_COOLDOWN_TICKS: u32 = 200;
pub const MAX_ENTITIES_PER_CHUNK: usize = 10_000;

fn normalize_key(key: &str) -> String {
    key.chars()
        .filter(|c| *c != '_' && *c != '-' && !c.is_whitespace())
        .flat_map(char::to_lowercase)
        .collect()
}

fn parse_bool(value: &str) -> Option<bool> {
    match value.trim().trim_matches('"').to_ascii_lowercase().as_str() {
        "true" | "on" | "yes" | "1" => Some(true),
        "false" | "off" | "no" | "0" => Some(false),
        _ => None,
    }
}

fn strip_inline_comment(line: &str) -> &str {
    let mut quoted = false;
    for (index, ch) in line.char_indices() {
        match ch {
            '"' => quoted = !quoted,
            '#' if !quoted => return &line[..index],
            _ => {}
        }
    }
    line
}

impl Config {
    /// Apply recognized keys from `text` over `self`; returns human-readable warnings for
    /// unknown keys or invalid values. Invalid entries leave the affected field unchanged.
    pub fn apply_text(&mut self, text: &str) -> Vec<String> {
        let mut warnings = Vec::new();
        for (line_no, raw) in text.lines().enumerate() {
            let line = strip_inline_comment(raw).trim();
            if line.is_empty() || line.starts_with('[') {
                continue;
            }
            let Some((raw_key, raw_value)) = line.split_once('=') else {
                warnings.push(format!("line {}: expected key = value", line_no + 1));
                continue;
            };
            let key = raw_key.trim();
            let value = raw_value.trim();
            if let Err(reason) = self.set(key, value) {
                warnings.push(format!("line {}: {reason}", line_no + 1));
            }
        }
        warnings
    }

    /// Parse a file starting from defaults.
    pub fn from_text(text: &str) -> (Self, Vec<String>) {
        let mut config = Self::default();
        let warnings = config.apply_text(text);
        (config, warnings)
    }

    /// Set one key, validating and clamping integer bounds. Returns a user-facing error.
    pub fn set(&mut self, key: &str, value: &str) -> Result<(), String> {
        let value = value.trim().trim_matches('"');
        match normalize_key(key).as_str() {
            "allowbedrock" => self.allow_bedrock = parse_bool(value).ok_or("expected true or false")?,
            "allowspawners" => self.allow_spawners = parse_bool(value).ok_or("expected true or false")?,
            "allowentities" => self.allow_entities = parse_bool(value).ok_or("expected true or false")?,
            "allowbosses" => self.allow_bosses = parse_bool(value).ok_or("expected true or false")?,
            "allowcontainers" => self.allow_containers = parse_bool(value).ok_or("expected true or false")?,
            "preservefacing" => self.preserve_facing = parse_bool(value).ok_or("expected true or false")?,
            "maxpayloadbytes" => {
                let parsed: usize = value.parse().map_err(|_| "expected an integer")?;
                if !(MIN_PAYLOAD_BYTES..=MAX_PAYLOAD_BYTES).contains(&parsed) {
                    return Err(format!(
                        "maxPayloadBytes must be between {MIN_PAYLOAD_BYTES} and {MAX_PAYLOAD_BYTES}"
                    ));
                }
                self.max_payload_bytes = parsed;
            }
            "cooldownticks" => {
                let parsed: u32 = value.parse().map_err(|_| "expected an integer")?;
                if parsed > MAX_COOLDOWN_TICKS {
                    return Err(format!("cooldownTicks must be between 0 and {MAX_COOLDOWN_TICKS}"));
                }
                self.cooldown_ticks = parsed;
            }
            "maxentitiesperchunk" => {
                let parsed: usize = value.parse().map_err(|_| "expected an integer")?;
                if !(1..=MAX_ENTITIES_PER_CHUNK).contains(&parsed) {
                    return Err(format!(
                        "maxEntitiesPerChunk must be between 1 and {MAX_ENTITIES_PER_CHUNK}"
                    ));
                }
                self.max_entities_per_chunk = parsed;
            }
            "consumeitemsinsurvival" => {
                self.consume_items_in_survival =
                    parse_bool(value).ok_or("expected true or false")?
            }
            _ => {
                return Err(format!(
                    "unknown key '{key}' (valid: {})",
                    CONFIG_KEYS.join(", ")
                ));
            }
        }
        Ok(())
    }

    /// Serialize to the stable file format (comments omitted on rewrite).
    pub fn to_toml(&self) -> String {
        format!(
            "allowBedrock = {}\nallowSpawners = {}\nallowEntities = {}\nallowBosses = {}\nallowContainers = {}\npreserveFacing = {}\nmaxPayloadBytes = {}\ncooldownTicks = {}\nmaxEntitiesPerChunk = {}\nconsumeItemsInSurvival = {}\n",
            self.allow_bedrock,
            self.allow_spawners,
            self.allow_entities,
            self.allow_bosses,
            self.allow_containers,
            self.preserve_facing,
            self.max_payload_bytes,
            self.cooldown_ticks,
            self.max_entities_per_chunk,
            self.consume_items_in_survival,
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn defaults_match_documented_values() {
        let config = Config::default();
        assert!(config.allow_bedrock);
        assert!(config.allow_spawners);
        assert!(config.allow_entities);
        assert!(!config.allow_bosses);
        assert!(config.allow_containers);
        assert!(config.preserve_facing);
        assert_eq!(config.max_payload_bytes, 200_000);
        assert_eq!(config.cooldown_ticks, 3);
        assert_eq!(config.max_entities_per_chunk, 64);
        assert!(!config.consume_items_in_survival);
    }

    #[test]
    fn parses_both_casing_styles_and_inline_comments() {
        let (config, warnings) = Config::from_text(
            "allow_bedrock = false # no bedrock\nallowSpawners = false\nmaxPayloadBytes = 65536\ncooldownTicks=0\n",
        );
        assert!(warnings.is_empty(), "unexpected warnings: {warnings:?}");
        assert!(!config.allow_bedrock);
        assert!(!config.allow_spawners);
        assert_eq!(config.max_payload_bytes, 65_536);
        assert_eq!(config.cooldown_ticks, 0);
    }

    #[test]
    fn invalid_values_are_reported_and_do_not_change_defaults() {
        let mut config = Config::default();
        let warnings = config.apply_text(
            "allowBosses = maybe\nmaxPayloadBytes = 10\ncooldownTicks = 999\nnonsense = true\n",
        );
        assert_eq!(warnings.len(), 4);
        assert_eq!(config, Config::default());
    }

    #[test]
    fn round_trips_through_toml() {
        let mut config = Config::default();
        config.set("allowBosses", "true").unwrap();
        config.set("maxEntitiesPerChunk", "12").unwrap();
        config.set("preserveFacing", "false").unwrap();
        let text = config.to_toml();
        let (parsed, warnings) = Config::from_text(&text);
        assert!(warnings.is_empty());
        assert_eq!(parsed, config);
    }

    #[test]
    fn set_rejects_unknown_key_with_valid_list() {
        let mut config = Config::default();
        let error = config.set("bogus", "true").unwrap_err();
        assert!(error.contains("allowBedrock"));
    }
}
