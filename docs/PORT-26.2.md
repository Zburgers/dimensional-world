# Port notes: NeoForge 1.21.1 → Fabric 26.2

Branch `fabric-26.2`. Mod: RealGrond's Dimensional World (Apache-2.0), mod id `dimensionalworld`.

## Result

- Jar: `build/libs/dimensionalworld-1.0.0+26.2.jar`
- SHA-256: `3e30f94a177a7b6d28cda6d0c1076c8fc40807a837b7b2679991995d170c44e2`
- Sources jar: `build/libs/dimensionalworld-1.0.0+26.2-sources.jar`
- Built from `c586034` (review round 2) with `clean build`. Later commits change only this document. The jar has fixed entry timestamps (1980-02-01).

## Versions

| Component | Version |
|---|---|
| Minecraft | 26.2 (unobfuscated, no mappings dependency) |
| Fabric Loader | 0.19.3 |
| Fabric API | 0.156.0+26.2 |
| fabric-language-kotlin | 1.13.13+kotlin.2.4.10 |
| Kotlin | 2.4.10 |
| Fabric Loom | 1.17.20 |
| Java toolchain | 25 |
| Gradle wrapper | 9.5.1 |

## Feature mapping

| Feature | NeoForge 1.21.1 | Fabric 26.2 |
|---|---|---|
| Registration | `DeferredRegister` | `Registry.register` with `setId(...)` (`DWBlocks`, `DWItems`, `DWDimensions`) |
| Portal block | NeoForge portal | `PortalBlock` implements `Portal`: destination toggles Overworld ↔ mining dimension, transition time 0, local transition `NONE` |
| Portal frame | block and recipe | `PortalFrame` block; recipe JSON under `data/dimensionalworld/recipe/` |
| Ender Gem | item | `ArtifactEnderGem.useOn` lights an existing frame through `DWPortalForcer` and consumes the gem; blocked in Nether and End |
| Frame validation and interior | portal logic | `DWPortalForcer`: `PortalShape`, `BlockUtil.getLargestRectangleAround`, `BlockUtil.FoundRectangle` |
| Creative tab | `CreativeModeTab` registration | `CreativeModeTab.builder(Row.TOP, 0)` |
| Dimension and dimension type | datapack, generated | hand-written datapack JSON under `src/main/resources/data/dimensionalworld/` |
| Mod metadata | `neoforge.mods.toml` | `fabric.mod.json` with the Kotlin entrypoint adapter |
| Language | datagen | hand-written `assets/dimensionalworld/lang/en_us.json` |
| Models, blockstates, items | datagen | hand-written JSON under `assets/dimensionalworld/` |
| Recipes | datagen | hand-written JSON (plain-string ingredients, 26.2 format) |
| Datagen | `DataGenerators.kt`, `runData` | removed |
| Mixin config | `dimensionalworld.mixins.json` (empty) | `dimensionalworld.mixins.json` with one mixin, `PoiManagerMixin` (see "Exit lookup and existing worlds") |
| Exit lookup | 128-block spiral of `getBlockState` calls | POI type `dimensionalworld:portal` (`DWPoi`, `PoiHelper.register`), queried like vanilla's `PortalForcer` |
| Fluid resistance | inherited from the nether portal block | `PortalBlock` implements `LiquidBlockContainer` and refuses every fluid |

## Deviations from the NeoForge build

