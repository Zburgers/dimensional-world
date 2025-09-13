package io.github.realgrond.dimensionalworld.common.registries

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import net.minecraft.core.HolderSet
import net.minecraft.core.registries.Registries
import net.minecraft.data.worldgen.BootstrapContext
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.tags.BlockTags
import net.minecraft.util.valueproviders.ConstantInt
import net.minecraft.world.level.Level
import net.minecraft.world.level.biome.Biomes
import net.minecraft.world.level.biome.FixedBiomeSource
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.dimension.LevelStem
import net.minecraft.world.level.levelgen.FlatLevelSource
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets
import java.util.*


object DWDimensions {
    val DIMENSION: ResourceKey<LevelStem> = ResourceKey.create(
        Registries.LEVEL_STEM, ResourceLocation.fromNamespaceAndPath(Dimensionalworld.ID, "mining_dimension")
    )
    val DIMENSION_KEY: ResourceKey<Level> = ResourceKey.create(
        Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath(Dimensionalworld.ID, "mining_dimension")
    )
    val DIMENSION_TYPE: ResourceKey<DimensionType> = ResourceKey.create(
        Registries.DIMENSION_TYPE, ResourceLocation.fromNamespaceAndPath(Dimensionalworld.ID, "mining_dimension_type")
    )

    fun bootstrapType(context: BootstrapContext<DimensionType>) {
        context.register(
            DIMENSION_TYPE, DimensionType(
                OptionalLong.of(12000),
                true,
                false,
                false,
                true,
                1.0,
                false,
                false,
                -64,
                256,
                256,
                BlockTags.INFINIBURN_OVERWORLD,
                BuiltinDimensionTypes.OVERWORLD_EFFECTS,
                1.0F,
                DimensionType.MonsterSettings(true, false, ConstantInt.of(0), 0)
            )
        )
    }

    fun bootstrapStem(context: BootstrapContext<LevelStem>) {
        val biomeRegistry = context.lookup(Registries.BIOME)
        val dimTypes = context.lookup(Registries.DIMENSION_TYPE)
        val structureSet = context.lookup(Registries.STRUCTURE_SET)


        val flatLevelSettings = FlatLevelGeneratorSettings(
            Optional.of(HolderSet.direct(listOf(BuiltinStructureSets.MINESHAFTS).map { structureSet.getOrThrow(it) })),
            biomeRegistry.getOrThrow(Biomes.PLAINS),
            emptyList()
        )
        flatLevelSettings.setDecoration()

        val flatLayerInfos = listOf(
            FlatLayerInfo(1, Blocks.GRASS_BLOCK),
            FlatLayerInfo(5, Blocks.DIRT),
            FlatLayerInfo(110, Blocks.STONE),
            FlatLayerInfo(1, Blocks.BEDROCK)
        )
        for (i in flatLayerInfos.reversed()) {
            flatLevelSettings.layersInfo.add(i)
        }


        val levelSource = FlatLevelSource(flatLevelSettings)

        val stem = LevelStem(dimTypes.getOrThrow(DIMENSION_TYPE), levelSource)

        context.register(DIMENSION, stem)
    }

}
