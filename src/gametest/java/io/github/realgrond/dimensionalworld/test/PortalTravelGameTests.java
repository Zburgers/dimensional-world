package io.github.realgrond.dimensionalworld.test;

import io.github.realgrond.dimensionalworld.common.block.PortalBlock;
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks;
import io.github.realgrond.dimensionalworld.common.registries.DWPoi;
import io.github.realgrond.dimensionalworld.common.world.DWPortalForcer;
import io.github.realgrond.dimensionalworld.common.world.DWPortalGeometry;
import io.github.realgrond.dimensionalworld.common.world.DWTravel;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import io.github.realgrond.dimensionalworld.common.world.DWPoiIndex;
import io.github.realgrond.dimensionalworld.common.world.PlannedLevel;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.properties.BedPart;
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
 * - the whole riding group must fit the exit (finding 5);
 * - round 3: a new exit's arrival (entity collisions included) is checked before any block is
 *   written; passengers are checked on their seats after a 90-degree turn; carving keeps signs,
 *   beds and other blocks that depend on the carved terrain.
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

    /**
     * Sections are saved with the DW index marker; a section read without it (saved before this
     * port, or before the DW POI type existed) is treated as invalid, so vanilla rescans it from the
     * chunk's blocks before trusting it. Existing records are kept. The cold-save lookup this
     * enables is exercised end to end by the client test (step 10).
     */
    @GameTest
    public void poiSectionsWithoutDwMarkerAreRescanned(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        DynamicOps<Tag> ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        Codec<PoiSection.Packed> codec = PoiSection.Packed.CODEC;
        PoiRecord.Packed record = new PoiRecord.Packed(new BlockPos(1, 2, 3),
                BuiltInRegistries.POINT_OF_INTEREST_TYPE.getOrThrow(DWPoi.INSTANCE.getPORTAL_KEY()), 0);

        CompoundTag saved = (CompoundTag) codec.encodeStart(ops, new PoiSection.Packed(true, List.of(record))).getOrThrow();
        helper.assertTrue(saved.getIntOr(DWPoiIndex.MARKER, 0) == DWPoiIndex.VERSION && saved.getBooleanOr("Valid", false),
                "A saved section should carry the DW marker and stay valid, got " + saved);
        PoiSection.Packed marked = codec.parse(ops, saved).getOrThrow();
        helper.assertTrue(marked.isValid() && marked.records().size() == 1, "A marked valid section should load as valid, got " + marked);

        CompoundTag legacy = saved.copy();
        legacy.remove(DWPoiIndex.MARKER);
        PoiSection.Packed unmarked = codec.parse(ops, legacy).getOrThrow();
        helper.assertTrue(!unmarked.isValid(), "A valid section without the marker should load as invalid (rescanned)");
        helper.assertTrue(unmarked.records().size() == 1 && unmarked.records().get(0).pos().equals(record.pos()),
                "Records of an unmarked section should be kept, got " + unmarked.records());

        CompoundTag invalid = saved.copy();
        invalid.putBoolean("Valid", false);
        helper.assertTrue(!codec.parse(ops, invalid).getOrThrow().isValid(), "A section saved as invalid should stay invalid");
        helper.succeed();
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

    // ------------------------------------------ round 3: arrival checked before building

    /**
     * Only two forced-exit sites per axis fit this border, and a boat lies across both arrival
     * spots, so an iron golem (too tall to stand on the boat in a 3-high opening) fits none of
     * them. The arrival is computed on the planned world before building: travel is declined and
     * nothing is written. Without the boat the same travel builds an exit.
     */
    @GameTest
    public void entityInArrivalBoxDeclinesTravelWithoutEdits(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos corner = new BlockPos(54_000, 40, 54_000);
        BlockPos base = corner.offset(2, 0, 2);
        fillStone(level, base);
        // Blocks from corner to corner + 3 on both horizontal axes are inside: one ring position
        // along the axis, two pocket positions across it.
        WorldBorder border = new WorldBorder();
        border.setCenter(corner.getX() + 2.0, corner.getZ() + 2.0);
        border.setSize(4.0);
        int cx = SectionPos.blockToSectionCoord(base.getX());
        int cz = SectionPos.blockToSectionCoord(base.getZ());
        level.setChunkForced(cx, cz, true);
        try {
            IronGolem golem = helper.spawnWithNoFreeWill(EntityTypes.IRON_GOLEM, new BlockPos(1, 2, 1));
            BlockPos origin = helper.absolutePos(new BlockPos(1, 2, 1));
            Boat boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
            helper.assertTrue(boat != null, "Precondition: a boat should be created");
            boat.setNoGravity(true);
            boat.snapTo(base.getX(), base.getY(), base.getZ(), 0.0F, 0.0F);
            helper.assertTrue(level.addFreshEntity(boat), "Precondition: the boat should be added");
            helper.assertTrue(!level.getEntityCollisions(golem, boat.getBoundingBox()).isEmpty(),
                    "Precondition: the boat should be a collision for the golem");

            Map<BlockPos, BlockState> before = snapshot(level, base.offset(-8, -4, -8), base.offset(8, 8, 8));
            TeleportTransition t = DWTravel.findExit(level, border, golem, origin, base);
            helper.assertTrue(t == null, "A boat in every arrival box should decline travel, got " + describe(t));
            assertUnchanged(helper, level, before, "declining travel blocked by an entity");

            boat.discard();
            TeleportTransition clear = DWTravel.findExit(level, border, golem, origin, base);
            helper.assertTrue(clear != null, "Without the boat the golem should get a new exit");
            AABB box = golem.getDimensions(golem.getPose()).makeBoundingBox(clear.position());
            helper.assertTrue(level.noCollision(golem, box) && border.isWithinBounds(box),
                    "The golem's arrival box " + box + " should be free and inside the border");
            helper.assertTrue(level.getBlockState(BlockPos.containing(clear.position())).is(DWBlocks.INSTANCE.getPORTAL()),
                    "The golem should arrive in the new portal, got " + clear.position());
        } finally {
            level.setChunkForced(cx, cz, false);
        }
        helper.succeed();
    }

    /**
     * A two-seat boat travels from an X-axis portal in the overworld to a Z-axis exit in the
     * Nether, so it turns 90 degrees and its rear seat swings sideways into the exit's lane.
     * With the lane blocked at seat height the exit is refused, although the passengers' current
     * offsets (what the round-2 check looked at) fit; with the lane free the real cross-dimension
     * trip ends with everyone seated and nobody inside a block.
     */
    @GameTest(maxTicks = 200)
    public void rotatedExitSeatsBoatPassengersOutsideBlocks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerLevel nether = level.getServer().getLevel(Level.NETHER);
        helper.assertTrue(nether != null, "Precondition: the GameTest server should have a Nether");
        BlockPos source = new BlockPos(55_000, GROUND, 55_000);
        buildLitPortal(helper, level, source, X);

        // A stone room in the Nether around a lit Z-axis exit with three-high lanes on both sides.
        BlockPos exit = new BlockPos(55_000, 70, 55_000);
        int cx = SectionPos.blockToSectionCoord(exit.getX());
        int cz = SectionPos.blockToSectionCoord(exit.getZ());
        nether.setChunkForced(cx, cz, true);
        BlockState stone = Blocks.STONE.defaultBlockState();
        for (BlockPos p : BlockPos.betweenClosed(exit.offset(-4, -2, -4), exit.offset(4, 6, 5))) {
            nether.setBlock(p, stone, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        buildLitPortal(helper, nether, exit, Z);
        for (BlockPos cell : pocketAir(exit, Z)) nether.setBlock(cell, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        // The rear seat of a boat facing west is east of it.
        List<BlockPos> rearLane = new ArrayList<>();
        for (int a = 0; a < DWPortalGeometry.WIDTH; a++) {
            rearLane.add(exit.relative(DWPortalGeometry.INSTANCE.along(Z), a).east().above(2));
        }

        Entity[] arrived = new Entity[1];
        // Block changes reach the POI index through a queued server task: look up a few ticks later.
        // Spawning, checks and the trip all run in this one tick, before the boat can tick in the
        // source portal.
        helper.runAfterDelay(POI_DELAY, () -> {
            Boat boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
            helper.assertTrue(boat != null, "Precondition: a boat should be created");
            boat.setNoGravity(true);
            boat.snapTo(source.getX() + 1.0, source.getY() + 0.65, source.getZ() + 0.5, 0.0F, 0.0F);
            helper.assertTrue(level.addFreshEntity(boat), "Precondition: the boat should be added");
            Zombie front = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(1, 2, 1));
            Zombie rear = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(1, 2, 1));
            helper.assertTrue(front.startRiding(boat, true, false) && rear.startRiding(boat, true, false),
                    "Precondition: both zombies should ride the boat");
            boat.positionRider(front);
            boat.positionRider(rear);

            Vec3 offset = boat.getRelativePortalPosition(X, new BlockUtil.FoundRectangle(source, DWPortalGeometry.WIDTH, DWPortalGeometry.HEIGHT));
            BlockUtil.FoundRectangle exitRect = new BlockUtil.FoundRectangle(exit, DWPortalGeometry.WIDTH, DWPortalGeometry.HEIGHT);
            WorldBorder border = nether.getWorldBorder();
            PlannedLevel asIs = new PlannedLevel(nether, Map.of(), border);
            Vec3 center = new Vec3(exit.getX() + 0.5 + offset.z, exit.getY() + 0.65, exit.getZ() + 1.0);

            for (BlockPos p : rearLane) nether.setBlock(p, stone, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            helper.assertTrue(DWTravel.groupFits(asIs, border, boat, center, 0),
                    "Precondition: without the turn (the passengers' current offsets) the group fits the exit");
            helper.assertTrue(!DWTravel.groupFits(asIs, border, boat, center, 90),
                    "With the turn the rear passenger's seat is inside the blocked lane");
            helper.assertTrue(DWTravel.arrival(asIs, border, exitRect, Z, X, offset, boat) == null,
                    "The exit with a blocked rear lane should be refused");

            for (BlockPos p : rearLane) nether.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            TeleportTransition t = DWTravel.findExit(nether, border, boat, source, exit);
            helper.assertTrue(t != null && inOpening(t.position(), exit, Z),
                    "With the lane free the Z-axis exit at " + exit + " should be used, got " + describe(t));
            helper.assertTrue(Mth.equal(t.yRot(), boat.getYRot() + 90.0F), "The boat should turn 90 degrees, got yaw " + t.yRot());
            arrived[0] = boat.teleport(t);
            helper.assertTrue(arrived[0] != null && arrived[0].level() == nether, "The boat should arrive in the Nether");
        });
        // Passengers are re-seated when their vehicle ticks in the new dimension.
        helper.runAfterDelay(POI_DELAY + 5, () -> {
            try {
                Entity boat = arrived[0];
                List<Entity> passengers = boat.getPassengers();
                helper.assertTrue(passengers.size() == 2, "Both zombies should ride the boat after the trip, got " + passengers);
                helper.assertTrue(passengers.get(1).getBoundingBox().maxX > exit.getX() + 1.1,
                        "The rear zombie should sit in the east lane after the turn, at " + passengers.get(1).position());
                helper.assertTrue(boat.level() == nether && nether.noBlockCollision(boat, boat.getBoundingBox()),
                        "The boat should not be inside a block, box " + boat.getBoundingBox());
                for (Entity e : passengers) {
                    AABB box = e.getBoundingBox();
                    helper.assertTrue(e.level() == nether && nether.noBlockCollision(e, box),
                            e.getType().getDescriptionId() + " should not be inside a block, box " + box);
                }
                boat.getSelfAndPassengers().toList().forEach(Entity::discard);
            } finally {
                nether.setChunkForced(cx, cz, false);
            }
            helper.succeed();
        });
    }

    // -------------------------------------- round 3: carving keeps blocks that depend on terrain

    /** A sign hanging on stone the first fallback pocket would carve: that site is skipped. */
    @GameTest(maxTicks = 400)
    public void forcedExitKeepsWallSign(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = new BlockPos(56_000, 40, 56_000);
        fillStone(level, base);
        Direction along = DWPortalGeometry.INSTANCE.along(X);
        Direction side = along.getClockWise();
        BlockPos firstSite = base.relative(along.getOpposite());
        BlockPos wall = firstSite.relative(side, 1).above();
        BlockPos signPos = wall.relative(side);
        helper.assertTrue(pocketAir(firstSite, X).contains(wall), "Precondition: the sign's wall is in the first site's pocket");
        BlockState sign = Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, side);
        level.setBlock(signPos, sign, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        ((SignBlockEntity) level.getBlockEntity(signPos)).setText(new SignText().setMessage(0, Component.literal("keep me")), true);

        Optional<BlockUtil.FoundRectangle> created = new DWPortalForcer(level).createPortal(base, X);
        helper.assertTrue(created.isPresent(), "Another fallback site should be used");
        helper.assertTrue(!created.get().minCorner.equals(firstSite), "The site that would carve the sign's wall should be skipped");
        assertLitWithLanes(helper, level, created.get().minCorner, X, -1, 1);
        helper.assertTrue(level.getBlockState(signPos) == sign && level.getBlockState(wall).is(Blocks.STONE),
                "The sign at " + signPos + " and its wall should be untouched, got " + level.getBlockState(signPos));
        helper.assertTrue(level.getBlockEntity(signPos) instanceof SignBlockEntity be
                        && be.getFrontText().getMessage(0, false).getString().equals("keep me"),
                "The sign's text should be intact");
        helper.succeed();
    }

    /** A bed with one half in the first fallback pocket: that site is skipped and the bed stays whole. */
    @GameTest(maxTicks = 400)
    public void forcedExitKeepsBed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = new BlockPos(57_000, 40, 57_000);
        fillStone(level, base);
        Direction along = DWPortalGeometry.INSTANCE.along(X);
        Direction side = along.getClockWise();
        BlockPos firstSite = base.relative(along.getOpposite());
        BlockPos foot = firstSite.relative(side, 1);
        BlockPos head = foot.relative(side);
        helper.assertTrue(pocketAir(firstSite, X).contains(foot) && !pocketAir(firstSite, X).contains(head),
                "Precondition: only the bed's foot is in the first site's pocket");
        BlockState bed = Blocks.BED.red().defaultBlockState().setValue(BedBlock.FACING, side);
        BlockState headState = bed.setValue(BedBlock.PART, BedPart.HEAD);
        BlockState footState = bed.setValue(BedBlock.PART, BedPart.FOOT);
        level.setBlock(head, headState, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        level.setBlock(foot, footState, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);

        Optional<BlockUtil.FoundRectangle> created = new DWPortalForcer(level).createPortal(base, X);
        helper.assertTrue(created.isPresent(), "Another fallback site should be used");
        helper.assertTrue(!created.get().minCorner.equals(firstSite), "The site whose pocket holds the bed's foot should be skipped");
        assertLitWithLanes(helper, level, created.get().minCorner, X, -1, 1);
        helper.assertTrue(level.getBlockState(foot) == footState && level.getBlockState(head) == headState,
                "Both bed halves should be untouched, got " + level.getBlockState(foot) + " and " + level.getBlockState(head));
        helper.succeed();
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