1. **FLK version.** The brief asked for fabric-language-kotlin 1.14.4+kotlin.2.5.0. That version requires Fabric Loader 0.19.5 or newer, which conflicts with the pinned loader 0.19.3. This port uses 1.13.13+kotlin.2.4.10.
2. **Datagen removed.** Recipes, models, lang, worldgen and the dimension type are hand-written JSON. There is no `runData` task.
3. **Fixed time.** 26.2 has no `fixed_time` field. The original `fixed_time: 12000` is reproduced with a constant timeline, `dimensionalworld:mining_sunset`. Every visual and gameplay track holds vanilla's Overworld value at tick 12000: sun, moon and star angles, sky, fog, cloud and sky-light colours, sunrise/sunset colour, star brightness, `sky_light_factor` and `sky_light_level`, plus the night-only behaviour flags. The dimension type sets `has_fixed_time: true` and `default_clock: minecraft:overworld`, and its timeline tag is `#minecraft:universal`, `minecraft:moon` and `dimensionalworld:mining_sunset`. The day timeline is left out, so `/time set` and the passing day do not move the sky. The moon phase still follows the Overworld clock. `MiningSkyGameTests` compares every layered attribute with the Overworld at tick 12000, at several clock values. The client test takes screenshots at `/time set 1000`, at `/time set 18000` and after a reload, and the sky is the same in all three (screenshots 05, 06 and 14).
4. **Teleport.** `TeleportTransition` uses the 6-argument form with an absolute rotation.
5. **Height.** `Level.getLogicalHeight()` exists in 26.2 and is used. Portal search and creation are bounded by `getMinY()` and `topY = min(getMaxY(), getMinY() + getLogicalHeight() - 1)`, the inclusive form of the original `min(maxBuildHeight, minBuildHeight + logicalHeight) - 1`. An earlier version of this port used the build height instead, which was wrong.
6. **Portal entry in tests.** The client test moves the player onto the portal block by position. It does not walk a path into the portal.
7. **Datapack dimensions in server GameTests.** The GameTest server's "Test Level" only instantiates vanilla dimensions. The server test therefore checks the dimension type in the registry. The loaded dimension and its travel are verified by the client test and the dedicated-server boot.
8. **Server-side crafting in the test.** Vanilla `CraftingMenu` computes its result only on the server. The client test crafts on the server with a `CraftingMenu` and mirrors the frame stack into the client's hand.
9. **Terrain checks relaxed for `features: true`.** Decorations in the flat generator can replace stone with tuff and add vegetation. The terrain check accepts the stone family, and the surface check accepts any block that `canBeReplaced`.
10. **Portal cooldown in tests.** Vanilla refreshes the portal cooldown on every tick an entity stands inside a portal. The first return trip steps out and waits 320 ticks. The later trips clear the cooldown on the server (`setPortalCooldown(0)`) before re-entering, and the pig is sent back the same way instead of waiting out its 300 ticks.
11. **Item caption.** The hotbar caption for the frame item showed the raw key `item.dimensionalworld.portal_frame` because the lang file had only the block key. `item.dimensionalworld.portal_frame` was added. Found during screenshot inspection.
12. **`nether_portal_spawns_piglin` is `true`, not dropped.** The review asked to drop `nether_portal_spawns_piglin: false` because the original had `natural: true`. In 26.2 the attribute defaults to `false` (`EnvironmentAttributes.NETHER_PORTAL_SPAWNS_PIGLINS`), so dropping the line would keep `false`. Setting it to `true` is what reproduces `natural: true`, matching the vanilla Overworld. `MiningSkyGameTests.miningDimensionRulesMatchOriginal` asserts it.
13. **Portal break rule.** See "Portal validation" below. The original's rule was accidental. This port uses the intended rule: a ring stays lit while it is intact and clears when any frame block, corners included, is removed.
14. **Forced exits never trap.** See "Forced exit safety" below. The original could build an exit at the world border or the height limit, or bury the player in solid rock.
15. **Exit lookup uses POI.** The original scanned every block in a 257×257 square, generating chunks as it went. This port registers a POI type for the portal block and looks it up like vanilla's `PortalForcer`. The search square (128 blocks each way) and the nearest-first order are the same. See "Exit lookup and existing worlds".
16. **Fluids.** The original portal block has no fluid handling of its own. It does not block motion and is not one of the blocks `FlowingFluid` excludes by identity (the nether portal is), so water and lava could flow into the opening and break it. The portal now refuses fluids (`LiquidBlockContainer.canPlaceLiquid` returns `false`), which is the same result vanilla gets for the nether portal through `FlowingFluid`. A forced exit also seals any fluid next to the cells it clears.
17. **Riding groups.** The original teleported the root entity and let passengers clip into blocks. This port checks every passenger at the offset vanilla's `teleportCrossDimension` gives it, and cancels the trip if any of them would be inside a block or outside the border.

## Saves

The original is NeoForge-only, so no Fabric saves of this mod exist. Loading a NeoForge 1.21.1 save with this port is out of scope and untested.

