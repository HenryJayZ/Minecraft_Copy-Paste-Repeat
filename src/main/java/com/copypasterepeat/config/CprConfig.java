package com.copypasterepeat.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * JSON configuration stored at {@code config/copy_paste_repeat.json}.
 * All fields have safe defaults; malformed files fall back to defaults instead of crashing.
 */
public final class CprConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("copy_paste_repeat");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final List<String> KEYS = List.of(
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
            "allowOverwriteBlocks",
            "allowSelfEmbedding"
    );

    public boolean allowBedrock = true;
    public boolean allowSpawners = true;
    public boolean allowEntities = true;
    public boolean allowBosses = false;
    public boolean allowContainers = true;
    public boolean preserveFacing = true;
    public int maxPayloadBytes = 200000;
    public int cooldownTicks = 3;
    public int maxEntitiesPerChunk = 64;
    public boolean consumeItemsInSurvival = false;
    // Extra safety toggles (documented in API_CONTRACT.md); defaults keep pasting conservative.
    public boolean allowOverwriteBlocks = false;
    public boolean allowSelfEmbedding = false;

    private static volatile CprConfig instance;

    public enum Status {
        OK, UNKNOWN_KEY, INVALID_VALUE
    }

    public record UpdateResult(Status status, String key, String value, String message) {
        public boolean ok() {
            return status == Status.OK;
        }
    }

    public static CprConfig get() {
        CprConfig current = instance;
        if (current == null) {
            synchronized (CprConfig.class) {
                current = instance;
                if (current == null) {
                    current = loadFromDisk();
                    instance = current;
                }
            }
        }
        return current;
    }

    public static synchronized CprConfig load() {
        CprConfig loaded = loadFromDisk();
        instance = loaded;
        return loaded;
    }

    private static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("copy_paste_repeat.json");
    }

    private static CprConfig loadFromDisk() {
        Path path = configPath();
        CprConfig config = new CprConfig();
        if (Files.isRegularFile(path)) {
            try {
                String json = Files.readString(path, StandardCharsets.UTF_8);
                CprConfig parsed = GSON.fromJson(json, CprConfig.class);
                if (parsed != null) {
                    config = parsed;
                }
            } catch (Exception e) {
                LOGGER.warn("Could not read {}; falling back to default Copy&Paste&Repeat config: {}", path, e.toString());
            }
        }
        config.validate();
        config.save();
        return config;
    }

    public synchronized void validate() {
        if (maxPayloadBytes < 1024) {
            maxPayloadBytes = 1024;
        } else if (maxPayloadBytes > 2_000_000) {
            maxPayloadBytes = 2_000_000;
        }
        if (cooldownTicks < 0) {
            cooldownTicks = 0;
        } else if (cooldownTicks > 200) {
            cooldownTicks = 200;
        }
        if (maxEntitiesPerChunk < 1) {
            maxEntitiesPerChunk = 1;
        } else if (maxEntitiesPerChunk > 1000) {
            maxEntitiesPerChunk = 1000;
        }
    }

    public synchronized void save() {
        Path path = configPath();
        try {
            Files.createDirectories(path.getParent());
            Path tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
            Files.writeString(tmp, GSON.toJson(this) + System.lineSeparator(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            LOGGER.warn("Could not save Copy&Paste&Repeat config to {}: {}", path, e.toString());
        }
    }

    /**
     * Sets a config value from a command string. Booleans accept true/false (case-insensitive);
     * integers are range-validated. Unknown keys and invalid values leave the config untouched.
     */
    public synchronized UpdateResult setValue(String key, String rawValue) {
        if (key == null || rawValue == null) {
            return new UpdateResult(Status.INVALID_VALUE, String.valueOf(key), String.valueOf(rawValue), "null value");
        }
        try {
            switch (key) {
                case "allowBedrock" -> allowBedrock = parseBoolean(rawValue);
                case "allowSpawners" -> allowSpawners = parseBoolean(rawValue);
                case "allowEntities" -> allowEntities = parseBoolean(rawValue);
                case "allowBosses" -> allowBosses = parseBoolean(rawValue);
                case "allowContainers" -> allowContainers = parseBoolean(rawValue);
                case "preserveFacing" -> preserveFacing = parseBoolean(rawValue);
                case "consumeItemsInSurvival" -> consumeItemsInSurvival = parseBoolean(rawValue);
                case "allowOverwriteBlocks" -> allowOverwriteBlocks = parseBoolean(rawValue);
                case "allowSelfEmbedding" -> allowSelfEmbedding = parseBoolean(rawValue);
                case "maxPayloadBytes" -> {
                    int v = Integer.parseInt(rawValue);
                    if (v < 1024 || v > 2_000_000) {
                        return invalid(key, rawValue, "range 1024..2000000");
                    }
                    maxPayloadBytes = v;
                }
                case "cooldownTicks" -> {
                    int v = Integer.parseInt(rawValue);
                    if (v < 0 || v > 200) {
                        return invalid(key, rawValue, "range 0..200");
                    }
                    cooldownTicks = v;
                }
                case "maxEntitiesPerChunk" -> {
                    int v = Integer.parseInt(rawValue);
                    if (v < 1 || v > 1000) {
                        return invalid(key, rawValue, "range 1..1000");
                    }
                    maxEntitiesPerChunk = v;
                }
                default -> {
                    return new UpdateResult(Status.UNKNOWN_KEY, key, rawValue, "unknown key");
                }
            }
        } catch (NumberFormatException e) {
            return invalid(key, rawValue, "expected an integer");
        } catch (IllegalArgumentException e) {
            return invalid(key, rawValue, "expected true or false");
        }
        save();
        return new UpdateResult(Status.OK, key, rawValue, describeValue(key));
    }

    private static UpdateResult invalid(String key, String rawValue, String why) {
        return new UpdateResult(Status.INVALID_VALUE, key, rawValue, why);
    }

    private static boolean parseBoolean(String raw) {
        if ("true".equalsIgnoreCase(raw)) {
            return true;
        }
        if ("false".equalsIgnoreCase(raw)) {
            return false;
        }
        throw new IllegalArgumentException("expected true or false");
    }

    public synchronized String describeValue(String key) {
        return switch (key) {
            case "allowBedrock" -> String.valueOf(allowBedrock);
            case "allowSpawners" -> String.valueOf(allowSpawners);
            case "allowEntities" -> String.valueOf(allowEntities);
            case "allowBosses" -> String.valueOf(allowBosses);
            case "allowContainers" -> String.valueOf(allowContainers);
            case "preserveFacing" -> String.valueOf(preserveFacing);
            case "maxPayloadBytes" -> String.valueOf(maxPayloadBytes);
            case "cooldownTicks" -> String.valueOf(cooldownTicks);
            case "maxEntitiesPerChunk" -> String.valueOf(maxEntitiesPerChunk);
            case "consumeItemsInSurvival" -> String.valueOf(consumeItemsInSurvival);
            case "allowOverwriteBlocks" -> String.valueOf(allowOverwriteBlocks);
            case "allowSelfEmbedding" -> String.valueOf(allowSelfEmbedding);
            default -> "?";
        };
    }

    public synchronized String describeAll() {
        StringBuilder sb = new StringBuilder();
        for (String key : KEYS) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(key).append('=').append(describeValue(key));
        }
        return sb.toString();
    }

    public synchronized boolean isBooleanKey(String key) {
        return switch (key) {
            case "allowBedrock", "allowSpawners", "allowEntities", "allowBosses", "allowContainers",
                 "preserveFacing", "consumeItemsInSurvival", "allowOverwriteBlocks", "allowSelfEmbedding" -> true;
            default -> false;
        };
    }
}
