package io.github.realgrond.dimensionalworld.test;

import io.github.realgrond.dimensionalworld.common.block.PortalBlock;
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks;
import io.github.realgrond.dimensionalworld.common.world.DWPortalForcer;
import io.github.realgrond.dimensionalworld.common.world.DWPortalGeometry;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.BlockUtil;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Optional;

/**
 * Portal shape rules (an intact 4x5 ring around a lit 2x3 opening survives neighbour updates;
 * removing any ring block, corners included, clears the opening) .
 */
public final class PortalShapeGameTests {

    private static final BlockPos INNER = new BlockPos(3, 2, 3);

    @GameTest
    public void intactRingSurvivesNeighbourUpdatesX(GameTestHelper helper) {
        survives(helper, Direction.Axis.X);
    }

    @GameTest
    public void intactRingSurvivesNeighbourUpdatesZ(GameTestHelper helper) {
        survives(helper, Direction.Axis.Z);
    }

    @GameTest
    public void removingAnyRingBlockClearsOpeningX(GameTestHelper helper) {
        breaks(helper, Direction.Axis.X);
    }

    @GameTest
    public void removingAnyRingBlockClearsOpeningZ(GameTestHelper helper) {
        breaks(helper, Direction.Axis.Z);
    }

    private static void survives(GameTestHelper helper, Direction.Axis axis) {
        ServerLevel level = helper.getLevel();
        BlockPos bottomLeft = helper.absolutePos(INNER);
        light(helper, level, bottomLeft, axis);
        DWPortalGeometry geo = DWPortalGeometry.INSTANCE;

        // Shape updates from every ring and interior cell, in every direction.
        for (BlockPos p : geo.ring(bottomLeft, axis)) {
            level.getBlockState(p).updateNeighbourShapes(level, p, Block.UPDATE_ALL);
            level.updateNeighborsAt(p, level.getBlockState(p).getBlock());
        }
        for (BlockPos p : geo.interior(bottomLeft, axis)) {
            level.getBlockState(p).updateNeighbourShapes(level, p, Block.UPDATE_ALL);
        }
        // Blocks placed and removed in front of, behind, above and below every opening cell.
        Direction side = geo.along(axis).getClockWise();
        for (BlockPos p : geo.interior(bottomLeft, axis)) {
            for (BlockPos n : List.of(p.relative(side), p.relative(side.getOpposite()))) {
                level.setBlock(n, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(n, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
        assertLit(helper, level, bottomLeft, axis, "after neighbour updates");
        helper.succeed();
    }

    private static void breaks(GameTestHelper helper, Direction.Axis axis) {
        ServerLevel level = helper.getLevel();
        BlockPos bottomLeft = helper.absolutePos(INNER);
        DWPortalGeometry geo = DWPortalGeometry.INSTANCE;
        List<BlockPos> ring = geo.ring(bottomLeft, axis);
        helper.assertTrue(ring.size() == 14, "A ring should have 14 blocks, got " + ring.size());
        for (int i = 0; i < ring.size(); i++) {
            light(helper, level, bottomLeft, axis);
            BlockPos removed = ring.get(i);
            level.setBlock(removed, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            for (BlockPos p : geo.interior(bottomLeft, axis)) {
                BlockState st = level.getBlockState(p);
                helper.assertTrue(st.isAir(), "Removing ring block " + i + " at " + removed
                        + " (axis " + axis + ") should clear " + p + " but it is " + st);
            }
        }
        helper.succeed();
    }

    /** Builds a fresh ring around an empty opening and lights it through the Ender Gem path. */
    private static void light(GameTestHelper helper, ServerLevel level, BlockPos bottomLeft, Direction.Axis axis) {
        DWPortalGeometry geo = DWPortalGeometry.INSTANCE;
        for (BlockPos p : geo.interior(bottomLeft, axis)) {
            level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        for (BlockPos p : geo.ring(bottomLeft, axis)) {
            level.setBlock(p, DWBlocks.INSTANCE.getPORTAL_FRAME().defaultBlockState(), Block.UPDATE_ALL);
        }
        Optional<BlockUtil.FoundRectangle> lit = new DWPortalForcer(level).lightExistingFrameNear(bottomLeft);
        helper.assertTrue(lit.isPresent(), "A complete ring on axis " + axis + " should light");
        helper.assertTrue(lit.get().minCorner.equals(bottomLeft), "Lit opening should start at " + bottomLeft);
        assertLit(helper, level, bottomLeft, axis, "after lighting");
    }

    private static void assertLit(GameTestHelper helper, ServerLevel level, BlockPos bottomLeft, Direction.Axis axis, String when) {
        for (BlockPos p : DWPortalGeometry.INSTANCE.interior(bottomLeft, axis)) {
            BlockState st = level.getBlockState(p);
            helper.assertTrue(st.is(DWBlocks.INSTANCE.getPORTAL()) && st.getValue(PortalBlock.Companion.getAXIS()) == axis,
                    "Opening cell " + p + " should be lit on axis " + axis + " " + when + ", got " + st);
        }
    }
}