## Dimension type mapping

Upstream `mining_dimension_type.json` (1.21.1 datagen) mapped to the 26.2 format:

| 1.21.1 field | Value | 26.2 equivalent | Value |
|---|---|---|---|
| `fixed_time` | `12000` | timeline `dimensionalworld:mining_sunset` + `has_fixed_time` + `default_clock` | constant tick-12000 values; `true`; `minecraft:overworld` (deviation 3) |
| `has_raids` | `false` | attribute `minecraft:gameplay/can_start_raid` | `false` |
| `natural` | `true` | attribute `minecraft:gameplay/nether_portal_spawns_piglin` | `true` (deviation 12) |
| `piglin_safe` | `true` | attribute `minecraft:gameplay/piglins_zombify` | `false` |
| `bed_works` | `false` | attribute `minecraft:gameplay/bed_rule` | `can_sleep: never`, `can_set_spawn: never`, `explodes: true`, vanilla "no sleep" message |
| `respawn_anchor_works` | `false` | attribute `minecraft:gameplay/respawn_anchor_works` | `false` |
| `ultrawarm` | `false` | attributes `water_evaporates`, `fast_lava` and the rest | left at their defaults (`false`) |
| `effects` | `minecraft:overworld` | `skybox` + Overworld audio and visual attributes | `overworld`; Overworld music, cave ambience, sky, fog and cloud colours, cloud height, ambient light colour |
| `ambient_light` | `1.0` | `ambient_light` | `1.0` |
| `has_skylight` | `true` | `has_skylight` | `true` |
| `has_ceiling` | `false` | `has_ceiling` | `false` |
| `coordinate_scale` | `1.0` | `coordinate_scale` | `1.0` |
| `min_y` / `height` / `logical_height` | `-64` / `256` / `256` | same fields | `-64` / `256` / `256` |
| `infiniburn` | `#minecraft:infiniburn_overworld` | `infiniburn` | same |
| `monster_spawn_light_level` / `monster_spawn_block_light_limit` | `0` / `0` | same fields | `0` / `0` |
| (none) | | `has_ender_dragon_fight` | `false` |

## Portal validation

The original `PortalBlock.updateShape` cleared a portal cell when a vertical or in-axis neighbour that was not portal changed, and vanilla's `PortalShape(level, pos, axis).isComplete` was false. That vanilla check looks for an obsidian frame, so it is never true for a DW ring. As a result, removing or replacing an edge block next to the opening cleared the portal, but removing a corner left the opening lit inside a broken ring, because corners only touch the opening diagonally and never send it a shape update.

This port shares one geometry helper, `DWPortalGeometry`, between lighting (`DWPortalForcer.lightExistingFrameNear`), creation (`createPortal`) and revalidation (`PortalBlock.updateShape`, `PortalFrame.affectNeighborsAfterRemoval`). A portal cell stays as long as it belongs to a full 2×3 opening of DW portal on its axis inside an intact 4×5 ring of portal frames, corners included. Removing any frame block runs `affectNeighborsAfterRemoval`. That hook checks the portal cells in the 3×3×3 box around the removed block and clears those whose ring is no longer intact. Their neighbours then fail `updateShape`, which clears the rest of the opening.

## Forced exit safety

`DWPortalForcer.createPortal` keeps the original search: the 16-block spiral, its one-block column offset against the axis, the footing rule (`isFaceSturdy(UP)`), and the preference for a site with free space on both sides over a site with space on one side. Every candidate is now planned, checked and only then written:

