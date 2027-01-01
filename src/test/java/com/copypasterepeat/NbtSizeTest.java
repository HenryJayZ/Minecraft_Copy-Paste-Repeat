package com.copypasterepeat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.copypasterepeat.util.NbtSize;
import net.minecraft.nbt.NbtCompound;
import org.junit.jupiter.api.Test;

class NbtSizeTest {
    @Test
    void smallPayloadIsMeasuredAndCapIsEnforced() {
        NbtCompound small = new NbtCompound();
        small.putString("hello", "world");
        long measured = NbtSize.measure(small, 10_000L);
        assertTrue(measured > 0L);
        assertTrue(measured < 10_000L);
        assertEquals(101L, NbtSize.measure(small, 100L));
        assertTrue(NbtSize.exceeds(small, 100L));
        assertFalse(NbtSize.exceeds(small, 10_000L));
    }

    @Test
    void defaultPayloadLimitRejectsOversizedCompound() {
        NbtCompound huge = new NbtCompound();
        huge.putString("payload", "x".repeat(200_000));
        assertTrue(NbtSize.exceeds(huge, 200_000L));
        assertEquals(200_001L, NbtSize.measure(huge, 200_000L));
    }
}
