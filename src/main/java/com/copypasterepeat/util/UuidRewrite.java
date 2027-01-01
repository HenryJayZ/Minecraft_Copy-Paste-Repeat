package com.copypasterepeat.util;

import java.util.UUID;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.util.Identifier;

/**
 * Helpers for regenerating entity UUIDs across a root entity and all nested Passengers.
 *
 * Stored payloads never contain entity UUIDs; on spawn the LoadedEntityProcessor calls
 * {@link #freshUuid()} and {@code Entity.setUuid} for the root and every passenger.

 * Deliberately does NOT rewrite owner/trust fields (e.g. tamed animal "Owner"), because those reference
 * the owning player, not the copied entity itself.
 */
public final class UuidRewrite {
    private static final int MAX_PASSENGER_DEPTH = 32;

    private UuidRewrite() {
    }

    public static UUID freshUuid() {
        return UUID.randomUUID();
    }

    /** Removes the UUID key from a single entity compound. Returns true if one was removed. */
    public static boolean stripSingleEntityUuid(NbtCompound entity) {
        return entity != null && entity.remove("UUID") != null;
    }

    /** Recursively removes "UUID" from a root entity compound and every nested Passengers compound. */
    public static int stripEntityUuids(NbtCompound root) {
        return stripRecursive(root, 0);
    }

    private static int stripRecursive(NbtCompound entity, int depth) {
        if (entity == null || entity.isEmpty() || depth > MAX_PASSENGER_DEPTH) {
            return 0;
        }
        int removed = stripSingleEntityUuid(entity) ? 1 : 0;
        NbtList passengers = entity.getListOrEmpty("Passengers");
        for (int i = 0; i < passengers.size(); i++) {
            NbtCompound passenger = passengers.getCompoundOrEmpty(i);
            if (!passenger.isEmpty()) {
                removed += stripRecursive(passenger, depth + 1);
            }
        }
        return removed;
    }

    /** Counts the root entity plus every recursively nested passenger in a saved entity compound. */
    public static int countEntities(NbtCompound root) {
        return countRecursive(root, 0);
    }

    private static int countRecursive(NbtCompound entity, int depth) {
        if (entity == null || entity.isEmpty() || depth > MAX_PASSENGER_DEPTH) {
            return 0;
        }
        int count = 1;
        NbtList passengers = entity.getListOrEmpty("Passengers");
        for (int i = 0; i < passengers.size(); i++) {
            NbtCompound passenger = passengers.getCompoundOrEmpty(i);
            if (!passenger.isEmpty()) {
                count += countRecursive(passenger, depth + 1);
            }
        }
        return count;
    }

    /** Returns true if the root or any nested passenger has an "id" matching target. */
    public static boolean containsEntityId(NbtCompound root, Identifier target) {
        return target != null && containsIdRecursive(root, target.toString(), 0);
    }

    private static boolean containsIdRecursive(NbtCompound entity, String targetId, int depth) {
        if (entity == null || entity.isEmpty() || depth > MAX_PASSENGER_DEPTH) {
            return false;
        }
        if (targetId.equals(entity.getString("id", ""))) {
            return true;
        }
        NbtList passengers = entity.getListOrEmpty("Passengers");
        for (int i = 0; i < passengers.size(); i++) {
            NbtCompound passenger = passengers.getCompoundOrEmpty(i);
            if (!passenger.isEmpty() && containsIdRecursive(passenger, targetId, depth + 1)) {
                return true;
            }
        }
        return false;
    }
}
