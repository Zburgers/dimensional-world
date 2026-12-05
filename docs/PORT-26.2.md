# Port notes: NeoForge 1.21.1 → Fabric 26.2

Branch `fabric-26.2`. Mod: RealGrond's Dimensional World (Apache-2.0), mod id `dimensionalworld`.

## Result

- Jar: `build/libs/dimensionalworld-1.0.0+26.2.jar`
- SHA-256: `3a4503676de1d815f5891bb6417baed6565d7f2b5ccddc36a7fa001e66b858cb`
- Sources jar: `build/libs/dimensionalworld-1.0.0+26.2-sources.jar`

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
| Mixin config | `dimensionalworld.mixins.json` | removed |

## Deviations from the NeoForge build

1. **FLK version.** The brief asked for fabric-language-kotlin 1.14.4+kotlin.2.5.0. That version requires Fabric Loader 0.19.5 or newer, which conflicts with the pinned loader 0.19.3. This port uses 1.13.13+kotlin.2.4.10.
2. **Datagen removed.** Recipes, models, lang, worldgen and the dimension type are hand-written JSON. There is no `runData` task.
3. **Fixed time.** The dimension type sets `has_fixed_time: true`. The original fixed-time value could not be expressed in the 26.2 dimension type as used here.
4. **Teleport.** `TeleportTransition` uses the 6-argument form with an absolute rotation.
5. **Height.** `logicalHeight` does not exist in 26.2. It is replaced with `getMinY()`, `getMaxY() + 1` and `getHeight()` from `LevelHeightAccessor`.
6. **Portal entry in tests.** The client test moves the player onto the portal block by position. It does not walk a path into the portal.
7. **Datapack dimensions in server GameTests.** The GameTest server's "Test Level" only instantiates vanilla dimensions. The server test therefore checks the dimension type in the registry. The loaded dimension and its travel are verified by the client test and the dedicated-server boot.
8. **Server-side crafting in the test.** Vanilla `CraftingMenu` computes its result only on the server. The client test crafts on the server with a `CraftingMenu` and mirrors the frame stack into the client's hand.
9. **Terrain checks relaxed for `features: true`.** Decorations in the flat generator can replace stone with tuff and add vegetation. The terrain check accepts the stone family, and the surface check accepts any block that `canBeReplaced`.
10. **Return trip waits out the portal cooldown.** Vanilla refreshes the portal cooldown on every tick a player stands inside a portal. The return trip steps out, waits 320 ticks, then re-enters.
11. **Item caption.** The hotbar caption for the frame item showed the raw key `item.dimensionalworld.portal_frame` because the lang file had only the block key. `item.dimensionalworld.portal_frame` was added. Found during screenshot inspection.

## Tests

### Server GameTests (`src/gametest/java/.../DimensionalWorldGameTests.java`)

Run with `./gradlew runGameTest` (also run by `build`). 5 of 5 required tests passed, including the stock `minecraft:default` test.

- `contentIsRegistered`: the portal, frame, Ender Gem and frame item are registered under the expected ids.
- `miningDimensionTypeIsInDatapackRegistry`: the mining dimension type is present in the datapack registry.
- `frameWithAllBricksLightsInterior`: a complete 4×5 frame of portal frame blocks lights a 2×3 X-axis interior.
- `frameWithForeignBlockDoesNotLight`: one stone border block prevents lighting, and the interior stays unlit.

### Client GameTests (`src/gametest/java/.../DimensionalWorldClientTests.java`)

Run with `./gradlew runClientGameTest` under Xvfb. Steps:

1. Craft frames on the server (16 frames across four crafts), check the inventory.
2. Place 14 frames through the real input path (`useItemOn`) and check the ring is complete.
3. Right-click the bottom frame with the Ender Gem. Check the interior is lit and the gem is consumed.
4. Travel into the mining dimension. Check the terrain column: bedrock at −64, stone family at y=0 and y=46, dirt at 47 and 51, grass at 52, and a replaceable block above the surface. Check the arrival portal.
5. Wait out the cooldown, return to the Overworld, and check the interior and ring are still there.
6. Close and reopen the save. Check the mining dimension level exists, the Overworld interior is lit, the ring is complete, and the mining-side portal is still a portal block.

## Screenshots

Captured by the final client run, in `build/run/clientGameTest/screenshots/`:

| File | Shows |
|---|---|
| `0000_01-crafted-frames.png` | Crafted frames in the hotbar, caption "Dimensional Portal Frame" |
| `0001_02-frame-placed.png` | Complete frame, open 2×3 interior, recipe-unlock toast |
| `0002_03-portal-lit.png` | Lit portal after the Ender Gem is used |
| `0003_04-mining-arrival.png` | Lit portal at the mining-dimension side. See gap 1 below |
| `0004_05-returned-overworld.png` | Lit Overworld portal after the return trip |
| `0005_06-after-reload.png` | Lit Overworld portal after reopening the save |

All six were inspected.

## Verification log

| Gate | Command | Result |
|---|---|---|
| Clean build (final jar) | `flock /tmp/mcmods-game.lock ./gradlew clean build` | `BUILD SUCCESSFUL`; 5 of 5 server GameTests passed (`/tmp/dw-build-final3.log`) |
| Client GameTests (final jar) | `xvfb-run -a ./gradlew runClientGameTest` under the lock | `BUILD SUCCESSFUL`, six steps passed (`/tmp/dw-client13.log`) |
| Client GameTests (screenshot regeneration) | same command, rerun after the screenshots were lost | `BUILD SUCCESSFUL`, `CLIENT_EXIT=0`; regenerated the six screenshots (`/tmp/dw-client14.log`) |
| Dedicated server boot (final jar) | `./gradlew runServer` under the lock, stopped after 170 s | `Done (0.632s)`, mining dimension saves on shutdown, no mod errors, `SERVER_EXIT=0` (`/tmp/dw-server3.log`). An earlier boot on the pre-lang build gave `Done (6.408s)` (`/tmp/dw-server2.log`) |

The `runClientGameTest` logs contain Realms and 401 errors from `authlib` (no logged-in account in the test client). They are not mod errors.

The Loom warning "Class path entries reference missing files" names `build/classes/java/main` and `build/classes/kotlin/gametest`. Both directories are absent because `main` has no Java sources and the gametest Kotlin is empty. The game loads anyway. The warning is cosmetic.

## Known gaps

1. **Screenshot 04 does not prove the mining dimension visually.** The image is a lit portal from the arrival side, with grass and a tree at the left edge. Nothing in the frame is unique to the mining dimension. The arrival is confirmed by the server-side dimension assertions in the client test, not by the image.
2. **Client GameTests are not in CI.** They need a display. CI runs `./gradlew --no-daemon clean build`, which includes the server GameTests only.
3. **Release workflow is disabled.** `release.yml` has `if: false` on its publish job. The Modrinth dependency IDs for Fabric API and fabric-language-kotlin are not verified, so none are set.
4. **Fixed time** is not preserved as a value (deviation 3).
5. **FLK version** is older than the brief asked for (deviation 1).

## Process notes

- Early `./gradlew build` and `runGameTest` runs were started without `flock /tmp/mcmods-game.lock`, against the brief. Every run after that used the lock.
- One build failed with `Gradle build daemon disappeared unexpectedly` while the server GameTests were running. It was re-run from scratch under the lock.
- `./gradlew --stop` was not used.
