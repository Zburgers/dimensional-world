package io.github.realgrond.dimensionalworld.test;

import io.github.realgrond.dimensionalworld.common.block.PortalBlock;
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks;
import io.github.realgrond.dimensionalworld.common.registries.DWDimensions;
import io.github.realgrond.dimensionalworld.common.registries.DWItems;
import io.github.realgrond.dimensionalworld.common.world.DWPortalForcer;
import io.github.realgrond.dimensionalworld.common.world.DWPoiIndex;
import io.github.realgrond.dimensionalworld.common.world.DWPortalGeometry;
import io.github.realgrond.dimensionalworld.common.world.DWTravel;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Client-driven playthrough: craft frames, place the ring, light it with an Ender Gem,
 * travel to the mining dimension and back, then reopen the save and confirm the state persisted.
 *
 * Test scaffolding (documented in docs/PORT-26.2.md): a stone pad is built under the player, the
 * four crafts run in a server-side CraftingMenu (a client-side menu never computes its result),
 * and the client's hand is mirrored from the crafted count. Frame placement, gem use and portal
 * entry are real client input paths.
 */
public final class DimensionalWorldClientTests implements FabricClientGameTest {

    private static final ResourceKey<Level> MINING = DWDimensions.INSTANCE.getDIMENSION_KEY();
    private static final int PORTAL_TICKS_COOLDOWN = 320;

    /** Shared state across the two singleplayer sessions. */
    private static final class Scenario {
        BlockPos feet;       // player's feet block on the test pad
        BlockPos origin;     // bottom-left interior cell of the frame (X axis)
        BlockPos minePortal; // a portal block in the mining dimension, the return entry point
        BlockPos lonePortal; // bottom-left interior cell of the lone mining portal (X axis, step 8)
        int miningMinSection, miningMaxSection;
        BlockPos coldBoatExit;
        UUID parkedBoat;
    }

