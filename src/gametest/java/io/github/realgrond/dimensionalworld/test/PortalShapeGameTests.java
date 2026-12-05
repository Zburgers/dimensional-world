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
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.Optional;

/**
 * Portal shape rules (an intact 4x5 ring around a lit 2x3 opening survives neighbour updates;
 * removing any ring block, corners included, clears the opening) and forced-exit safety.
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

    /**
     * Fills a column of stone from getMinY() to the logical top around the target, so the upstream
     * spiral finds no site, then checks the fallback builds a ring inside the bounds with a cleared
     * pocket: a player-sized box fits in the opening and in the lanes in front and behind, each with
     * a sturdy floor.
     */
    @GameTest(maxTicks = 400)
    public void forcedExitInSolidStoneLeavesWalkableLanes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        int minY = level.getMinY();
        int topY = Math.min(level.getMaxY(), level.getMinY() + level.getLogicalHeight() - 1);
        BlockPos base = new BlockPos(20_000, 40, 20_000);
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = base.getX() - 21; x <= base.getX() + 21; x++) {
            for (int z = base.getZ() - 21; z <= base.getZ() + 21; z++) {
                for (int y = minY; y <= topY; y++) {
                    level.setBlock(m.set(x, y, z), stone, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            }
        }

        for (Direction.Axis axis : new Direction.Axis[]{Direction.Axis.X, Direction.Axis.Z}) {
            BlockPos target = axis == Direction.Axis.X ? base : base.offset(0, 60, 0);
            Optional<BlockUtil.FoundRectangle> created = new DWPortalForcer(level).createPortal(target, axis);
            helper.assertTrue(created.isPresent(), "createPortal should find a fallback site in solid stone (" + axis + ")");
            BlockPos bottomLeft = created.get().minCorner;
            DWPortalGeometry geo = DWPortalGeometry.INSTANCE;
            for (BlockPos p : geo.ring(bottomLeft, axis)) {
                helper.assertTrue(level.getBlockState(p).is(DWBlocks.INSTANCE.getPORTAL_FRAME()), "Ring block missing at " + p);
                helper.assertTrue(p.getY() >= minY && p.getY() <= topY, "Ring block outside height bounds at " + p);
                helper.assertTrue(level.getWorldBorder().isWithinBounds(p), "Ring block outside the border at " + p);
            }
            assertLit(helper, level, bottomLeft, axis, "after createPortal");

            Direction along = geo.along(axis);
            Direction side = along.getClockWise();
            for (int s = -1; s <= 1; s++) {
                for (int a = 0; a < 2; a++) {
                    BlockPos feet = bottomLeft.relative(along, a).relative(side, s);
                    BlockPos floor = feet.below();
                    helper.assertTrue(level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP),
                            "Floor at " + floor + " should be sturdy (axis " + axis + ", side " + s + ")");
                    AABB box = new AABB(feet.getX() + 0.2, feet.getY(), feet.getZ() + 0.2,
                            feet.getX() + 0.8, feet.getY() + 1.8, feet.getZ() + 0.8);
                    helper.assertTrue(level.noCollision(box),
                            "A player-sized box should fit at " + feet + " (axis " + axis + ", side " + s + ")");
                }
            }
        }
        helper.succeed();
    }
}
