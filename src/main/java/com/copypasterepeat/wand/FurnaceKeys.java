package com.copypasterepeat.wand;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.NbtCompound;

/**
 * Exact 1.21.11 AbstractFurnaceBlockEntity NBT keys verified in Yarn sources.
 * Used for validation and covered by unit tests so a future mapping update cannot silently drop state.
 */
public final class FurnaceKeys {
    private FurnaceKeys() {
    }

    public static final String ITEMS = "Items";
    public static final String COOKING_TIME_SPENT = "cooking_time_spent";
    public static final String COOKING_TOTAL_TIME = "cooking_total_time";
    public static final String LIT_TIME_REMAINING = "lit_time_remaining";
    public static final String LIT_TOTAL_TIME = "lit_total_time";
    public static final String RECIPES_USED = "RecipesUsed";
    public static final String CUSTOM_NAME = "CustomName";

    /** Always written by AbstractFurnaceBlockEntity.writeData (even when default/empty). */
    public static final List<String> CORE_KEYS = List.of(
            ITEMS,
            COOKING_TIME_SPENT,
            COOKING_TOTAL_TIME,
            LIT_TIME_REMAINING,
            LIT_TOTAL_TIME,
            RECIPES_USED
    );

    /** Additional keys preserved when present by LockableContainerBlockEntity / BlockEntity / components. */
    public static final List<String> OPTIONAL_KEYS = List.of(
            CUSTOM_NAME,
            "Lock",
            "components",
            "id"
    );

    /** Block entity type IDs covered by the furnace preservation checks. */
    public static final List<String> FURNACE_BLOCK_ENTITY_IDS = List.of(
            "minecraft:furnace",
            "minecraft:blast_furnace",
            "minecraft:smoker"
    );

    public static boolean isFurnaceBlockEntityId(String id) {
        return id != null && FURNACE_BLOCK_ENTITY_IDS.contains(id);
    }

    public static boolean isCoreKey(String key) {
        return CORE_KEYS.contains(key);
    }

    public static List<String> missingCoreKeys(NbtCompound nbt) {
        List<String> missing = new ArrayList<>();
        if (nbt == null) {
            missing.addAll(CORE_KEYS);
            return missing;
        }
        for (String key : CORE_KEYS) {
            if (!nbt.contains(key)) {
                missing.add(key);
            }
        }
        return missing;
    }

    public static boolean hasAllCoreKeys(NbtCompound nbt) {
        return missingCoreKeys(nbt).isEmpty();
    }
}