1. **Candidates, in order.** Sites with space on both sides (no clearing). Then each one-sided site: first with an existing lane on either side (a sturdy floor and two passable, fluid-free cells in front of both opening columns), then with a cleared lane on either side (frame floor if not sturdy, three cells of air above it). Then the fallback positions: the original fallback (y clamped to `[minY + 1, topY - 9]`, clamped to the border) and positions up to 3 blocks away by distance, each with a vanilla-style pocket (frame floor, air on both sides of the opening).
2. **Plan.** The clearing, the 14 ring blocks and the 6 interior cells go into one ordered map. Ring and interior are inserted after the clearing, so a ring block never gets overwritten by pocket air.
3. **Seals.** Any neighbour of a planned air cell that holds a fluid, or a falling block (sand, gravel) directly above it, becomes a frame block in the plan, written first.
4. **Protection.** Every planned edit must pass `mayReplace`: inside the build height and the border, and the current block has no block entity, is not unbreakable (destroy speed < 0), is not in `#minecraft:features_cannot_replace`, and is not an existing portal frame. A candidate with any blocked edit is dropped as a whole.
5. **Arrival.** `DWTravel` passes an arrival check. It runs against an overlay of the planned blocks on the level (`PlannedBlocks`), so the arrival box and passenger boxes are tested before anything is written.
6. **Commit.** Only a candidate that passes both checks is written. If every candidate fails on both axes, nothing is written, `getPortalDestination` returns `null`, a WARN is logged, and the entity stays at the source portal.

`DWTravel.findExit` handles existing exits the same way. It walks the POI results nearest first, skips portals outside the target border, and uses the first one where `findCollisionFreePosition` (or the raw arrival point) gives a box that is collision-free, inside `WorldBorder.isWithinBounds(AABB)`, and leaves every passenger collision-free and inside the border. Only when no existing exit fits does it create one.

## Exit lookup and existing worlds

The lookup is `PoiManager.ensureLoadedAndValid(level, pos, 128)` followed by `getInSquare(dimensionalworld:portal, pos, 128, ANY)`, filtered to the logical height and the border, sorted by distance and then by Y. This matches vanilla's `PortalForcer`. `ensureLoadedAndValid` loads chunks only up to the `FULL` status of chunks that already exist on disk. It does not generate new terrain the way the original scan did.

POI records are added through `ServerLevel.updatePOIOnBlockStateChange`, which defers the change to the next server task. A portal lit in one tick is indexed in the next. This is the same as vanilla nether portals.

Worlds that already contain DW portals from an earlier build of this port were saved without POI records for them. On chunk load, vanilla calls `PoiManager.checkConsistencyWithBlocks` for every section:

- A section with no stored POI data that may hold POI blocks is rescanned by vanilla. DW portals in it are indexed with no help.
- A section whose stored POI data is marked valid (because it held another POI, a bed for example) is not rescanned by vanilla. `PoiManagerMixin` injects at the `TAIL` of `checkConsistencyWithBlocks`. If the section's palette may contain a DW portal, it adds a record for every DW portal cell that has none.

The mixin target `PoiManager.checkConsistencyWithBlocks(SectionPos, LevelChunkSection)` was checked against the 26.2 sources. The mixin config has `required: true` and `defaultRequire: 1`, so a missing target fails at startup.

## Tests

### Server GameTests (`src/gametest/java/.../DimensionalWorldGameTests.java`)

Run with `./gradlew runGameTest` (also run by `build`). 23 of 23 required tests passed, including the stock `minecraft:default` test.

`DimensionalWorldGameTests`:

- `contentIsRegistered`: the portal, frame, Ender Gem and frame item are registered under the expected ids.
- `miningDimensionTypeIsInDatapackRegistry`: the mining dimension type is present in the datapack registry.
- `frameWithAllBricksLightsInterior`: a complete 4×5 frame of portal frame blocks lights a 2×3 X-axis interior.
- `frameWithForeignBlockDoesNotLight`: one stone border block prevents lighting, and the interior stays unlit.

`MiningSkyGameTests`:

- `miningSkyMatchesOverworldSunsetAtAnyTime`: every layered environment attribute in the mining dimension equals the Overworld's at tick 12000, at several clock values.
- `miningSkyLightIsFullAndMonstersDoNotBurn`: sky darkening is 0 and monsters do not burn at any clock value, as `Level.isDay()` was false under the original `fixed_time`.
- `miningDimensionRulesMatchOriginal`: raids, piglins, respawn anchors, beds, water, lava, ambient light, skylight and ceiling match the mapping table.

`PortalShapeGameTests`:

