package com.copypasterepeat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.copypasterepeat.util.UuidRewrite;
import java.util.UUID;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.util.Identifier;
import org.junit.jupiter.api.Test;

class UuidRewriteTest {
    @Test
    void stripsUuidsFromRootAndNestedPassengersButKeepsOwner() {
        NbtCompound root = new NbtCompound();
        root.putString("id", "minecraft:pig");
        root.putIntArray("UUID", new int[]{1, 2, 3, 4});
        root.putString("Owner", "player-owner-uuid");

        NbtCompound passenger = new NbtCompound();
        passenger.putString("id", "minecraft:chicken");
        passenger.putIntArray("UUID", new int[]{5, 6, 7, 8});
        NbtCompound nested = new NbtCompound();
        nested.putString("id", "minecraft:rabbit");
        nested.putIntArray("UUID", new int[]{9, 10, 11, 12});
        NbtList nestedList = new NbtList();
        nestedList.add(nested);
        passenger.put("Passengers", nestedList);
        NbtList passengers = new NbtList();
        passengers.add(passenger);
        root.put("Passengers", passengers);

        assertEquals(3, UuidRewrite.stripEntityUuids(root));
        assertFalse(root.contains("UUID"));
        assertEquals("player-owner-uuid", root.getString("Owner", ""));
        NbtCompound strippedPassenger = root.getListOrEmpty("Passengers").getCompoundOrEmpty(0);
        assertFalse(strippedPassenger.contains("UUID"));
        NbtCompound strippedNested = strippedPassenger.getListOrEmpty("Passengers").getCompoundOrEmpty(0);
        assertFalse(strippedNested.contains("UUID"));
        assertEquals("minecraft:rabbit", strippedNested.getString("id", ""));

        assertEquals(3, UuidRewrite.countEntities(root));
        assertTrue(UuidRewrite.containsEntityId(root, Identifier.of("minecraft", "rabbit")));
        assertFalse(UuidRewrite.containsEntityId(root, Identifier.of("minecraft", "cow")));
    }

    @Test
    void freshUuidsAreDistinct() {
        UUID a = UuidRewrite.freshUuid();
        UUID b = UuidRewrite.freshUuid();
        assertNotEquals(a, b);
        assertNotEquals(a.toString(), b.toString());
    }
}
