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
- Minecraft 1.21.1
- NeoForge 21.x (tested with 21.1.206)
- Java 21
- KotlinForForge 5.3.0+ (runtime dependency)

## Installation
1. Install NeoForge for your Minecraft version.
2. Download and place the following in your mods folder:
   - This mod’s jar (dimensionalworld-<version>.jar)
   - KotlinForForge (matching MC/NeoForge)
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
- Tech stack: Kotlin + NeoForge + KotlinForForge
- Java toolchain: 21

Build
```bash
./gradlew build
```
Run (dev)
```bash
# Client
./gradlew runClient
# Server
./gradlew runServer
# Data generation (recipes, models, etc.)
./gradlew runData
```
Artifacts
- Build output: build/libs/

## CI/CD
- PR builds: On pull_request, CI compiles the project with Java 21 and uploads build/libs/*.jar as an artifact.
- Releases: On publishing a GitHub Release, CI builds with the tag version (strips leading "v") and:
  - uploads the jars to the GitHub Release,
  - publishes to Modrinth using the provided secrets.

Repo secrets required (Settings → Secrets and variables → Actions):
- MODRINTH_TOKEN: Modrinth API token.
- MODRINTH_PROJECT_ID: Your Modrinth project ID (slug or UUID).

Notes
- To force a specific version during a manual run, use the workflow_dispatch input.
- The Modrinth upload is configured for loader: neoforge and game version: 1.21.1. Adjust in .github/workflows/release.yml if needed.

## Credits
- Concept inspiration: Aroma1997’s Dimensional World
- Textures: [Malcolmriley's unused textures](https://github.com/malcolmriley/unused-textures) (CC0)

## License
Apache License 2.0. See the LICENSE file if included; otherwise, refer to the license text at https://www.apache.org/licenses/LICENSE-2.0