- `intactRingSurvivesNeighbourUpdatesX` / `Z`: shape and neighbour updates from every ring and opening cell, and blocks placed and removed in front of and behind every opening cell, leave the portal lit.
- `removingAnyRingBlockClearsOpeningX` / `Z`: for each of the 14 ring blocks, corners included, a freshly lit ring loses its whole opening when that block is removed. With the `PortalFrame` hook disabled, the test fails at ring block 0 (a corner), as expected.
- `forcedExitInSolidStoneLeavesWalkableLanes`: with solid stone from `getMinY()` to the logical top over a 43×43 area, `createPortal` on each axis builds a ring inside the bounds, lights it, and leaves a sturdy floor and room for a player-sized box in the opening and on both sides.

`PortalTravelGameTests` (review round 2). The tests that depend on the POI index start 5 ticks after the exits are built, because POI changes are deferred by one server task:

- `existingExitOutsideBorderIsSkipped` (finding 1): two exits 20 blocks apart. With the level border the near one is used. With a border that excludes the near one, the far one is used, the arrival box is inside the border, and no block changes.
- `noExitInsideBorderCancelsTravelWithoutEdits` (findings 1, 2): an exit with a 3.5-block border around it. `findExit` returns `null` and a 41×41 snapshot around it is unchanged.
- `fallbackPocketSkipsBlockEntitiesAndBedrock` (finding 2): solid stone, with a barrel holding 7 diamonds (X axis) or bedrock (Z axis) inside the first fallback pocket. The forcer moves to another fallback site, lights it with lanes on both sides, and the barrel and its contents or the bedrock are untouched.
- `clearedLaneSkipsBlockEntity` (finding 2): a one-sided slot with a barrel where the first lane would be cleared. The portal is built in the slot, the barrel is intact, and the other lane is cleared and walkable.
- `litPortalHoldsBackWaterAndLava` (finding 3): water in front of the bottom row and lava behind the middle row of a lit portal. A control water source flows normally. The portal is still lit after 80 ticks.
- `forcedExitSealsAdjacentFluids` (finding 3): a forced exit in stone with water above one lane, lava and sand above the other, water beyond the lane end, and water behind the seal blocks. The fluid and sand cells become frames, no fluid touches a cleared cell, and after 100 ticks the control cavity has flowed, the portal is lit, and both lanes are dry.
- `exitLookupUsesPoiIndex` (finding 4): a lit exit has POI records. It is found from 100 blocks away in both directions and not from 200.
- `poiHealIndexesPortalsMissingFromStoredData` (finding 4): the POI records of a lit exit are removed, the lookup is empty, then `checkConsistencyWithBlocks` on its section (the chunk-load path) indexes all 6 cells again.
- `mountedGroupTooTallStaysPutWithoutEdits` (finding 5): an iron golem riding a chicken. The chicken alone fits the 3-high opening, the group does not. `findExit` returns `null` and nothing changes. After the golem dismounts, the chicken uses the exit.
- `smallMountedGroupArrivesTogether` (finding 5): a baby zombie on a chicken arrives together, and the rider's box at its transferred offset is collision-free and inside the border.

Mutation check: with the fluid refusal, the seals, the block-entity and unbreakable protection, the border check in `groupFits`, the passenger check, and the mixin each disabled in one run, 8 tests fail: every test above except `exitLookupUsesPoiIndex` (no mutation targeted it) and `smallMountedGroupArrivesTogether` (a positive case). All changes were restored.

### Client GameTests (`src/gametest/java/.../DimensionalWorldClientTests.java`)

Run with `./gradlew runClientGameTest` under Xvfb. Steps:

