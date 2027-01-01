package com.copypasterepeat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.copypasterepeat.wand.FurnaceKeys;
import java.util.List;
import net.minecraft.nbt.NbtCompound;
import org.junit.jupiter.api.Test;

class FurnaceKeysTest {
    @Test
    void exactVerifiedFurnaceNbtKeysArePreserved() {
        assertEquals(List.of(
                "Items",
                "cooking_time_spent",
                "cooking_total_time",
                "lit_time_remaining",
                "lit_total_time",
                "RecipesUsed"
        ), FurnaceKeys.CORE_KEYS);
        assertEquals("CustomName", FurnaceKeys.CUSTOM_NAME);
        assertTrue(FurnaceKeys.OPTIONAL_KEYS.contains("CustomName"));
        assertTrue(FurnaceKeys.OPTIONAL_KEYS.contains("Lock"));
        assertTrue(FurnaceKeys.isFurnaceBlockEntityId("minecraft:furnace"));
        assertTrue(FurnaceKeys.isFurnaceBlockEntityId("minecraft:blast_furnace"));
        assertTrue(FurnaceKeys.isFurnaceBlockEntityId("minecraft:smoker"));
        assertFalse(FurnaceKeys.isFurnaceBlockEntityId("minecraft:chest"));
    }

    @Test
    void furnaceCoreKeyValidationDetectsMissingState() {
        NbtCompound nbt = new NbtCompound();
        for (String key : FurnaceKeys.CORE_KEYS) {
            if (key.equals(FurnaceKeys.ITEMS) || key.equals(FurnaceKeys.RECIPES_USED)) {
                nbt.put(key, new net.minecraft.nbt.NbtList());
            } else {
                nbt.putShort(key, (short) 0);
            }
        }
        assertTrue(FurnaceKeys.hasAllCoreKeys(nbt));
        nbt.remove("lit_time_remaining");
        assertFalse(FurnaceKeys.hasAllCoreKeys(nbt));
        assertEquals(List.of("lit_time_remaining"), FurnaceKeys.missingCoreKeys(nbt));
    }
}
