package com.copypasterepeat.util;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;

/**
 * NBT payload size checks. Uses the verified 1.21.11 {@link NbtElement#getSizeInBytes()} accounting
 * and caps the returned value at {@code cap + 1} so callers can cheaply test {@code > cap}.
 */
public final class NbtSize {
    private NbtSize() {
    }

    public static long measure(NbtElement element, long cap) {
        if (element == null) {
            return 0L;
        }
        long size = Integer.toUnsignedLong(element.getSizeInBytes());
        if (size > cap) {
            return cap == Long.MAX_VALUE ? cap : cap + 1L;
        }
        return size;
    }

    public static long measure(NbtCompound compound, long cap) {
        return measure((NbtElement) compound, cap);
    }

    public static boolean exceeds(NbtCompound compound, long cap) {
        return measure(compound, cap) > cap;
    }
}