1. Craft frames on the server (16 frames across four crafts), check the inventory.
2. Place 14 frames through the real input path (`useItemOn`) and check the ring is complete.
3. Right-click the bottom frame with the Ender Gem. Check the interior is lit and the gem is consumed.
4. Travel into the mining dimension. Check the terrain column: bedrock at −64, stone family at y=0 and y=46, dirt at 47 and 51, grass at 52, and a replaceable block above the surface. Check the arrival: right dimension, collision-free box, sturdy floor under the player's footprint, and an intact lit DW portal within one block. Take sky screenshots at `/time set 1000` and `/time set 18000`.
5. Wait out the cooldown and return to the Overworld. Check the arrival the same way and check the player is inside the original ring's opening.
6. A pig goes through the X-axis portal and back. It keeps its UUID, arrives next to the mining portal, and returns into the original opening with no collision.
7. Enter a Z-axis portal. Check the arrival and that the exit portal is on the Z axis.
8. A lit mining-dimension portal with no Overworld partner creates an Overworld exit within 17 blocks.
9. Fill the mining side of a new Overworld portal with stone up to the logical top over a 45×45 area, then enter. Check the arrival and that a player box fits one block in front of or behind the arrival spot on a sturdy floor.
9b. Place a water source in front of the top row of a lit X-axis portal and wait 60 ticks. Check the water reached the floor in front, the portal is still lit, and no portal cell holds a fluid. On the client, check that the particle sprite of both portal states (X and Z) is `dimensionalworld:block/portal` (finding 6: before the fix, the models had no `particle` texture and broke into missing-texture particles).
10. Close and reopen the save. Check the mining dimension level exists, the Overworld interior is lit, the ring is complete, and the mining-side portal is still a portal block. Set the time to 18000 and take the mining sky screenshot again.

## Screenshots

Captured by the final client run, in `build/run/clientGameTest/screenshots/`:

| File | Shows |
|---|---|
| `0000_01-crafted-frames.png` | Flat Overworld; crafted frames in the hotbar, caption "Dimensional Portal Frame" |
| `0001_02-frame-placed.png` | Complete mossy-stone ring around an open 2×3 opening, recipe-unlock toast |
| `0002_03-portal-lit.png` | Teal DW portal filling the ring after the Ender Gem is used |
| `0003_04-mining-arrival.png` | Lit portal at the mining-dimension side, grass and a tree at the left edge |
| `0004_05-mining-sky-time-1000.png` | Mining dimension, HUD hidden, facing west: sun low on the horizon, orange sunset glow, flat grass |
| `0005_06-mining-sky-time-18000.png` | Same view after `/time set 18000`: the same sunset, pixel-for-pixel the same layout |
| `0006_07-overworld-sky-time-18000.png` | Overworld at 18000 for contrast: night sky with stars, dark flat terrain |
| `0007_08-returned-overworld.png` | Lit Overworld portal after the return trip |
| `0008_09-pig-back-in-overworld.png` | The test pig back in front of the original lit Overworld portal |
| `0009_10-z-axis-portal.png` | Lit Z-axis portal after a Z-axis trip |
| `0010_11-overworld-exit-created.png` | The Overworld exit built for the unpartnered mining portal |
| `0011_12-forced-exit-in-stone.png` | View from the cleared lane in solid stone: the lit portal fills the frame, a frame block on the right, dark all round because the pocket is sealed in stone. It cannot show the lane itself; the assertions in step 9 and `forcedExitInSolidStoneLeavesWalkableLanes` cover it |
| `0012_12b-water-against-portal.png` | Water poured in front of the lit portal's top row falls down the front of the opening and spreads over the floor; the teal portal is still lit behind it |
| `0013_13-after-reload.png` | Lit Overworld portal after reopening the save |
| `0014_14-mining-sky-after-reload.png` | Mining dimension after the reload at clock 18000: the same sunset as 05 and 06 (one bee in view) |

All fifteen were captured by the round-2 client run on the code of `c586034`. Shots 11, 12 and 12b were opened and inspected in round 2; the others were inspected in round 1 and their steps are unchanged. The final `clean build` deleted `build/run/`, so the files are no longer on disk; re-run `runClientGameTest` to regenerate them.

## Verification log

