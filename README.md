# RealGronds Dimensional World

A lightweight mining-dimension mod inspired by Aroma1997's Dimensional World. Simple to set up, safe to quarry, and keeps your Overworld pristine.

Not affiliated with or endorsed by Aroma1997.

## Features
- Mining Dimension: A flat, stone‑heavy world intended for automation and large‑scale mining.
  - Plains biome, decoration enabled, with mineshafts for some exploration variety.
- Simple Portal:
  - Build a 4×5 frame (outside size) using Dimensional World Portal Frame blocks, leaving a 2×3 hole.
  - Light it with the Artifact Ender Gem. Portals toggle between the Overworld and the mining dimension.
  - Portals can’t be lit or used in the Nether or the End.
  - If no exit portal exists at the destination, one is generated nearby (world‑border aware).

## Requirements
- Minecraft 26.2
- Fabric Loader 0.19.3 or newer
- Fabric API 0.156.0+26.2 (tested version)
- Java 25
- fabric-language-kotlin 1.13.13+kotlin.2.4.10 (runtime dependency)

## Installation
1. Install Fabric Loader 0.19.3 or newer for Minecraft 26.2.
2. Download and place the following in your mods folder:
   - This mod’s jar (dimensionalworld-<version>.jar)
   - Fabric API 0.156.0+26.2
   - fabric-language-kotlin 1.13.13+kotlin.2.4.10
3. Start the game.

## Crafting

#### Artifact Ender Gem
![](./imgs/recipe_endergem.png)
 
#### Portal Frame
![](./imgs/recipe_portal_frame.png)

## How to build the portal
- Make a rectangular frame 4 blocks tall and 5 blocks wide on the outside using the Portal Frame block.
- Leave a 2×3 interior opening.
- Use the Artifact Ender Gem on a block face adjacent to the interior to light it (Overworld only).
- Enter the portal to travel to the mining dimension; re‑enter to return.

Notes
- Lighting/using portals in the Nether/End is intentionally blocked.
- The Ender Gem will be consumed when lighting the portal.

## World generation
- Flat, mining‑friendly layout (stone‑focused) with plains biome and mineshafts.
- Designed for performance and automation.

## Developer guide
- Tech stack: Kotlin 2.4.10 + Fabric Loom 1.17.20, targeting unobfuscated Minecraft 26.2 (no mappings dependency)
- Java toolchain: 25
- Recipes, worldgen and the dimension type are hand-written JSON under `src/main/resources/data/`. There is no datagen task.

Build
```bash
./gradlew build
```
`build` also runs the server GameTests (`runGameTest`).

Run (dev)
```bash
# Client
./gradlew runClient
# Server
./gradlew runServer
# Server GameTests
./gradlew runGameTest
# Client GameTests (needs a display; on a headless Linux machine wrap it with xvfb-run -a)
./gradlew runClientGameTest
```
The client GameTests craft and place the frame, light it, travel to the mining dimension and back, and check persistence across a save reload. Screenshots are written to `build/run/clientGameTest/screenshots/`.

Artifacts
- Build output: build/libs/

## CI/CD
- PR builds: CI runs on Java 25 with `./gradlew --no-daemon clean build` (which includes the server GameTests) and uploads build/libs/*.jar as an artifact. Client GameTests are not run in CI.
- Releases: the release workflow (`.github/workflows/release.yml`) is disabled. Its publish job is gated off with `if: false` until the Fabric Modrinth project settings and dependency IDs are verified.

Repo secrets used by the release workflow once it is re-enabled (Settings → Secrets and variables → Actions):
- MODRINTH_TOKEN: Modrinth API token.
- MODRINTH_PROJECT_ID: Your Modrinth project ID (slug or UUID).

Notes
- Once re-enabled, the workflow_dispatch input can force a specific version during a manual run.
- The Modrinth upload targets loader `fabric` and game version `26.2`. Fabric API and fabric-language-kotlin are not yet listed as Modrinth dependencies.

## Credits
- Concept inspiration: Aroma1997’s Dimensional World
- Textures: [Malcolmriley's unused textures](https://github.com/malcolmriley/unused-textures) (CC0)

## License
Apache License 2.0. See the LICENSE file if included; otherwise, refer to the license text at https://www.apache.org/licenses/LICENSE-2.0
