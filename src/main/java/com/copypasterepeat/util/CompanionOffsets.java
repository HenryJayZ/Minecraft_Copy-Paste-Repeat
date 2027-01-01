package com.copypasterepeat.util;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

/**
 * Companion offsets for two-block placements.
 * - DOUBLE_HALF (doors, tall plants, tall seagrass, small dripleaf, pitcher crop): upper half is always +Y.
 * - BED: foot at target, head at target + facing (BedBlock.getDirectionTowardsOtherPart).
 */
public final class CompanionOffsets {
    public enum Kind {
        NONE,
        DOUBLE_HALF,
        BED
    }

    private CompanionOffsets() {
    }

    public static BlockPos offset(Kind kind, Direction facing) {
        return switch (kind) {
            case NONE -> new BlockPos(0, 0, 0);
            case DOUBLE_HALF -> new BlockPos(0, 1, 0);
            case BED -> facing == null
                    ? new BlockPos(0, 0, 0)
                    : new BlockPos(facing.getOffsetX(), 0, facing.getOffsetZ());
        };
    }

    public static BlockPos upperHalfOffset() {
        return offset(Kind.DOUBLE_HALF, Direction.NORTH);
    }

    public static BlockPos bedHeadOffset(Direction facing) {
        return offset(Kind.BED, facing);
    }
}
