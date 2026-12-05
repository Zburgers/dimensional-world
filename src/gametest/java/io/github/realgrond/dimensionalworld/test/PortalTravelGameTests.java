package io.github.realgrond.dimensionalworld.test;

import io.github.realgrond.dimensionalworld.common.block.PortalBlock;
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks;
import io.github.realgrond.dimensionalworld.common.registries.DWPoi;
import io.github.realgrond.dimensionalworld.common.world.DWPortalForcer;
import io.github.realgrond.dimensionalworld.common.world.DWPortalGeometry;
import io.github.realgrond.dimensionalworld.common.world.DWTravel;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.BlockUtil;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Exit selection and forced-exit safety:
 * - exits are rejected when the arrival box would be outside the destination world border (finding 1);
 * - forced placement plans first, never replaces block entities or unbreakable blocks, and a
 *   cancelled travel changes nothing (finding 2);
 * - portal cells resist fluids, and fluids next to a cleared cell are sealed (finding 3);
 * - existing exits come from the POI index, including portals missing from stored POI data (finding 4);
 * - the whole riding group must fit the exit (finding 5).
 *
 * The GameTest server has no Dimensional World dimension, so travel targets the test level, far from
 * the test structures (each test uses its own area, more than 128 blocks from any other), with an
 * injected world border where a test needs one. The flat test world's ground is at y = -61.
 */
public final class PortalTravelGameTests {

    private static final int GROUND = -60;
    private static final Direction.Axis X = Direction.Axis.X;
    private static final Direction.Axis Z = Direction.Axis.Z;
    private static final int POI_DELAY = 5;

    // ---------------------------------------------------------------- finding 1: world border

