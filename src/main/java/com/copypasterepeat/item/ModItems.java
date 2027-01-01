package com.copypasterepeat.item;

import com.copypasterepeat.wand.WandMode;
import java.util.List;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.CustomModelDataComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;

public final class ModItems {
    public static final String MOD_ID = "copy_paste_repeat";
    public static final Identifier WAND_ID = Identifier.of(MOD_ID, "copy_paste_wand");
    public static final RegistryKey<Item> WAND_KEY = RegistryKey.of(RegistryKeys.ITEM, WAND_ID);

    public static Item WAND;

    private ModItems() {
    }

    public static void register() {
        if (WAND != null) {
            return;
        }
        Item.Settings settings = new Item.Settings()
                .maxCount(1)
                .registryKey(WAND_KEY)
                .component(DataComponentTypes.CUSTOM_MODEL_DATA,
                        new CustomModelDataComponent(List.of(), List.of(), List.of(WandMode.COPY.modelKey()), List.of()));
        WAND = Registry.register(Registries.ITEM, WAND_KEY, new CopyPasteWandItem(settings));
    }

    public static boolean isWand(ItemStack stack) {
        return WAND != null && stack != null && !stack.isEmpty() && stack.isOf(WAND);
    }
}