| Gate | Command | Result |
|---|---|---|
| Clean build (final jar) | `export JAVA_HOME=/home/naki/.local/opt/android-studio/jbr; flock /tmp/mcmods-game.lock ./gradlew clean build --offline` | `BUILD SUCCESSFUL in 2m 35s`; "All 23 required tests passed" |
| Client GameTests | `ALSOFT_DRIVERS=null flock /tmp/mcmods-game.lock xvfb-run -a ./gradlew runClientGameTest --offline` | `BUILD SUCCESSFUL in 2m 20s`, exit 0, 15 screenshots including `12b-water-against-portal` |
| Dedicated server boot | `flock /tmp/mcmods-game.lock sh -c '(sleep 150; echo stop) \| ./gradlew runServer --offline'` | `Done (0.683s)`, `Stopping the server` on `stop`, `dimensionalworld:mining_dimension` saved at startup and on stop, exit 0, no WARN or ERROR lines, mixin config loaded (`required: true`). The first attempt used `(sleep 150; echo stop) \| flock …`: the lock was held by another project's run and the build took most of the 150 s, so `stop` arrived 8 s after startup and logged "An unexpected error occurred while trying to execute that command", and the server stayed up. It was stopped and re-run with the timer started inside the lock |
| Jar audit | `unzip -p build/libs/dimensionalworld-1.0.0+26.2.jar fabric.mod.json`; `unzip -l` | version `1.0.0+26.2` expanded, `main` entrypoint `io.github.realgrond.dimensionalworld.common.Dimensionalworld` present in the jar, `fabric-api` `>=0.156.0+26.2`, `mixins: [dimensionalworld.mixins.json]`; `PoiManagerMixin`, `DWPoi`, `DWTravel` and both portal models are in the jar |
| Round-2 mutation check | `runGameTest` with the fluid refusal, the seals, the block-entity and unbreakable protection, the border check in `groupFits`, the passenger check and the mixin disabled | 8 `PortalTravelGameTests` fail, each on its own assertion; all changes restored |
| No Forge references | `grep -rn "net.minecraftforge\|net.neoforged" src` | no matches (exit 1) |
| Portal-frame hook mutation check | `PortalShapeGameTests` with `PortalFrame.affectNeighborsAfterRemoval` disabled | `removingAnyRingBlockClearsOpening*` fail at ring block 0 (a corner); hook restored |

The `runClientGameTest` logs contain Realms and 401 errors from `authlib` (no logged-in account in the test client). They are not mod errors.

The Loom warning "Class path entries reference missing files" names `build/classes/java/main` and `build/classes/kotlin/gametest`. Both directories are absent because `main` has no Java sources and the gametest Kotlin is empty. The game loads anyway. The warning is cosmetic.

## Known gaps

1. **Screenshot 04 does not prove the mining dimension on its own.** It shows a lit portal from the arrival side, with grass and a tree at the left edge. Screenshots 05, 06 and 14 do: they are in the mining dimension and show a sunset at clock 1000 and 18000, while the Overworld at 18000 (07) is night.
2. **Client GameTests are not in CI.** They need a display. CI runs `./gradlew --no-daemon clean build`, which includes the server GameTests only.
3. **Release workflow is disabled.** `release.yml` has `if: false` on its publish job. The Modrinth dependency IDs for Fabric API and fabric-language-kotlin are not verified, so none are set.
4. **FLK version** is older than the brief asked for (deviation 1).
5. **Tall riding groups are declined.** The opening is 3 blocks high. A group taller than that, such as an iron golem on a chicken, is refused rather than clipped, and the entities stay at the source portal. Players get no message; a WARN is logged on the server. Player-on-mount groups (horse, camel) are not tested.
6. **POI timing.** A portal lit in one tick is indexed one server task later, as vanilla nether portals are. A trip in that same tick does not see the new exit.
7. **Particle check is client-only.** Finding 6 is verified in the client test (step 9b) through the baked model's particle sprite. No server test covers it, because the server has no models.
8. **Break and survive in the client.** The break and survive rules are tested by server GameTests only, not through player block-breaking in the client test.
9. **Screenshot 12** cannot show the cleared lane, because the pocket is enclosed in stone (see Screenshots).
10. **NeoForge save upgrade** is out of scope and untested (see Saves).

## Process notes

- Early `./gradlew build` and `runGameTest` runs were started without `flock /tmp/mcmods-game.lock`, against the brief. Every run after that used the lock.
- One build failed with `Gradle build daemon disappeared unexpectedly` while the server GameTests were running. It was re-run from scratch under the lock.
- `./gradlew --stop` was not used.
- Review-fix round (findings 1–7): every game launch ran under `flock /tmp/mcmods-game.lock` with `--offline`.
- Review round 2 (findings 1–6): every game launch ran under the lock with `--offline`. Decompiled 26.2 sources were extracted to `/tmp` to check the mixin target and APIs, then deleted.