    private record Placement(BlockPos target, BlockPos neighbor, Direction face) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        Scenario s = new Scenario();
        TestWorldSave save;

        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(true).create()) {
            save = world.getWorldSave();
            TestServerConnection conn = world.getConnection();
            context.waitFor(client -> client.player != null && client.level != null);

            s.feet = world.getServer().computeOnServer(server -> conn.getServerPlayer().blockPosition());
            world.getServer().runOnServer(server -> buildPad(conn.getServerLevel(), s.feet));
            s.origin = s.feet.offset(0, 1, -3);
            context.waitTicks(5);

            // 1. Craft: four portal-frame recipe crafts, run on the server because only the server
            // computes a CraftingMenu result. The count is then mirrored into the client's hand.
            int frames = world.getServer().computeOnServer(server -> craftFramesOnServer(conn.getServerPlayer()));
            expect(frames >= 14, "Crafting should yield at least 14 portal frames, got " + frames);

            // Mirror the crafted stack into the hands of both sides so placement can use it.
            world.getServer().runOnServer(server ->
                    conn.getServerPlayer().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(DWItems.INSTANCE.getPORTAL_FRAME(), frames)));
            context.runOnClient(client ->
                    client.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(DWItems.INSTANCE.getPORTAL_FRAME(), frames)));
            context.waitTicks(5);
            context.takeScreenshot("01-crafted-frames");

            // 2. Place: 14 frames, each via gameMode.useItemOn against an existing neighbour.
            context.runOnClient(client -> {
                for (Placement p : ringPlacements(s.origin)) {
                    client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hitOn(p.neighbor(), p.face()));
                }
            });
            context.waitTicks(15);
            Boolean ringOk = world.getServer().computeOnServer(server -> ringComplete(conn.getServerLevel(), s.origin));
            expect(ringOk, "All 14 frame blocks should be placed around the portal");
            frame(context, conn, s.origin, "02-frame-placed");

            // 3. Activate: right-click the bottom frame block with an Ender Gem.
            world.getServer().runOnServer(server ->
                    conn.getServerPlayer().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(DWItems.INSTANCE.getARTIFACT_ENDERGEM())));
            context.runOnClient(client -> {
                client.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(DWItems.INSTANCE.getARTIFACT_ENDERGEM()));
                BlockPos bottom = s.origin.offset(0, -1, 0);
                client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hitOn(bottom, Direction.UP));
            });
            context.waitTicks(15);
            Boolean lit = world.getServer().computeOnServer(server -> interiorLit(conn.getServerLevel(), s.origin));
            expect(lit, "Right-clicking the frame with an Ender Gem should light the interior");
            Boolean gemConsumed = world.getServer().computeOnServer(server -> conn.getServerPlayer().getMainHandItem().isEmpty());
            expect(gemConsumed, "The Ender Gem should be consumed on successful activation");
            frame(context, conn, s.origin, "03-portal-lit");

            // 4. Travel: step into the lit portal from the overworld side.
            moveBoth(context, world, conn, new Vec3(s.origin.getX() + 0.5, s.origin.getY(), s.origin.getZ() + 0.5));
            context.waitFor(client -> client.level != null && client.level.dimension().equals(MINING));
            String arrival = world.getServer().computeOnServer(server -> checkArrival(conn.getServerPlayer(), MINING));
            expect(arrival == null, "X-axis entry: " + arrival);
            BlockPos minePortal = world.getServer().computeOnServer(server -> {
                ServerPlayer sp = conn.getServerPlayer();
                checkMiningTerrain(server.getLevel(MINING), sp.blockPosition());
                BlockPos found = findPortal(server.getLevel(MINING), sp.blockPosition());
                expect(found != null, "A portal should be generated in the mining dimension at arrival");
                return found;
            });
            s.minePortal = minePortal;
            // Step out of the arrival portal so the camera can frame it and the return cooldown can run down.
            moveBoth(context, world, conn, new Vec3(minePortal.getX() + 0.5, minePortal.getY(), minePortal.getZ() + 2.5));
            frame(context, conn, minePortal, "04-mining-arrival");

            // Sky: /time runs in the mining dimension (its default clock is the overworld clock), and
            // the sky must look like the same sunset at any time of day.
            setTime(world, 1000);
            skyShot(context, "05-mining-sky-time-1000");
            setTime(world, 18000);
            skyShot(context, "06-mining-sky-time-18000");

            // 5. Return: vanilla refreshes the portal cooldown on every tick the player stands inside a
            // portal. The player stepped out at step 4, so the cooldown runs down before re-entry.
            context.waitTicks(PORTAL_TICKS_COOLDOWN);
            moveBoth(context, world, conn, new Vec3(minePortal.getX() + 0.5, minePortal.getY(), minePortal.getZ() + 0.5));
            context.waitTicks(60);
            String returnState = world.getServer().computeOnServer(server -> describePlayer(conn.getServerPlayer(), minePortal));
            Boolean serverBack = world.getServer().computeOnServer(server -> conn.getServerPlayer().level().dimension().equals(Level.OVERWORLD));
            expect(serverBack, "Stepping into the mining portal should return to the overworld. " + returnState);
            String landing = world.getServer().computeOnServer(server -> {
                ServerPlayer sp = conn.getServerPlayer();
                String why = checkArrival(sp, Level.OVERWORLD);
                if (why != null) return why;
                BlockPos at = BlockPos.containing(sp.position());
                return DWPortalGeometry.INSTANCE.interior(s.origin, Direction.Axis.X).contains(at)
                        ? null : "landed at " + at + ", outside the original opening above " + s.origin;
            });
            expect(landing == null, "Return trip: " + landing);
            context.waitFor(client -> client.level != null && client.level.dimension().equals(Level.OVERWORLD));
            Boolean returned = world.getServer().computeOnServer(server ->
                    interiorLit(server.getLevel(Level.OVERWORLD), s.origin) && ringComplete(server.getLevel(Level.OVERWORLD), s.origin));
            expect(returned, "Returning should land in the original overworld portal, which must still be lit");
            moveBoth(context, world, conn, new Vec3(s.origin.getX() + 0.5, s.origin.getY(), s.origin.getZ() + 2.5));
            // Same clock time (18000) in the overworld: night, for contrast with screenshot 06.
            skyShot(context, "07-overworld-sky-time-18000");
            setTime(world, 1000);
            frame(context, conn, s.origin, "08-returned-overworld");

            // 6. A pig goes through the X-axis portal to the mining dimension and back.
            pigRoundTrip(context, world, s);

            // 7. Z-axis entry from the overworld.
            zAxisEntry(context, world, conn, s);

            // 8. A mining-dimension portal with no partner builds its exit in the overworld.
            loneMiningPortal(context, world, conn, s);

            // 9. The exit side is solid stone up to the logical top: the forced exit must not trap.
            forcedExitInStone(context, world, conn, s);

            // 9b. Water poured against a lit portal flows around it without breaking it, and the
            // portal models resolve their particle sprite (no missing-texture particles).
            waterAgainstPortal(context, world, conn, s);
            rotatedBoatTrip(context, world, conn, s);
        }

        // 10a. A cold save whose stored POI data does not list the lone mining portal, as saved
        // before this port: every section of its chunk is stored as valid with no records and no
        // DW marker, so vanilla alone would not load the chunk and would build a duplicate exit.
        forgetPortalInStoredPoi(save, s);

        // 10. Persistence: reopen the saved world and confirm both portals and the ring are still there.
        try (TestSingleplayerContext reopened = save.open()) {
            context.waitFor(client -> client.player != null && client.level != null);
            TestServerConnection conn = reopened.getConnection();
            // 10a. The exit lookup from the cold save still finds the lone mining portal.
            String cold = reopened.getServer().computeOnServer(server -> {
                ServerLevel overworld = server.getLevel(Level.OVERWORLD);
                ServerLevel mining = server.getLevel(MINING);
                ChunkPos chunk = ChunkPos.containing(s.lonePortal);
                if (mining.getChunkSource().hasChunk(chunk.x(), chunk.z())) {
                    return "precondition: the lone portal's chunk " + chunk + " should not be loaded before the lookup";
                }
                Pig pig = EntityTypes.PIG.create(overworld, EntitySpawnReason.COMMAND);
                pig.snapTo(s.origin.getX() + 1.0, s.origin.getY(), s.origin.getZ() + 0.5, 0.0F, 0.0F);
                TeleportTransition t = DWTravel.findExit(mining, mining.getWorldBorder(), pig, s.origin, s.lonePortal);
                if (t == null) return "no exit found or built";
                BlockPos at = BlockPos.containing(t.position());
                return DWPortalGeometry.INSTANCE.interior(s.lonePortal, Direction.Axis.X).contains(at)
                        ? null : "exit at " + at + " instead of the existing portal at " + s.lonePortal + " (duplicate built)";
            });
            expect(cold == null, "Cold-save lookup: " + cold);
            checkColdBoat(reopened, s);
            Boolean persisted = reopened.getServer().computeOnServer(server -> {
                ServerLevel overworld = server.getLevel(Level.OVERWORLD);
                ServerLevel mining = server.getLevel(MINING);
                return mining != null
                        && interiorLit(overworld, s.origin)
                        && ringComplete(overworld, s.origin)
                        && mining.getBlockState(s.minePortal).is(DWBlocks.INSTANCE.getPORTAL());
            });
            expect(persisted, "Frames and both portals should persist after save and reload");
            teleport(context, reopened, conn, Level.OVERWORLD, new Vec3(s.origin.getX() + 0.5, s.origin.getY(), s.origin.getZ() + 2.5));
            frame(context, conn, s.origin, "13-after-reload");

            // The mining sky after reload, at the 18000 the clock was left on before saving.
            setTime(reopened, 18000);
            teleport(context, reopened, conn, MINING, new Vec3(s.minePortal.getX() + 0.5, s.minePortal.getY(), s.minePortal.getZ() + 2.5));
            skyShot(context, "14-mining-sky-after-reload");
        }
    }

    // ---- extra travel scenarios ----

    private static void pigRoundTrip(ClientGameTestContext context, TestSingleplayerContext world, Scenario s) {
        UUID pigId = world.getServer().computeOnServer(server -> {
            ServerLevel overworld = server.getLevel(Level.OVERWORLD);
            Pig pig = EntityTypes.PIG.create(overworld, EntitySpawnReason.COMMAND);
            expect(pig != null, "Pig should spawn");
            pig.setCustomName(Component.literal("dw-test-pig"));
            pig.snapTo(s.origin.getX() + 1.0, s.origin.getY(), s.origin.getZ() + 0.5, 0.0F, 0.0F);
            overworld.addFreshEntity(pig);
            return pig.getUUID();
        });
        waitForServer(context, world, "the pig to reach the mining dimension",
                server -> server.getLevel(MINING).getEntity(pigId) != null);
        String there = world.getServer().computeOnServer(server -> {
            Entity pig = server.getLevel(MINING).getEntity(pigId);
            BlockPos at = pig.blockPosition();
            if (at.distManhattan(s.minePortal) > 4) return "pig arrived at " + at + ", far from the mining portal " + s.minePortal;
            // Send it back straight away instead of waiting out its 300-tick cooldown.
            pig.snapTo(s.minePortal.getX() + 0.5, s.minePortal.getY(), s.minePortal.getZ() + 0.5, 0.0F, 0.0F);
            pig.setPortalCooldown(0);
            return null;
        });
        expect(there == null, "Pig outbound: " + there);
        waitForServer(context, world, "the pig to return to the overworld",
                server -> server.getLevel(Level.OVERWORLD).getEntity(pigId) != null);
        String back = world.getServer().computeOnServer(server -> {
            Entity pig = server.getLevel(Level.OVERWORLD).getEntity(pigId);
            BlockPos at = pig.blockPosition();
            boolean inRing = DWPortalGeometry.INSTANCE.interior(s.origin, Direction.Axis.X).contains(at);
            boolean free = pig.level().noCollision(pig, pig.getBoundingBox());
            return inRing && free ? null : "pig returned to " + at + " (in original opening: " + inRing + ", collision-free: " + free + ")";
        });
        expect(back == null, "Pig return: " + back);
        context.waitTicks(5);
        context.takeScreenshot("09-pig-back-in-overworld");
        world.getServer().runOnServer(server -> server.getLevel(Level.OVERWORLD).getEntity(pigId).discard());
    }

    private static void zAxisEntry(ClientGameTestContext context, TestSingleplayerContext world, TestServerConnection conn, Scenario s) {
        BlockPos bottomLeft = s.feet.offset(400, 0, 0);
        world.getServer().runOnServer(server ->
                buildLitRing(server.getLevel(Level.OVERWORLD), bottomLeft, Direction.Axis.Z));
        // A Z-axis opening faces east and west.
        teleport(context, world, conn, Level.OVERWORLD, new Vec3(bottomLeft.getX() + 2.5, bottomLeft.getY(), bottomLeft.getZ() + 1.0));
        frame(context, conn, bottomLeft, "10-z-axis-portal");
        enter(context, world, conn, new Vec3(bottomLeft.getX() + 0.5, bottomLeft.getY(), bottomLeft.getZ() + 1.0), MINING);
        String arrival = world.getServer().computeOnServer(server -> {
            ServerPlayer sp = conn.getServerPlayer();
            String why = checkArrival(sp, MINING);
            if (why != null) return why;
            BlockPos portal = findPortal(sp.level(), sp.blockPosition());
            Direction.Axis axis = sp.level().getBlockState(portal).getValue(PortalBlock.Companion.getAXIS());
            return axis == Direction.Axis.Z ? null : "exit portal built on axis " + axis + ", expected Z";
        });
        expect(arrival == null, "Z-axis entry: " + arrival);
    }

    private static void loneMiningPortal(ClientGameTestContext context, TestSingleplayerContext world, TestServerConnection conn, Scenario s) {
        int x = SectionPos.sectionToBlockCoord(SectionPos.blockToSectionCoord(s.feet.getX())) + 8;
        BlockPos bottomLeft = new BlockPos(x, 53, s.feet.getZ() + 800);
        s.lonePortal = bottomLeft;
        String before = world.getServer().computeOnServer(server -> {
            ServerLevel mining = server.getLevel(MINING);
            s.miningMinSection = mining.getMinSectionY();
            s.miningMaxSection = mining.getMaxSectionY();
            buildLitRing(mining, bottomLeft, Direction.Axis.X);
            ServerLevel overworld = server.getLevel(Level.OVERWORLD);
            return new DWPortalForcer(overworld).findClosestPortalPosition(bottomLeft.atY(s.feet.getY()))
                    .map(BlockPos::toString).orElse(null);
        });
        expect(before == null, "No overworld portal should exist near the lone mining portal, found " + before);
        teleport(context, world, conn, MINING, new Vec3(bottomLeft.getX() + 1.0, bottomLeft.getY(), bottomLeft.getZ() + 2.5));
        enter(context, world, conn, new Vec3(bottomLeft.getX() + 1.0, bottomLeft.getY(), bottomLeft.getZ() + 0.5), Level.OVERWORLD);
        String arrival = world.getServer().computeOnServer(server -> {
            ServerPlayer sp = conn.getServerPlayer();
            String why = checkArrival(sp, Level.OVERWORLD);
            if (why != null) return why;
            BlockPos at = sp.blockPosition();
            int dx = Math.abs(at.getX() - bottomLeft.getX());
            int dz = Math.abs(at.getZ() - bottomLeft.getZ());
            return dx <= 17 && dz <= 17 ? null : "overworld exit built at " + at + ", more than 16 blocks from " + bottomLeft;
        });
        expect(arrival == null, "Overworld exit creation: " + arrival);
        BlockPos created = world.getServer().computeOnServer(server ->
                findPortal(server.getLevel(Level.OVERWORLD), conn.getServerPlayer().blockPosition()));
        moveBoth(context, world, conn, Vec3.atBottomCenterOf(created).add(0.0, 0.0, 2.0));
        frame(context, conn, created, "11-overworld-exit-created");
    }

    /**
     * Rewrites the saved POI data of the lone mining portal's chunk (the world is closed) so every
     * section is valid, empty and unmarked. First checks that the portal's section was saved with
     * its records and the DW marker.
     */
    private static void forgetPortalInStoredPoi(TestWorldSave save, Scenario s) {
        Path dir = DimensionType.getStorageFolder(MINING, save.getSaveDirectory()).resolve("poi");
        ChunkPos chunk = ChunkPos.containing(s.lonePortal);
        try (RegionFileStorage storage = new RegionFileStorage(new RegionStorageInfo("dw-client-test", MINING, "poi"), dir, true)) {
            CompoundTag data = storage.read(chunk);
            expect(data != null, "The lone portal's chunk should have saved POI data in " + dir);
            CompoundTag stored = data.getCompoundOrEmpty("Sections")
                    .getCompoundOrEmpty(Integer.toString(SectionPos.blockToSectionCoord(s.lonePortal.getY())));
            expect(stored.getIntOr(DWPoiIndex.MARKER, 0) == DWPoiIndex.VERSION && stored.getListOrEmpty("Records").size() == 6,
                    "The lone portal's section should be saved with the DW marker and its 6 records, got " + stored);
            CompoundTag sections = new CompoundTag();
            for (int y = s.miningMinSection; y <= s.miningMaxSection; y++) {
                CompoundTag section = new CompoundTag();
                section.putBoolean("Valid", true);
                section.put("Records", new ListTag());
                sections.put(Integer.toString(y), section);
            }
            data.put("Sections", sections);
            storage.write(chunk, data);
        } catch (IOException e) {
            throw new UncheckedIOException("Rewriting POI data in " + dir, e);
        }
    }

    private static void forcedExitInStone(ClientGameTestContext context, TestSingleplayerContext world, TestServerConnection conn, Scenario s) {
        BlockPos bottomLeft = s.feet.offset(-800, 0, 0);
        world.getServer().runOnServer(server -> {
            buildLitRing(server.getLevel(Level.OVERWORLD), bottomLeft, Direction.Axis.X);
            ServerLevel mining = server.getLevel(MINING);
            int top = Math.min(mining.getMaxY(), mining.getMinY() + mining.getLogicalHeight() - 1);
            BlockState stone = Blocks.STONE.defaultBlockState();
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            for (int x = bottomLeft.getX() - 22; x <= bottomLeft.getX() + 22; x++) {
                for (int z = bottomLeft.getZ() - 22; z <= bottomLeft.getZ() + 22; z++) {
                    for (int y = mining.getMinY() + 1; y <= top; y++) {
                        mining.setBlock(m.set(x, y, z), stone, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                    }
                }
            }
        });
        teleport(context, world, conn, Level.OVERWORLD, new Vec3(bottomLeft.getX() + 1.0, bottomLeft.getY(), bottomLeft.getZ() + 2.5));
        enter(context, world, conn, new Vec3(bottomLeft.getX() + 1.0, bottomLeft.getY(), bottomLeft.getZ() + 0.5), MINING);
        String arrival = world.getServer().computeOnServer(server -> {
            ServerPlayer sp = conn.getServerPlayer();
            String why = checkArrival(sp, MINING);
            if (why != null) return why;
            // Not trapped: a player-sized box fits one block in front of or behind the arrival spot,
            // on a sturdy floor.
            ServerLevel level = sp.level();
            BlockPos portal = findPortal(level, sp.blockPosition());
            Direction.Axis axis = level.getBlockState(portal).getValue(PortalBlock.Companion.getAXIS());
            Direction side = DWPortalGeometry.INSTANCE.along(axis).getClockWise();
            for (Direction d : new Direction[]{side, side.getOpposite()}) {
                AABB moved = sp.getBoundingBox().move(d.getStepX(), 0, d.getStepZ());
                BlockPos floor = BlockPos.containing(moved.getCenter().x, moved.minY - 0.5, moved.getCenter().z);
                if (level.noCollision(sp, moved) && level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) {
                    return null;
                }
            }
            return "no walkable lane next to the arrival spot " + sp.blockPosition();
        });
        expect(arrival == null, "Forced exit in solid stone: " + arrival);
        // Look along the cleared lane at the portal.
        BlockPos at = world.getServer().computeOnServer(server -> conn.getServerPlayer().blockPosition());
        BlockPos portal = world.getServer().computeOnServer(server -> findPortal(conn.getServerPlayer().level(), at));
        Direction.Axis axis = world.getServer().computeOnServer(server ->
                conn.getServerPlayer().level().getBlockState(portal).getValue(PortalBlock.Companion.getAXIS()));
        Direction side = DWPortalGeometry.INSTANCE.along(axis).getClockWise();
        moveBoth(context, world, conn, Vec3.atBottomCenterOf(at.relative(side)));
        context.runOnClient(client -> {
            client.player.setYRot(side.getOpposite().toYRot());
            client.player.setXRot(10.0F);
        });
        context.waitTicks(10);
        conn.waitForChunksRender();
        context.takeScreenshot("12-forced-exit-in-stone");
    }

    private static void waterAgainstPortal(ClientGameTestContext context, TestSingleplayerContext world, TestServerConnection conn, Scenario s) {
        BlockPos bottomLeft = s.feet.offset(-400, 0, 0);
        world.getServer().runOnServer(server ->
                buildLitRing(server.getLevel(Level.OVERWORLD), bottomLeft, Direction.Axis.X));
        teleport(context, world, conn, Level.OVERWORLD, new Vec3(bottomLeft.getX() + 3.5, bottomLeft.getY(), bottomLeft.getZ() + 4.5));
        // A source directly in front of the top interior row: it flows down the front of the opening.
        BlockPos source = bottomLeft.offset(0, 2, 1);
        world.getServer().runOnServer(server ->
                server.getLevel(Level.OVERWORLD).setBlock(source, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL));
        context.waitTicks(60);
        String wet = world.getServer().computeOnServer(server -> {
            ServerLevel level = server.getLevel(Level.OVERWORLD);
            if (!level.getFluidState(bottomLeft.offset(0, 0, 1)).is(net.minecraft.tags.FluidTags.WATER)) {
                return "the water should have reached the floor in front of the opening";
            }
            if (!interiorLit(level, bottomLeft)) return "the portal should stay lit with water flowing against it";
            for (BlockPos p : DWPortalGeometry.INSTANCE.interior(bottomLeft, Direction.Axis.X)) {
                if (!level.getFluidState(p).isEmpty()) return "portal cell " + p + " holds " + level.getFluidState(p);
            }
            return null;
        });
        expect(wet == null, "Water against a lit portal: " + wet);
        String particles = context.computeOnClient(client -> {
            for (Direction.Axis axis : new Direction.Axis[]{Direction.Axis.X, Direction.Axis.Z}) {
                BlockState state = DWBlocks.INSTANCE.getPORTAL().defaultBlockState().setValue(PortalBlock.Companion.getAXIS(), axis);
                String name = client.getModelManager().getBlockStateModelSet().getParticleMaterial(state).sprite().contents().name().toString();
                if (!name.equals("dimensionalworld:block/portal")) return axis + " portal particle sprite is " + name;
            }
            return null;
        });
        expect(particles == null, "Portal particle sprite: " + particles);
        frame(context, conn, bottomLeft, "12b-water-against-portal");
        world.getServer().runOnServer(server -> server.getLevel(Level.OVERWORLD)
                .setBlock(source, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
    }

    /** Polls a server-side condition once per tick, for up to 200 ticks. */
    private static void waitForServer(ClientGameTestContext context, TestSingleplayerContext world, String what,
                                      java.util.function.Predicate<net.minecraft.server.MinecraftServer> condition) {
        for (int tick = 0; tick < 200; tick++) {
            if (Boolean.TRUE.equals(world.getServer().computeOnServer(condition::test))) {
                return;
            }
            context.waitTick();
        }
        throw new AssertionError("Timed out waiting for " + what);
    }

    /** Server thread: null if the player arrived safely, otherwise what is wrong. */
    private static String checkArrival(ServerPlayer sp, ResourceKey<Level> expected) {
        ServerLevel level = sp.level();
        if (!level.dimension().equals(expected)) {
            return "player is in " + level.dimension().identifier() + ", expected " + expected.identifier();
        }
        AABB box = sp.getBoundingBox();
        if (!level.noCollision(sp, box)) {
            return "player bounding box " + box + " collides with blocks at " + sp.blockPosition();
        }
        int floorY = Mth.floor(box.minY - 1.0E-3);
        if (box.minY - (floorY + 1) > 0.5) {
            return "player is " + (box.minY - floorY - 1) + " blocks above the floor at " + sp.blockPosition();
        }
        boolean footing = false;
        for (BlockPos p : BlockPos.betweenClosed(
                BlockPos.containing(box.minX, floorY, box.minZ), BlockPos.containing(box.maxX - 1.0E-4, floorY, box.maxZ - 1.0E-4))) {
            if (level.getBlockState(p).isFaceSturdy(level, p, Direction.UP)) {
                footing = true;
                break;
            }
        }
        if (!footing) {
            return "no sturdy floor under the player at y=" + floorY + " around " + sp.blockPosition();
        }
        for (BlockPos p : BlockPos.betweenClosed(
                BlockPos.containing(box.minX - 1, box.minY, box.minZ - 1), BlockPos.containing(box.maxX + 1, box.maxY, box.maxZ + 1))) {
            BlockState st = level.getBlockState(p);
            if (st.is(DWBlocks.INSTANCE.getPORTAL())
                    && DWPortalGeometry.INSTANCE.isInIntactPortal(level, p, st.getValue(PortalBlock.Companion.getAXIS()))) {
                return null;
            }
        }
        return "no lit DW portal with an intact ring next to the player at " + sp.blockPosition();
    }

    private static void rotatedBoatTrip(ClientGameTestContext context, TestSingleplayerContext world,
                                        TestServerConnection conn, Scenario s) {
        BlockPos source = s.origin.offset(1_600, 15, 0);
        BlockPos exit = source;
        world.getServer().runOnServer(server -> {
            buildLitRing(server.getLevel(Level.OVERWORLD), source, Direction.Axis.X);
            buildLitRing(server.getLevel(MINING), exit, Direction.Axis.Z);
        });
        teleport(context, world, conn, Level.OVERWORLD, Vec3.atBottomCenterOf(source.south(2)));
        UUID boatId = world.getServer().computeOnServer(server -> {
            ServerLevel overworld = server.getLevel(Level.OVERWORLD);
            Boat boat = EntityTypes.OAK_BOAT.create(overworld, EntitySpawnReason.COMMAND);
            Zombie rear = EntityTypes.ZOMBIE.create(overworld, EntitySpawnReason.COMMAND);
            expect(boat != null && rear != null, "Create the boat and its rear passenger");
            rear.setNoAi(true);
            rear.setInvulnerable(true);
            boat.setNoGravity(true);
            boat.snapTo(source.getX() + 1.0, source.getY() + 0.65, source.getZ() + 0.5, 0.0F, 0.0F);
            rear.snapTo(boat.position(), 0.0F, 0.0F);
            expect(overworld.addFreshEntity(boat) && overworld.addFreshEntity(rear), "Spawn the boat and its rear passenger");
            ServerPlayer player = conn.getServerPlayer();
            player.setPortalCooldown(0);
            expect(player.startRiding(boat, true, false) && rear.startRiding(boat, true, false),
                    "Seat the player in front and the zombie in the rear");
            boat.positionRider(rear);
            boat.positionRider(player);
            return boat.getUUID();
        });
        context.waitFor(client -> client.level != null && client.level.dimension().equals(MINING), 400);
        context.waitTicks(5);
        world.getServer().runOnServer(server -> {
            ServerLevel mining = server.getLevel(MINING);
            Entity boat = mining.getEntity(boatId);
            ServerPlayer player = conn.getServerPlayer();
            expect(boat != null && boat.getPassengers().size() == 2 && boat.getPassengers().getFirst() == player,
                    "Both passengers should arrive still seated in the same boat, got "
                            + (boat == null ? "no boat" : boat.getPassengers()));
            Entity rear = boat.getPassengers().get(1);
            expect(Math.abs(boat.getYRot() - 90.0F) < 1.0F
                            && Math.abs(rear.getX() - boat.getX()) > 0.4
                            && Math.abs(rear.getZ() - boat.getZ()) < 0.2,
                    "Expected a 90-degree seat rotation at the Z-axis exit. Boat: " + boat.position()
                            + ", yaw " + boat.getYRot() + ", rear passenger " + rear.position());
            for (Entity e : boat.getSelfAndPassengers().toList()) {
                expect(e.level() == mining && mining.noBlockCollision(e, e.getBoundingBox()),
                        e.getType().getDescriptionId() + " should have a clear full arrival box " + e.getBoundingBox());
            }
            player.stopRiding();
            boat.getSelfAndPassengers().toList().forEach(Entity::discard);
            // The rotated trip leaves a portal ticket that survives a save. Park in a separate
            // exit that nobody travels through, so its entities are cold after reopening.
            BlockPos coldExit = exit.offset(608, 0, 0);
            s.coldBoatExit = coldExit;
            buildLitRing(mining, coldExit, Direction.Axis.Z);
            Boat parked = EntityTypes.OAK_BOAT.create(mining, EntitySpawnReason.COMMAND);
            expect(parked != null, "Create a boat to park in the exit for the cold-save test");
            parked.setNoGravity(true);
            parked.setPortalCooldown(1_200);
            parked.snapTo(coldExit.getX() + 0.5, coldExit.getY() + 0.6, coldExit.getZ() + 1.0, 90.0F, 0.0F);
            expect(mining.addFreshEntity(parked), "Park the boat in the Z-axis opening");
            s.parkedBoat = parked.getUUID();
        });
        teleport(context, world, conn, Level.OVERWORLD, Vec3.atBottomCenterOf(s.origin.south(2)));
    }

    private static void checkColdBoat(TestSingleplayerContext world, Scenario s) {
        world.getServer().runOnServer(server -> {
            ServerLevel mining = server.getLevel(MINING);
            ServerLevel overworld = server.getLevel(Level.OVERWORLD);
            BlockPos exit = s.coldBoatExit;
            expect(!mining.areEntitiesLoaded(ChunkPos.containing(exit).pack()),
                    "Precondition: the parked boat's entity section is cold");
            Entity golem = EntityTypes.IRON_GOLEM.create(overworld, EntitySpawnReason.COMMAND);
            expect(golem != null, "Create a traveller that cannot stand above the parked boat inside the exit");
            golem.snapTo(s.origin.getX() + 1.0, s.origin.getY(), s.origin.getZ() + 0.5, 0.0F, 0.0F);
            WorldBorder border = new WorldBorder();
            border.setCenter(exit.getX() + 0.5, exit.getZ() + 1.0);
            border.setSize(4.0);
            TeleportTransition transition = DWTravel.findExit(mining, border, golem, s.origin, exit);
            expect(transition == null || !DWPortalGeometry.INSTANCE.interior(exit, Direction.Axis.Z)
                            .contains(BlockPos.containing(transition.position())),
                    "A boat saved in the exit must be loaded before deciding whether the golem fits");
            Entity parked = mining.getEntity(s.parkedBoat);
            expect(parked != null, "The collision search should load the parked boat from disk");
            parked.discard();
            TeleportTransition clear = DWTravel.findExit(mining, border, golem, s.origin, exit);
            expect(clear != null && DWPortalGeometry.INSTANCE.interior(exit, Direction.Axis.Z)
                            .contains(BlockPos.containing(clear.position())),
                    "The original exit should fit once the boat is removed");
        });
    }

    /** Server thread: clears a site, then builds and lights a ring whose opening starts at bottomLeft. */
    private static void buildLitRing(ServerLevel level, BlockPos bottomLeft, Direction.Axis axis) {
        for (BlockPos p : BlockPos.betweenClosed(bottomLeft.offset(-4, 0, -4), bottomLeft.offset(4, 5, 4))) {
            level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        for (BlockPos p : BlockPos.betweenClosed(bottomLeft.offset(-4, -2, -4), bottomLeft.offset(4, -1, 4))) {
            level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        }
        for (BlockPos p : DWPortalGeometry.INSTANCE.ring(bottomLeft, axis)) {
            level.setBlock(p, DWBlocks.INSTANCE.getPORTAL_FRAME().defaultBlockState(), Block.UPDATE_ALL);
        }
        expect(new DWPortalForcer(level).lightExistingFrameNear(bottomLeft).isPresent(),
                "Ring at " + bottomLeft + " on axis " + axis + " should light");
    }

    /** Scaffolding: moves the player like /tp, then waits for the client to follow and render. */
    private static void teleport(ClientGameTestContext context, TestSingleplayerContext world, TestServerConnection conn,
                                 ResourceKey<Level> dim, Vec3 pos) {
        world.getServer().runOnServer(server -> {
            ServerPlayer sp = conn.getServerPlayer();
            sp.teleportTo(server.getLevel(dim), pos.x, pos.y, pos.z, Set.of(), sp.getYRot(), sp.getXRot(), true);
        });
        context.waitFor(client -> client.player != null && client.level != null
                && client.level.dimension().equals(dim) && client.player.position().distanceToSqr(pos) < 0.01, 400);
        context.waitTicks(5);
        conn.waitForChunksRender();
    }

    /** Clears the portal cooldown left by the previous trip, steps into a portal and waits for arrival. */
    private static void enter(ClientGameTestContext context, TestSingleplayerContext world, TestServerConnection conn,
                              Vec3 inside, ResourceKey<Level> destination) {
        world.getServer().runOnServer(server -> conn.getServerPlayer().setPortalCooldown(0));
        moveBoth(context, world, conn, inside);
        context.waitFor(client -> client.level != null && client.level.dimension().equals(destination), 400);
        context.waitTicks(2);
    }

    /** Runs /time set in the mining dimension and checks the mining clock moved. */
    private static void setTime(TestSingleplayerContext world, int ticks) {
        Long now = world.getServer().computeOnServer(server -> {
            ServerLevel mining = server.getLevel(MINING);
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withLevel(mining), "time set " + ticks);
            return mining.getDefaultClockTime() % 24000L;
        });
        expect(now == ticks, "/time set " + ticks + " in the mining dimension should move its clock, it reads " + now);
    }

    /** Faces west (where the sun sets) a little above the horizon, without the HUD, and captures the sky. */
    private static void skyShot(ClientGameTestContext context, String name) {
        context.runOnClient(client -> {
            if (!client.gui.hud.isHidden()) client.gui.hud.toggle();
            client.player.setYRot(90.0F);
            client.player.setXRot(-8.0F);
        });
        context.waitTicks(20);
        context.takeScreenshot(name);
        context.runOnClient(client -> {
            if (client.gui.hud.isHidden()) client.gui.hud.toggle();
        });
    }

    // ---- crafting ----

    private static int craftFramesOnServer(ServerPlayer player) {
        ContainerLevelAccess access = ContainerLevelAccess.create(player.level(), player.blockPosition());
        for (int i = 0; i < 4; i++) {
            CraftingMenu menu = new CraftingMenu(0, player.getInventory(), access);
            fillCraftingGrid(menu);
            menu.slotsChanged(menu.getSlot(1).container);
            ItemStack result = menu.getSlot(0).getItem();
            expect(result.is(DWItems.INSTANCE.getPORTAL_FRAME()) && result.getCount() == 4,
                    "Portal frame recipe should craft 4 frames, got " + result);
            menu.quickMoveStack(player, 0);
        }
        // Take the crafted frames back out of the server inventory: the caller hands them to the
        // player's main hand on both sides, so keeping a copy here would double the count on screen.
        int total = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.is(DWItems.INSTANCE.getPORTAL_FRAME())) {
                total += stack.getCount();
                player.getInventory().setItem(slot, ItemStack.EMPTY);
            }
        }
        return total;
    }

    private static void fillCraftingGrid(CraftingMenu menu) {
        String[] pattern = {" B ", "BVB", " B "};
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                ItemStack stack = switch (pattern[r].charAt(c)) {
                    case 'B' -> new ItemStack(Items.STONE_BRICKS);
                    case 'V' -> new ItemStack(Items.VINE);
                    default -> ItemStack.EMPTY;
                };
                menu.getSlot(1 + r * 3 + c).set(stack);
            }
        }
    }

    // ---- placement geometry (X-axis portal, interior bottom-left = origin) ----

    private static List<Placement> ringPlacements(BlockPos o) {
        List<Placement> out = new ArrayList<>();
        for (int x = -1; x <= 2; x++) {
            out.add(new Placement(o.offset(x, -1, 0), o.offset(x, -2, 0), Direction.UP));
        }
        for (int x : new int[]{-1, 2}) {
            for (int y = 0; y <= 3; y++) {
                out.add(new Placement(o.offset(x, y, 0), o.offset(x, y - 1, 0), Direction.UP));
            }
        }
        out.add(new Placement(o.offset(0, 3, 0), o.offset(-1, 3, 0), Direction.EAST));
        out.add(new Placement(o.offset(1, 3, 0), o.offset(2, 3, 0), Direction.WEST));
        return out;
    }

    private static boolean ringComplete(ServerLevel level, BlockPos origin) {
        for (Placement p : ringPlacements(origin)) {
            if (!level.getBlockState(p.target()).is(DWBlocks.INSTANCE.getPORTAL_FRAME())) {
                return false;
            }
        }
        return true;
    }

    private static boolean interiorLit(ServerLevel level, BlockPos origin) {
        for (int ix = 0; ix <= 1; ix++) {
            for (int iy = 0; iy <= 2; iy++) {
                if (!level.getBlockState(origin.offset(ix, iy, 0)).is(DWBlocks.INSTANCE.getPORTAL())) {
                    return false;
                }
            }
        }
        return true;
    }

    private static BlockHitResult hitOn(BlockPos neighbor, Direction face) {
        Vec3 hit = new Vec3(
                neighbor.getX() + 0.5 + 0.5 * face.getStepX(),
                neighbor.getY() + 0.5 + 0.5 * face.getStepY(),
                neighbor.getZ() + 0.5 + 0.5 * face.getStepZ());
        return new BlockHitResult(hit, face, neighbor, false);
    }

    /** Stone pad one block below the player's feet, with the surrounding space cleared of air-blocking blocks. */
    private static void buildPad(ServerLevel level, BlockPos feet) {
        for (int x = -3; x <= 4; x++) {
            for (int y = 0; y <= 5; y++) {
                for (int z = -4; z <= 1; z++) {
                    level.setBlock(feet.offset(x, y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        for (int x = -3; x <= 4; x++) {
            for (int z = -4; z <= 1; z++) {
                level.setBlock(feet.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
    }

    // ---- travel helpers ----

    private static void moveBoth(ClientGameTestContext context, TestSingleplayerContext world, TestServerConnection conn, Vec3 pos) {
        context.runOnClient(client -> client.player.setPos(pos.x, pos.y, pos.z));
        world.getServer().runOnServer(server -> conn.getServerPlayer().setPos(pos.x, pos.y, pos.z));
        context.waitTicks(5);
    }

    private static void checkMiningTerrain(ServerLevel mining, BlockPos arrival) {
        expect(mining != null, "Mining dimension should be loaded");
        int rx = arrival.getX() - 4; // reference column clear of the generated frame
        int rz = arrival.getZ();
        expectState(mining, rx, -64, rz, Blocks.BEDROCK);
        // features=true lets vanilla underground decorations replace stone with other rock types,
        // so the subsurface check accepts the stone family rather than stone alone.
        expectStoneFamily(mining, rx, 0, rz);
        expectStoneFamily(mining, rx, 46, rz);
        expectState(mining, rx, 47, rz, Blocks.DIRT);
        expectState(mining, rx, 51, rz, Blocks.DIRT);
        expectState(mining, rx, 52, rz, Blocks.GRASS_BLOCK);
        BlockState above = mining.getBlockState(new BlockPos(rx, 53, rz));
        // Vegetation decorations (short grass, flowers) may occupy this cell; nothing solid may.
        expect(above.isAir() || above.canBeReplaced(), "Nothing solid should sit above the mining surface, found " + above);
        expect(mining.getBlockState(arrival.below()).is(DWBlocks.INSTANCE.getPORTAL_FRAME()),
                "The arrival portal should stand on its frame, which sits on the mining surface");
    }

    /** Aims the client camera at the centre of a portal-sized area, waits for the terrain to render, then captures it. */
    private static void frame(ClientGameTestContext context, TestServerConnection conn, BlockPos portalOrigin, String name) {
        Vec3 target = new Vec3(portalOrigin.getX() + 0.5, portalOrigin.getY() + 1.5, portalOrigin.getZ() + 0.5);
        context.runOnClient(client -> lookAt(client.player, target));
        context.waitTicks(10);
        conn.waitForChunksRender();
        context.takeScreenshot(name);
    }

    private static void lookAt(net.minecraft.world.entity.player.Player player, Vec3 target) {
        double dx = target.x - player.getX();
        double dy = target.y - player.getEyeY();
        double dz = target.z - player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        player.setYRot((float) Math.toDegrees(Math.atan2(-dx, dz)));
        player.setXRot((float) -Math.toDegrees(Math.atan2(dy, horizontal)));
    }

    private static void expectState(ServerLevel level, int x, int y, int z, net.minecraft.world.level.block.Block block) {
        BlockState st = level.getBlockState(new BlockPos(x, y, z));
        expect(st.is(block), "Expected " + block + " at " + x + "," + y + "," + z + " but found " + st);
    }

    private static void expectStoneFamily(ServerLevel level, int x, int y, int z) {
        BlockState st = level.getBlockState(new BlockPos(x, y, z));
        boolean rock = st.is(Blocks.STONE) || st.is(Blocks.TUFF) || st.is(Blocks.DEEPSLATE)
                || st.is(Blocks.GRANITE) || st.is(Blocks.DIORITE) || st.is(Blocks.ANDESITE);
        expect(rock, "Expected stone-family rock at " + x + "," + y + "," + z + " but found " + st);
    }

    private static BlockPos findPortal(ServerLevel level, BlockPos center) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -1; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (level.getBlockState(p).is(DWBlocks.INSTANCE.getPORTAL())) {
                        return p;
                    }
                }
            }
        }
        return null;
    }

    private static String describePlayer(ServerPlayer player, BlockPos portal) {
        ServerLevel level = player.level();
        return "server player dimension=" + level.dimension().identifier()
                + " pos=" + player.blockPosition()
                + " feetBlock=" + level.getBlockState(player.blockPosition())
                + " headBlock=" + level.getBlockState(player.blockPosition().above())
                + " minePortal=" + portal + " block=" + level.getBlockState(portal)
                + " minePortalInMiningLevel=" + describeMining(level.getServer(), portal);
    }

    private static String describeMining(net.minecraft.server.MinecraftServer server, BlockPos portal) {
        ServerLevel mining = server.getLevel(MINING);
        return mining == null ? "null" : String.valueOf(mining.getBlockState(portal));
    }

    private static void expect(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
