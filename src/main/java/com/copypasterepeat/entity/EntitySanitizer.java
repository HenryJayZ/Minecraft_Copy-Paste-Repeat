package com.copypasterepeat.entity;

import com.copypasterepeat.util.UuidRewrite;
import java.util.List;
import java.util.Set;
import net.minecraft.entity.Entity;
import net.minecraft.entity.Leashable;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

/**
 * Cleans copied entity NBT before storage and before spawning:
 * - strips UUIDs from the root and every passenger (fresh UUIDs are assigned on load)
 * - removes stale leash data (Leashable.LEASH_NBT_KEY = "leash")
 * - removes home_pos/home_radius, sleeping_pos, stale attacker references
 * - clears stale POI memories (home/job_site/potential_job_site/meeting_point/secondary_job_site)
 * - resets ender dragon phase (removes "DragonPhase")
 * Owner/trust references to the owning player are intentionally preserved.
 */
public final class EntitySanitizer {
    private static final int MAX_PASSENGER_DEPTH = 32;

    private static final List<String> STALE_MEMORY_KEYS = List.of(
            "minecraft:home",
            "minecraft:job_site",
            "minecraft:potential_job_site",
            "minecraft:meeting_point",
            "minecraft:secondary_job_site"
    );

    public static final Set<String> BOSS_IDS = Set.of(
            "minecraft:ender_dragon",
            "minecraft:wither",
            "minecraft:warden"
    );

    private EntitySanitizer() {
    }

    public static boolean isBossId(String id) {
        return id != null && BOSS_IDS.contains(id);
    }

    /** Returns a cleaned deep copy of saved entity NBT. */
    public static NbtCompound sanitizeForStorage(NbtCompound saved) {
        NbtCompound copy = saved.copy();
        sanitizeRecursive(copy, 0);
        return copy;
    }

    private static void sanitizeRecursive(NbtCompound entity, int depth) {
        if (entity == null || entity.isEmpty() || depth > MAX_PASSENGER_DEPTH) {
            return;
        }
        UuidRewrite.stripSingleEntityUuid(entity);
        entity.remove(Leashable.LEASH_NBT_KEY);
        entity.remove("home_pos");
        entity.remove("home_radius");
        entity.remove("hive_pos");
        entity.remove("flower_pos");
        entity.remove("sleeping_pos");
        entity.remove("last_hurt_by_player");
        entity.remove("last_hurt_by_player_memory_time");
        entity.remove("last_hurt_by_mob");
        entity.remove("ticks_since_last_hurt_by_mob");

        String id = entity.getString("id", "");
        if ("minecraft:ender_dragon".equals(id)) {
            entity.remove("DragonPhase");
        }

        NbtCompound brain = entity.getCompoundOrEmpty("Brain");
        if (!brain.isEmpty()) {
            NbtCompound memories = brain.getCompoundOrEmpty("memories");
            if (!memories.isEmpty()) {
                for (String stale : STALE_MEMORY_KEYS) {
                    memories.remove(stale);
                }
            }
        }

        NbtList passengers = entity.getListOrEmpty("Passengers");
        for (int i = 0; i < passengers.size(); i++) {
            NbtCompound passenger = passengers.getCompoundOrEmpty(i);
            if (!passenger.isEmpty()) {
                sanitizeRecursive(passenger, depth + 1);
            }
        }
    }

    /** Defensive post-load cleanup applied to the root and every passenger in LoadedEntityProcessor. */
    public static void postLoad(Entity entity) {
        if (entity == null) {
            return;
        }
        entity.setVelocity(Vec3d.ZERO);
        if (entity instanceof Leashable leashable && leashable.isLeashed()) {
            leashable.detachLeashWithoutDrop();
        }
    }

    /** Counts root + nested passengers in a saved entity compound. */
    public static int countEntities(NbtCompound root) {
        return UuidRewrite.countEntities(root);
    }

    /** Returns true if the root or any nested passenger is a gated boss entity. */
    public static boolean containsBoss(NbtCompound root) {
        return containsBossRecursive(root, 0);
    }

    private static boolean containsBossRecursive(NbtCompound entity, int depth) {
        if (entity == null || entity.isEmpty() || depth > MAX_PASSENGER_DEPTH) {
            return false;
        }
        if (isBossId(entity.getString("id", ""))) {
            return true;
        }
        NbtList passengers = entity.getListOrEmpty("Passengers");
        for (int i = 0; i < passengers.size(); i++) {
            NbtCompound passenger = passengers.getCompoundOrEmpty(i);
            if (!passenger.isEmpty() && containsBossRecursive(passenger, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    public static boolean containsEntityType(NbtCompound root, Identifier targetType) {
        return UuidRewrite.containsEntityId(root, targetType);
    }
}
