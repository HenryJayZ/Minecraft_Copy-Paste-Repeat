package com.copypasterepeat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.copypasterepeat.util.CompanionOffsets;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.Test;

class CompanionOffsetsTest {
    @Test
    void upperHalfCompanionIsAlwaysAbove() {
        assertEquals(new BlockPos(0, 1, 0), CompanionOffsets.upperHalfOffset());
        assertEquals(new BlockPos(0, 1, 0), CompanionOffsets.offset(CompanionOffsets.Kind.DOUBLE_HALF, Direction.WEST));
    }

    @Test
    void bedHeadCompanionFollowsFacingDirection() {
        assertEquals(new BlockPos(0, 0, -1), CompanionOffsets.bedHeadOffset(Direction.NORTH));
        assertEquals(new BlockPos(0, 0, 1), CompanionOffsets.bedHeadOffset(Direction.SOUTH));
        assertEquals(new BlockPos(1, 0, 0), CompanionOffsets.bedHeadOffset(Direction.EAST));
        assertEquals(new BlockPos(-1, 0, 0), CompanionOffsets.bedHeadOffset(Direction.WEST));
        // foot at target, head at target.offset(facing)
        BlockPos target = new BlockPos(10, 64, -5);
        assertEquals(new BlockPos(10, 64, -6), target.add(CompanionOffsets.bedHeadOffset(Direction.NORTH)));
    }

    @Test
    void noneKindHasZeroOffset() {
        assertEquals(BlockPos.ORIGIN, CompanionOffsets.offset(CompanionOffsets.Kind.NONE, Direction.UP));
    }
}
