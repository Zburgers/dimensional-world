package io.github.realgrond.dimensionalworld.test;

import io.github.realgrond.dimensionalworld.common.registries.DWBlocks;
import io.github.realgrond.dimensionalworld.common.registries.DWDimensions;
import io.github.realgrond.dimensionalworld.common.registries.DWItems;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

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

            // 5. Return: vanilla refreshes the portal cooldown on every tick the player stands inside a
            // portal. The player stepped out at step 4, so the cooldown runs down before re-entry.
            context.waitTicks(PORTAL_TICKS_COOLDOWN);
            moveBoth(context, world, conn, new Vec3(minePortal.getX() + 0.5, minePortal.getY(), minePortal.getZ() + 0.5));
            context.waitTicks(60);
            String returnState = world.getServer().computeOnServer(server -> describePlayer(conn.getServerPlayer(), minePortal));
            Boolean serverBack = world.getServer().computeOnServer(server -> conn.getServerPlayer().level().dimension().equals(Level.OVERWORLD));
            expect(serverBack, "Stepping into the mining portal should return to the overworld. " + returnState);
            context.waitFor(client -> client.level != null && client.level.dimension().equals(Level.OVERWORLD));
            Boolean returned = world.getServer().computeOnServer(server ->
                    interiorLit(server.getLevel(Level.OVERWORLD), s.origin) && ringComplete(server.getLevel(Level.OVERWORLD), s.origin));
            expect(returned, "Returning should land in the original overworld portal, which must still be lit");
            moveBoth(context, world, conn, new Vec3(s.origin.getX() + 0.5, s.origin.getY(), s.origin.getZ() + 2.5));
            frame(context, conn, s.origin, "05-returned-overworld");
        }

        // 6. Persistence: reopen the saved world and confirm both portals and the ring are still there.
        try (TestSingleplayerContext reopened = save.open()) {
            context.waitFor(client -> client.player != null && client.level != null);
            Boolean persisted = reopened.getServer().computeOnServer(server -> {
                ServerLevel overworld = server.getLevel(Level.OVERWORLD);
                ServerLevel mining = server.getLevel(MINING);
                return mining != null
                        && interiorLit(overworld, s.origin)
                        && ringComplete(overworld, s.origin)
                        && mining.getBlockState(s.minePortal).is(DWBlocks.INSTANCE.getPORTAL());
            });
            expect(persisted, "Frames and both portals should persist after save and reload");
            moveBoth(context, reopened, reopened.getConnection(), new Vec3(s.origin.getX() + 0.5, s.origin.getY(), s.origin.getZ() + 2.5));
            frame(context, reopened.getConnection(), s.origin, "06-after-reload");
        }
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
