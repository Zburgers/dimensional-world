package io.github.realgrond.dimensionalworld.common.world

import net.minecraft.core.BlockPos
import net.minecraft.core.Holder
import net.minecraft.core.RegistryAccess
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.attribute.EnvironmentAttributeReader
import net.minecraft.world.entity.Entity
import net.minecraft.world.flag.FeatureFlagSet
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.ScheduledTickAccess
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.biome.BiomeManager
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.lighting.LevelLightEngine
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.shapes.VoxelShape
import net.minecraft.world.ticks.BlackholeTickAccess
import net.minecraft.world.ticks.LevelTickAccess
import net.minecraft.world.ticks.ScheduledTick
import net.minecraft.world.ticks.TickPriority

/**
 * [level] as it would look after [edits], without changing it. Block reads (states, fluids, block
 * entities, block collisions) see the edits; entity collisions, light, biomes and heightmaps are
 * the real level's. [border] is used as the world border, so collision checks honour it.
 *
 * Vanilla's collision helpers (noCollision, findFreePosition) and block rules (canSurvive,
 * updateShape) run against this view unchanged, which is what lets a forced exit be checked
 * exactly before any block is written.
 */
class PlannedLevel(
    private val level: ServerLevel,
    private val edits: Map<BlockPos, BlockState>,
    private val border: WorldBorder
) : LevelReader {

    override fun getBlockState(pos: BlockPos): BlockState = edits[pos] ?: level.getBlockState(pos)
    override fun getFluidState(pos: BlockPos): FluidState = edits[pos]?.fluidState ?: level.getFluidState(pos)
    override fun getBlockEntity(pos: BlockPos): BlockEntity? = if (pos in edits) null else level.getBlockEntity(pos)
    override fun getHeight(): Int = level.height
    override fun getMinY(): Int = level.minY

    override fun getWorldBorder(): WorldBorder = border

    /** Block collisions read through this view, so they see the edits. */
    override fun getChunkForCollisions(chunkX: Int, chunkZ: Int): BlockGetter = this
    override fun getEntityCollisions(source: Entity?, testArea: AABB): List<VoxelShape> = level.getEntityCollisions(source, testArea)

    override fun getLightEngine(): LevelLightEngine = level.lightEngine
    override fun getChunk(chunkX: Int, chunkZ: Int, targetStatus: ChunkStatus, loadOrGenerate: Boolean): ChunkAccess? =
        level.getChunk(chunkX, chunkZ, targetStatus, loadOrGenerate)
    @Deprecated("Deprecated in LevelReader")
    override fun hasChunk(chunkX: Int, chunkZ: Int): Boolean = level.hasChunk(chunkX, chunkZ)
    override fun getHeight(type: Heightmap.Types, x: Int, z: Int): Int = level.getHeight(type, x, z)
    override fun getSkyDarken(): Int = level.skyDarken
    override fun getBiomeManager(): BiomeManager = level.biomeManager
    override fun getUncachedNoiseBiome(quartX: Int, quartY: Int, quartZ: Int): Holder<Biome> =
        level.getUncachedNoiseBiome(quartX, quartY, quartZ)
    override fun isClientSide(): Boolean = false
    override fun getSeaLevel(): Int = level.seaLevel
    override fun dimensionType(): DimensionType = level.dimensionType()
    override fun registryAccess(): RegistryAccess = level.registryAccess()
    override fun enabledFeatures(): FeatureFlagSet = level.enabledFeatures()
    override fun environmentAttributes(): EnvironmentAttributeReader = level.environmentAttributes()

    /** Tick scheduling for shape updates evaluated against a plan: ticks are dropped. */
    object NoTicks : ScheduledTickAccess {
        override fun <T : Any> createTick(pos: BlockPos, type: T, tickDelay: Int, priority: TickPriority): ScheduledTick<T> =
            ScheduledTick(type, pos, 0L, priority, 0L)
        override fun <T : Any> createTick(pos: BlockPos, type: T, tickDelay: Int): ScheduledTick<T> =
            ScheduledTick(type, pos, 0L, 0L)
        override fun getBlockTicks(): LevelTickAccess<Block> = BlackholeTickAccess.emptyLevelList()
        override fun getFluidTicks(): LevelTickAccess<Fluid> = BlackholeTickAccess.emptyLevelList()
    }
}
