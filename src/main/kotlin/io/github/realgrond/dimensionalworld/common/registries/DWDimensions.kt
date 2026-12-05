package io.github.realgrond.dimensionalworld.common.registries

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.dimension.LevelStem

/**
 * Keys for the Mining Dimension. The dimension itself is defined entirely by datapack JSON
 * (data/dimensionalworld/dimension/mining_dimension.json and
 * data/dimensionalworld/dimension_type/mining_dimension_type.json), so it persists with the world.
 */
object DWDimensions {
    val DIMENSION: ResourceKey<LevelStem> =
        ResourceKey.create(Registries.LEVEL_STEM, Dimensionalworld.rl("mining_dimension"))
    val DIMENSION_KEY: ResourceKey<Level> =
        ResourceKey.create(Registries.DIMENSION, Dimensionalworld.rl("mining_dimension"))
    val DIMENSION_TYPE: ResourceKey<DimensionType> =
        ResourceKey.create(Registries.DIMENSION_TYPE, Dimensionalworld.rl("mining_dimension_type"))
}
