package com.copypasterepeat.wand;

import java.util.List;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.CustomModelDataComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;

/**
 * Reads/writes all persistent wand state inside {@link DataComponentTypes#CUSTOM_DATA}.
 *
 * <pre>
 * root:
 *   cpr_version: int
 *   mode: "copy" | "paste_block" | "paste_entity"
 *   block:  { state, blockId, blockEntity?, displayName, summary, sizeBytes, doubleChest? }
 *   entity: { entityType, nbt, displayName, summary, width, height, passengerCount, sizeBytes }
 * </pre>
 *
 * The inactive payload is kept when copying the other kind, allowing /cpr mode to switch back;
 * /cpr clear and Shift+Right-Click air clear both payloads.
 */
public final class WandData {
    public static final int DATA_VERSION = 1;

    public static final String KEY_VERSION = "cpr_version";
    public static final String KEY_MODE = "mode";
    public static final String KEY_BLOCK = "block";
    public static final String KEY_ENTITY = "entity";

    public static final String BLOCK_STATE = "state";
    public static final String BLOCK_ID = "blockId";
    public static final String BLOCK_ENTITY = "blockEntity";
    public static final String BLOCK_DOUBLE_CHEST = "doubleChest";

    public static final String ENTITY_TYPE = "entityType";
    public static final String ENTITY_NBT = "nbt";
    public static final String ENTITY_WIDTH = "width";
    public static final String ENTITY_HEIGHT = "height";
    public static final String ENTITY_PASSENGER_COUNT = "passengerCount";

    public static final String DISPLAY_NAME = "displayName";
    public static final String SUMMARY = "summary";
    public static final String SIZE_BYTES = "sizeBytes";

    private WandData() {
    }

    public static NbtCompound getRoot(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return new NbtCompound();
        }
        NbtComponent component = stack.get(DataComponentTypes.CUSTOM_DATA);
        return component == null ? new NbtCompound() : component.copyNbt();
    }

    public static WandMode getMode(ItemStack stack) {
        NbtCompound root = getRoot(stack);
        WandMode declared = WandMode.fromId(root.getString(KEY_MODE, WandMode.COPY.id()));
        boolean hasBlock = root.getCompound(KEY_BLOCK).filter(c -> !c.isEmpty()).isPresent();
        boolean hasEntity = root.getCompound(KEY_ENTITY).filter(c -> !c.isEmpty()).isPresent();
        if (declared == WandMode.PASTE_BLOCK && !hasBlock) {
            return hasEntity ? WandMode.PASTE_ENTITY : WandMode.COPY;
        }
        if (declared == WandMode.PASTE_ENTITY && !hasEntity) {
            return hasBlock ? WandMode.PASTE_BLOCK : WandMode.COPY;
        }
        if (declared == WandMode.COPY) {
            if (hasBlock && !hasEntity) {
                return WandMode.COPY;
            }
            if (hasEntity && !hasBlock) {
                return WandMode.COPY;
            }
        }
        return declared;
    }

    public static NbtCompound getBlockPayload(ItemStack stack) {
        return getRoot(stack).getCompound(KEY_BLOCK).filter(c -> !c.isEmpty()).map(NbtCompound::copy).orElse(null);
    }

    public static NbtCompound getEntityPayload(ItemStack stack) {
        return getRoot(stack).getCompound(KEY_ENTITY).filter(c -> !c.isEmpty()).map(NbtCompound::copy).orElse(null);
    }

    public static NbtCompound getActivePayload(ItemStack stack) {
        return switch (getMode(stack)) {
            case PASTE_BLOCK -> getBlockPayload(stack);
            case PASTE_ENTITY -> getEntityPayload(stack);
            case COPY -> null;
        };
    }

    public static boolean hasBlockPayload(ItemStack stack) {
        return getBlockPayload(stack) != null;
    }

    public static boolean hasEntityPayload(ItemStack stack) {
        return getEntityPayload(stack) != null;
    }

    /** Stores a copied block payload and switches the wand to PASTE_BLOCK. Any entity payload is kept. */
    public static void setBlockPayload(ItemStack stack, NbtCompound payload) {
        NbtCompound root = getRoot(stack);
        root.putInt(KEY_VERSION, DATA_VERSION);
        root.putString(KEY_MODE, WandMode.PASTE_BLOCK.id());
        root.put(KEY_BLOCK, payload.copy());
        writeRoot(stack, root, WandMode.PASTE_BLOCK);
    }

    /** Stores a copied entity payload and switches the wand to PASTE_ENTITY. Any block payload is kept. */
    public static void setEntityPayload(ItemStack stack, NbtCompound payload) {
        NbtCompound root = getRoot(stack);
        root.putInt(KEY_VERSION, DATA_VERSION);
        root.putString(KEY_MODE, WandMode.PASTE_ENTITY.id());
        root.put(KEY_ENTITY, payload.copy());
        writeRoot(stack, root, WandMode.PASTE_ENTITY);
    }

    /**
     * Switches the active mode. {@link WandMode#COPY} clears all stored payloads; paste modes require
     * their corresponding payload to exist.
     */
    public static boolean setMode(ItemStack stack, WandMode mode) {
        if (mode == WandMode.COPY) {
            clearWand(stack);
            return true;
        }
        NbtCompound root = getRoot(stack);
        if (mode == WandMode.PASTE_BLOCK && root.getCompound(KEY_BLOCK).filter(c -> !c.isEmpty()).isEmpty()) {
            return false;
        }
        if (mode == WandMode.PASTE_ENTITY && root.getCompound(KEY_ENTITY).filter(c -> !c.isEmpty()).isEmpty()) {
            return false;
        }
        root.putInt(KEY_VERSION, DATA_VERSION);
        root.putString(KEY_MODE, mode.id());
        writeRoot(stack, root, mode);
        return true;
    }

    /** Clears every payload and resets the item model to the COPY texture. */
    public static void clearWand(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        stack.remove(DataComponentTypes.CUSTOM_DATA);
        applyModel(stack, WandMode.COPY);
    }

    /** Ensures a freshly created or legacy wand has a valid custom_model_data string. */
    public static void ensureModel(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        WandMode mode = getMode(stack);
        CustomModelDataComponent cmd = stack.get(DataComponentTypes.CUSTOM_MODEL_DATA);
        if (cmd == null || cmd.strings().isEmpty() || !mode.modelKey().equals(cmd.getString(0))) {
            applyModel(stack, mode);
        }
    }

    public static int getPayloadSizeBytes(NbtCompound payload) {
        return payload == null ? 0 : Math.max(0, payload.getInt(SIZE_BYTES, 0));
    }

    private static void writeRoot(ItemStack stack, NbtCompound root, WandMode mode) {
        if (root.isEmpty()) {
            stack.remove(DataComponentTypes.CUSTOM_DATA);
        } else {
            stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(root));
        }
        applyModel(stack, mode);
    }

    private static void applyModel(ItemStack stack, WandMode mode) {
        stack.set(DataComponentTypes.CUSTOM_MODEL_DATA,
                new CustomModelDataComponent(List.of(), List.of(), List.of(mode.modelKey()), List.of()));
    }
}
