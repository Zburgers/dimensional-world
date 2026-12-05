package io.github.realgrond.dimensionalworld.test;

import io.github.realgrond.dimensionalworld.common.registries.DWBlocks;
import io.github.realgrond.dimensionalworld.common.registries.DWDimensions;
import io.github.realgrond.dimensionalworld.common.registries.DWItems;
import io.github.realgrond.dimensionalworld.common.world.DWPortalForcer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.Optional;

/**
 * Server-side checks: registration, the mining dimension's generated layers, and portal lighting
 * from a hand-built frame. Travel and persistence are covered by DimensionalWorldClientTests.
 */
public final class DimensionalWorldGameTests {

    @GameTest
    public void contentIsRegistered(GameTestHelper helper) {
        helper.assertTrue("dimensionalworld:portal".equals(String.valueOf(BuiltInRegistries.BLOCK.getKey(DWBlocks.INSTANCE.getPORTAL()))),
                "Portal block should be registered as dimensionalworld:portal");
        helper.assertTrue("dimensionalworld:portal_frame".equals(String.valueOf(BuiltInRegistries.BLOCK.getKey(DWBlocks.INSTANCE.getPORTAL_FRAME()))),
                "Portal frame block should be registered as dimensionalworld:portal_frame");
        helper.assertTrue("dimensionalworld:artifact_endergem".equals(String.valueOf(BuiltInRegistries.ITEM.getKey(DWItems.INSTANCE.getARTIFACT_ENDERGEM()))),
                "Ender Gem item should be registered as dimensionalworld:artifact_endergem");
        helper.assertTrue("dimensionalworld:portal_frame".equals(String.valueOf(BuiltInRegistries.ITEM.getKey(DWItems.INSTANCE.getPORTAL_FRAME()))),
                "Portal frame item should be registered as dimensionalworld:portal_frame");
        helper.succeed();
    }

    /**
     * The GameTest server's "Test Level" does not instantiate datapack dimensions (only the three
     * vanilla levels are saved), so only the dimension type is checked here. The loaded dimension,
     * its terrain and travel are verified in DimensionalWorldClientTests, which runs in a real
     * singleplayer world, and the dedicated-server boot is checked separately.
     */
    @GameTest
    public void miningDimensionTypeIsInDatapackRegistry(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().registryAccess().lookupOrThrow(Registries.DIMENSION_TYPE)
                        .get(DWDimensions.INSTANCE.getDIMENSION_TYPE()).isPresent(),
                "Mining dimension type should be present in the datapack registry");
        helper.succeed();
    }

    @GameTest
    public void frameWithAllBricksLightsInterior(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos inner = new BlockPos(3, 2, 3);
        buildFrame(helper, level, inner, DWBlocks.INSTANCE.getPORTAL_FRAME().defaultBlockState());

        Optional<?> lit = new DWPortalForcer(level).lightExistingFrameNear(helper.absolutePos(inner));
        helper.assertTrue(lit.isPresent(), "A complete portal frame should light");
        for (int ix = 0; ix <= 1; ix++) {
            for (int iy = 0; iy <= 2; iy++) {
                BlockState st = level.getBlockState(helper.absolutePos(inner.offset(ix, iy, 0)));
                helper.assertTrue(st.is(DWBlocks.INSTANCE.getPORTAL()),
                        "Interior cell (" + ix + "," + iy + ") should be dimensionalworld:portal");
                helper.assertTrue(st.getValue(BlockStateProperties.HORIZONTAL_AXIS) == Direction.Axis.X,
                        "Interior portal should use the X axis for this frame");
            }
        }
        helper.succeed();
    }

    @GameTest
    public void frameWithForeignBlockDoesNotLight(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos inner = new BlockPos(3, 2, 3);
        buildFrame(helper, level, inner, DWBlocks.INSTANCE.getPORTAL_FRAME().defaultBlockState());
        // Replace one border block with plain stone; the frame must no longer be accepted.
        level.setBlock(helper.absolutePos(inner.offset(-1, 1, 0)), Blocks.STONE.defaultBlockState(), 3);

        Optional<?> lit = new DWPortalForcer(level).lightExistingFrameNear(helper.absolutePos(inner));
        helper.assertTrue(lit.isEmpty(), "A frame with a non-portal-frame border block should not light");
        helper.assertTrue(!level.getBlockState(helper.absolutePos(inner)).is(DWBlocks.INSTANCE.getPORTAL()),
                "Interior should stay unlit when the frame is invalid");
        helper.succeed();
    }

    /** Builds the 4x5 border used by lightExistingFrameNear for the X axis, with bottom-left interior at inner. */
    private static void buildFrame(GameTestHelper helper, ServerLevel level, BlockPos inner, BlockState border) {
        for (int dy = -1; dy <= 3; dy++) {
            for (int dx = -1; dx <= 2; dx++) {
                boolean onBorder = dy == -1 || dy == 3 || dx == -1 || dx == 2;
                if (onBorder) {
                    level.setBlock(helper.absolutePos(inner.offset(dx, dy, 0)), border, 3);
                }
            }
        }
    }
}