    @GameTest
    public void existingExitOutsideBorderIsSkipped(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos near = new BlockPos(45_000, GROUND, 45_000);
        BlockPos far = near.offset(0, 0, -20);
        buildLitPortal(helper, level, near, X);
        buildLitPortal(helper, level, far, X);
        Zombie zombie = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(1, 2, 1));
        BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 1));
        // Block changes reach the POI index through a queued server task: look up a few ticks later.
        helper.runAfterDelay(POI_DELAY, () -> {
            // With the level's own border the closest exit is used.
            TeleportTransition open = DWTravel.findExit(level, level.getWorldBorder(), zombie, origin, near);
            helper.assertTrue(open != null && inOpening(open.position(), near, X),
                    "Without a border problem the closest exit at " + near + " should be used, got " + describe(open));

            // The closest exit's cells are inside this border (z < near.z + 0.1), but an arriving body
            // (z from near.z + 0.2) would not be.
            WorldBorder border = new WorldBorder();
            border.setCenter(near.getX(), near.getZ() + 0.1 - 100.0);
            border.setSize(200.0);
            helper.assertTrue(border.isWithinBounds(near), "Precondition: the closest exit's cells are inside the border");

            Map<BlockPos, BlockState> before = snapshot(level, near.offset(-12, -4, -30), near.offset(12, 10, 12));
            TeleportTransition t = DWTravel.findExit(level, border, zombie, origin, near);
            helper.assertTrue(t != null, "The farther exit inside the border should be used");
            helper.assertTrue(inOpening(t.position(), far, X), "Arrival should be in the exit at " + far + ", got " + t.position());
            AABB box = zombie.getDimensions(zombie.getPose()).makeBoundingBox(t.position());
            helper.assertTrue(border.isWithinBounds(box), "Arrival box " + box + " should be inside the border");
            assertUnchanged(helper, level, before, "choosing an existing exit");
            helper.succeed();
        });
    }

    @GameTest
    public void noExitInsideBorderCancelsTravelWithoutEdits(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos exit = new BlockPos(46_000, GROUND, 46_000);
        buildLitPortal(helper, level, exit, X);
        Zombie zombie = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(1, 2, 1));
        BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 1));
        // Block changes reach the POI index through a queued server task: look up a few ticks later.
        helper.runAfterDelay(POI_DELAY, () -> {
            // 3.5 blocks wide: the exit's cells are inside, an arriving body is not, and no new
            // 4-block ring fits on either axis.
            WorldBorder border = new WorldBorder();
            border.setCenter(exit.getX() + 1.0, exit.getZ() - 1.0);
            border.setSize(3.5);
            helper.assertTrue(border.isWithinBounds(exit), "Precondition: the exit's cells are inside the border");

            Map<BlockPos, BlockState> before = snapshot(level, exit.offset(-20, -4, -20), exit.offset(20, 10, 20));
            TeleportTransition t = DWTravel.findExit(level, border, zombie, origin, exit);
            helper.assertTrue(t == null, "No exit fits inside the border, travel should be cancelled, got " + describe(t));
            assertUnchanged(helper, level, before, "a cancelled travel");
            helper.succeed();
        });
    }

    // ------------------------------------------------- finding 2: plan first, protect blocks

    @GameTest(maxTicks = 400)
    public void fallbackPocketSkipsBlockEntitiesAndBedrock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = new BlockPos(47_000, 40, 47_000);
        fillStone(level, base);

        // The first fallback site is base - along(axis); its pocket includes the cell beside the
        // opening's first column (side +1, feet height). Put a barrel there for X, bedrock for Z.
        for (Direction.Axis axis : new Direction.Axis[]{X, Z}) {
            BlockPos target = axis == X ? base : base.offset(0, 60, 0);
            Direction along = DWPortalGeometry.INSTANCE.along(axis);
            BlockPos firstSite = target.relative(along.getOpposite());
            BlockPos guarded = firstSite.relative(along.getClockWise());
            if (axis == X) {
                level.setBlock(guarded, Blocks.BARREL.defaultBlockState(), Block.UPDATE_ALL);
                ((BarrelBlockEntity) level.getBlockEntity(guarded)).setItem(0, new ItemStack(Items.DIAMOND, 7));
            } else {
                level.setBlock(guarded, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_ALL);
            }

            Optional<BlockUtil.FoundRectangle> created = new DWPortalForcer(level).createPortal(target, axis);
            helper.assertTrue(created.isPresent(), "A fallback site next to the protected block should be used (" + axis + ")");
            BlockPos bottomLeft = created.get().minCorner;
            helper.assertTrue(!bottomLeft.equals(firstSite), "The site whose pocket includes " + guarded + " should be skipped (" + axis + ")");
            assertLitWithLanes(helper, level, bottomLeft, axis, -1, 1);
            if (axis == X) {
                helper.assertTrue(level.getBlockEntity(guarded) instanceof BarrelBlockEntity barrel
                                && barrel.getItem(0).is(Items.DIAMOND) && barrel.getItem(0).getCount() == 7,
                        "The barrel and its 7 diamonds at " + guarded + " should be untouched");
            } else {
                helper.assertTrue(level.getBlockState(guarded).is(Blocks.BEDROCK), "Bedrock at " + guarded + " should be untouched");
            }
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 400)
    public void clearedLaneSkipsBlockEntity(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos site = new BlockPos(48_000, 40, 48_000);
        fillStone(level, site);
        Direction along = DWPortalGeometry.INSTANCE.along(X);
        Direction side = along.getClockWise();
        // A one-block-thick 4x4 slot: room for the ring only, no lane on either side.
        for (int a = -1; a <= 2; a++) {
            for (int h = 0; h <= 3; h++) {
                level.setBlock(site.relative(along, a).above(h), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
        // The first lane option (side -1) would clear this barrel.
        BlockPos guarded = site.relative(side, -1);
        level.setBlock(guarded, Blocks.BARREL.defaultBlockState(), Block.UPDATE_ALL);
        ((BarrelBlockEntity) level.getBlockEntity(guarded)).setItem(0, new ItemStack(Items.DIAMOND, 7));

        Optional<BlockUtil.FoundRectangle> created = new DWPortalForcer(level).createPortal(site, X);
        helper.assertTrue(created.isPresent() && created.get().minCorner.equals(site),
                "The slot at " + site + " should be used, got " + created.map(r -> r.minCorner.toString()).orElse("nothing"));
        helper.assertTrue(level.getBlockEntity(guarded) instanceof BarrelBlockEntity barrel
                        && barrel.getItem(0).is(Items.DIAMOND) && barrel.getItem(0).getCount() == 7,
                "The barrel and its 7 diamonds at " + guarded + " should be untouched");
        assertLitWithLanes(helper, level, site, X, 1);
        helper.succeed();
    }

    // ------------------------------------------------------------------- finding 3: fluids

    @GameTest(maxTicks = 200)
    public void litPortalHoldsBackWaterAndLava(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos bottomLeft = helper.absolutePos(new BlockPos(3, 2, 3));
        buildLitPortal(helper, level, bottomLeft, X);
        Direction side = DWPortalGeometry.INSTANCE.along(X).getClockWise();
        // Water sources in front of the bottom row, lava sources behind the middle row.
        for (int a = 0; a < 2; a++) {
            BlockPos cell = bottomLeft.relative(DWPortalGeometry.INSTANCE.along(X), a);
            level.setBlock(cell.relative(side), Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(cell.above().relative(side.getOpposite()), Blocks.LAVA.defaultBlockState(), Block.UPDATE_ALL);
        }
        // Control: the same water reaches the open cell beside it, so fluid ticks did run.
        BlockPos control = bottomLeft.relative(side).relative(DWPortalGeometry.INSTANCE.along(X), 2);
        helper.runAfterDelay(80, () -> {
            helper.assertTrue(!level.getFluidState(control).isEmpty(), "Control: water should have flowed to " + control);
            assertLit(helper, level, bottomLeft, X, "with water and lava next to it");
            helper.succeed();
        });
    }

    @GameTest(maxTicks = 400)
    public void forcedExitSealsAdjacentFluids(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // x and z are mid-chunk, so the whole pocket is in one chunk.
        BlockPos base = new BlockPos(49_000, 40, 49_000);
        fillStone(level, base);
        Direction along = DWPortalGeometry.INSTANCE.along(X);
        Direction side = along.getClockWise();
        BlockPos site = base.relative(along.getOpposite()); // the first fallback site

        // Next to cells the pocket clears: water above the side +1 lane, lava above the side -1
        // lane, water beyond the end of the side +1 lane, sand above the side -1 lane.
        BlockPos waterAbove = site.relative(side, 1).above(3);
        BlockPos lavaAbove = site.relative(side, -1).relative(along, 1).above(3);
        BlockPos waterBeside = site.relative(side, 1).relative(along, 2);
        BlockPos sandAbove = site.relative(side, -1).above(3);
        // More water behind the seals, which would flood the lanes through any gap.
        BlockPos waterBehind = waterAbove.above();
        BlockPos waterBesideBehind = waterBeside.relative(along);
        for (BlockPos p : List.of(waterAbove, waterBeside, waterBehind, waterBesideBehind)) {
            level.setBlock(p, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
        }
        level.setBlock(lavaAbove, Blocks.LAVA.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(sandAbove, Blocks.SAND.defaultBlockState(), Block.UPDATE_ALL);
        // Control cavity in the same chunk: water must reach the air cell, proving fluids tick here.
        BlockPos controlWater = site.relative(side, -4).above(6);
        BlockPos controlAir = controlWater.below();
        level.setBlock(controlWater, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(controlAir, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);

        int cx = SectionPos.blockToSectionCoord(site.getX());
        int cz = SectionPos.blockToSectionCoord(site.getZ());
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) level.setChunkForced(cx + dx, cz + dz, true);

        Optional<BlockUtil.FoundRectangle> created = new DWPortalForcer(level).createPortal(base, X);
        helper.assertTrue(created.isPresent() && created.get().minCorner.equals(site),
                "The first fallback site " + site + " should be used, got " + created.map(r -> r.minCorner.toString()).orElse("nothing"));
        for (BlockPos p : List.of(waterAbove, lavaAbove, waterBeside, sandAbove)) {
            helper.assertTrue(level.getBlockState(p).is(DWBlocks.INSTANCE.getPORTAL_FRAME()),
                    "The fluid or falling block at " + p + " should be sealed with a frame, got " + level.getBlockState(p));
        }
        for (BlockPos cell : pocketAir(site, X)) {
            for (Direction d : Direction.values()) {
                helper.assertTrue(level.getFluidState(cell.relative(d)).isEmpty(),
                        "Cleared cell " + cell + " should have no fluid next to it (" + d + ")");
            }
        }

        helper.runAfterDelay(100, () -> {
            try {
                helper.assertTrue(!level.getFluidState(controlAir).isEmpty(), "Control: water should have flowed into " + controlAir);
                helper.assertTrue(level.getFluidState(waterBehind).isSource(), "The water behind the seal should still be there");
                assertLitWithLanes(helper, level, site, X, -1, 1);
                for (BlockPos cell : pocketAir(site, X)) {
                    helper.assertTrue(level.getFluidState(cell).isEmpty() && level.getBlockState(cell).isAir(),
                            "Lane cell " + cell + " should still be dry air, got " + level.getBlockState(cell));
                }
            } finally {
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) level.setChunkForced(cx + dx, cz + dz, false);
            }
            helper.succeed();
        });
    }

    // ----------------------------------------------------------------- finding 4: POI lookup

    @GameTest
    public void exitLookupUsesPoiIndex(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos exit = new BlockPos(50_000 + 4, GROUND, 50_000 + 4);
        buildLitPortal(helper, level, exit, X);
        // Block changes reach the POI index through a queued server task: look up a few ticks later.
        helper.runAfterDelay(POI_DELAY, () -> {
            PoiManager poi = level.getPoiManager();
            for (BlockPos p : DWPortalGeometry.INSTANCE.interior(exit, X)) {
                helper.assertTrue(poi.existsAtPosition(DWPoi.INSTANCE.getPORTAL_KEY(), p), "Portal cell " + p + " should be a DW portal POI");
            }
            DWPortalForcer forcer = new DWPortalForcer(level);
            helper.assertTrue(forcer.findPortalsNear(exit.offset(100, 0, -100)).contains(exit),
                    "An exit 100 blocks away on both axes should be found (128-block square)");
            helper.assertTrue(forcer.findPortalsNear(exit.offset(200, 0, 0)).isEmpty(),
                    "An exit 200 blocks away should not be found");
            helper.succeed();
        });
    }

    @GameTest
    public void poiHealIndexesPortalsMissingFromStoredData(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // Mid-chunk and mid-section, so all six cells are in one section.
        BlockPos exit = new BlockPos(51_000 + 4, GROUND, 51_000 + 4);
        // Keep the chunk loaded: reloading it from disk would run the same section check (and the
        // heal) before this test calls it.
        int cx = SectionPos.blockToSectionCoord(exit.getX());
        int cz = SectionPos.blockToSectionCoord(exit.getZ());
        level.setChunkForced(cx, cz, true);
        buildLitPortal(helper, level, exit, X);
        // Block changes reach the POI index through a queued server task: look up a few ticks later.
        helper.runAfterDelay(POI_DELAY, () -> {
            PoiManager poi = level.getPoiManager();
            DWPortalForcer forcer = new DWPortalForcer(level);

            // A section stored as valid without DW records, like one saved before the DW POI type existed.
            for (BlockPos p : DWPortalGeometry.INSTANCE.interior(exit, X)) poi.remove(p);
            List<BlockPos> stale = forcer.findPortalsNear(exit);
            helper.assertTrue(stale.isEmpty(), "Precondition: removed records should not be found, found " + stale);

            // What vanilla runs when the section is read from disk.
            LevelChunk chunk = level.getChunkAt(exit);
            poi.checkConsistencyWithBlocks(SectionPos.of(exit), chunk.getSection(chunk.getSectionIndex(exit.getY())));
            List<BlockPos> found = forcer.findPortalsNear(exit);
            for (BlockPos p : DWPortalGeometry.INSTANCE.interior(exit, X)) {
                helper.assertTrue(found.contains(p), "Portal cell " + p + " should be indexed again after the section check, found " + found);
            }
            level.setChunkForced(cx, cz, false);
            helper.succeed();
        });
    }

    // ----------------------------------------------------------- finding 5: riding groups

    @GameTest
    public void mountedGroupTooTallStaysPutWithoutEdits(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos exit = new BlockPos(52_000, GROUND, 52_000);
        buildLitPortal(helper, level, exit, X);
        Chicken chicken = helper.spawnWithNoFreeWill(EntityTypes.CHICKEN, new BlockPos(1, 2, 1));
        IronGolem rider = helper.spawnWithNoFreeWill(EntityTypes.IRON_GOLEM, new BlockPos(1, 2, 1));
        helper.assertTrue(rider.startRiding(chicken, true, false), "Precondition: the iron golem should ride the chicken");
        chicken.positionRider(rider);
        BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 1));
        // Block changes reach the POI index through a queued server task: look up a few ticks later.
        helper.runAfterDelay(POI_DELAY, () -> {
            double rootHeight = chicken.getDimensions(chicken.getPose()).height();
            double groupHeight = rider.getBoundingBox().maxY - chicken.getY();
            helper.assertTrue(rootHeight < DWPortalGeometry.HEIGHT && groupHeight > DWPortalGeometry.HEIGHT,
                    "Precondition: the chicken fits a 3-high opening (" + rootHeight + ") but chicken and iron golem do not (" + groupHeight + ")");

            Map<BlockPos, BlockState> before = snapshot(level, exit.offset(-20, -4, -20), exit.offset(20, 10, 20));
            TeleportTransition t = DWTravel.findExit(level, level.getWorldBorder(), chicken, origin, exit);
            helper.assertTrue(t == null, "A chicken carrying an iron golem should not travel, got " + describe(t));
            assertUnchanged(helper, level, before, "declining a riding group");

            // The chicken alone uses the same exit.
            rider.stopRiding();
            TeleportTransition alone = DWTravel.findExit(level, level.getWorldBorder(), chicken, origin, exit);
            helper.assertTrue(alone != null && inOpening(alone.position(), exit, X),
                    "The chicken alone should use the exit at " + exit + ", got " + describe(alone));
            helper.succeed();
        });
    }

    @GameTest
    public void smallMountedGroupArrivesTogether(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos exit = new BlockPos(53_000, GROUND, 53_000);
        buildLitPortal(helper, level, exit, X);
        Chicken chicken = helper.spawnWithNoFreeWill(EntityTypes.CHICKEN, new BlockPos(1, 2, 1));
        Zombie rider = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(1, 2, 1));
        rider.setBaby(true);
        helper.assertTrue(rider.startRiding(chicken, true, false), "Precondition: the baby zombie should ride the chicken");
        chicken.positionRider(rider);
        BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 1));
        // Block changes reach the POI index through a queued server task: look up a few ticks later.
        helper.runAfterDelay(POI_DELAY, () -> {
            TeleportTransition t = DWTravel.findExit(level, level.getWorldBorder(), chicken, origin, exit);
            helper.assertTrue(t != null && inOpening(t.position(), exit, X), "A chicken jockey should use the exit at " + exit + ", got " + describe(t));
            Vec3 delta = t.position().subtract(chicken.position());
            AABB riderBox = rider.getBoundingBox().move(delta);
            helper.assertTrue(level.noCollision(riderBox) && level.getWorldBorder().isWithinBounds(riderBox),
                    "The rider's arrival box " + riderBox + " should be free and inside the border");
            helper.succeed();
        });
    }

    // ------------------------------------------------------------------------------ helpers

    private static void buildLitPortal(GameTestHelper helper, ServerLevel level, BlockPos bottomLeft, Direction.Axis axis) {
        DWPortalGeometry geo = DWPortalGeometry.INSTANCE;
        for (BlockPos p : geo.interior(bottomLeft, axis)) level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        for (BlockPos p : geo.ring(bottomLeft, axis)) {
            level.setBlock(p, DWBlocks.INSTANCE.getPORTAL_FRAME().defaultBlockState(), Block.UPDATE_ALL);
        }
        helper.assertTrue(new DWPortalForcer(level).lightExistingFrameNear(bottomLeft).isPresent(), "The ring at " + bottomLeft + " should light");
        assertLit(helper, level, bottomLeft, axis, "after lighting");
    }

    /** Solid stone around [base] from the flat world's ground to the logical top, so no free site exists. */
    private static void fillStone(ServerLevel level, BlockPos base) {
        int topY = Math.min(level.getMaxY(), level.getMinY() + level.getLogicalHeight() - 1);
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = base.getX() - 21; x <= base.getX() + 21; x++) {
            for (int z = base.getZ() - 21; z <= base.getZ() + 21; z++) {
                for (int y = GROUND; y <= topY; y++) {
                    level.setBlock(m.set(x, y, z), stone, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            }
        }
    }

    /** Air cells of a vanilla-style pocket: sides -1 and +1 of the opening's columns, heights 0..2. */
    private static List<BlockPos> pocketAir(BlockPos site, Direction.Axis axis) {
        Direction along = DWPortalGeometry.INSTANCE.along(axis);
        Direction side = along.getClockWise();
        List<BlockPos> out = new ArrayList<>();
        for (int s : new int[]{-1, 1}) {
            for (int a = 0; a < 2; a++) {
                for (int h = 0; h <= 2; h++) out.add(site.relative(along, a).relative(side, s).above(h));
            }
        }
        return out;
    }

    private static void assertLit(GameTestHelper helper, ServerLevel level, BlockPos bottomLeft, Direction.Axis axis, String when) {
        helper.assertTrue(DWPortalGeometry.INSTANCE.isLitPortal(level, bottomLeft, axis),
                "Portal at " + bottomLeft + " (" + axis + ") should be lit with an intact ring " + when);
    }

    /** Lit, and for each given side a player-sized box fits on a sturdy floor in front of both columns. */
    private static void assertLitWithLanes(GameTestHelper helper, ServerLevel level, BlockPos bottomLeft, Direction.Axis axis, int... sides) {
        assertLit(helper, level, bottomLeft, axis, "after createPortal");
        Direction along = DWPortalGeometry.INSTANCE.along(axis);
        Direction side = along.getClockWise();
        for (int s : sides) {
            for (int a = 0; a < 2; a++) {
                BlockPos feet = bottomLeft.relative(along, a).relative(side, s);
                BlockPos floor = feet.below();
                helper.assertTrue(level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP),
                        "Floor at " + floor + " should be sturdy (" + axis + ", side " + s + ")");
                AABB box = new AABB(feet.getX() + 0.2, feet.getY(), feet.getZ() + 0.2, feet.getX() + 0.8, feet.getY() + 1.8, feet.getZ() + 0.8);
                helper.assertTrue(level.noCollision(box), "A player-sized box should fit at " + feet + " (" + axis + ", side " + s + ")");
            }
        }
    }

    private static boolean inOpening(Vec3 pos, BlockPos bottomLeft, Direction.Axis axis) {
        Direction along = DWPortalGeometry.INSTANCE.along(axis);
        AABB opening = new AABB(bottomLeft.getX(), bottomLeft.getY(), bottomLeft.getZ(),
                bottomLeft.getX() + 1 + along.getStepX(), bottomLeft.getY() + DWPortalGeometry.HEIGHT, bottomLeft.getZ() + 1 + along.getStepZ());
        return opening.inflate(1.0E-6).contains(pos);
    }

    private static String describe(TeleportTransition t) {
        return t == null ? "no transition" : "arrival at " + t.position();
    }

    private static Map<BlockPos, BlockState> snapshot(ServerLevel level, BlockPos min, BlockPos max) {
        Map<BlockPos, BlockState> out = new HashMap<>();
        for (BlockPos p : BlockPos.betweenClosed(min, max)) out.put(p.immutable(), level.getBlockState(p));
        return out;
    }

    private static void assertUnchanged(GameTestHelper helper, ServerLevel level, Map<BlockPos, BlockState> before, String when) {
        for (Map.Entry<BlockPos, BlockState> e : before.entrySet()) {
            BlockState now = level.getBlockState(e.getKey());
            helper.assertTrue(now == e.getValue(), "Block at " + e.getKey() + " changed from " + e.getValue() + " to " + now + " after " + when);
        }
    }
}
