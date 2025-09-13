package io.github.realgrond.dimensionalworld.datagen

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import io.github.realgrond.dimensionalworld.common.registries.DWDimensions
import net.minecraft.core.HolderLookup
import net.minecraft.core.RegistrySetBuilder
import net.minecraft.core.registries.Registries
import net.minecraft.data.PackOutput
import net.neoforged.neoforge.common.data.DatapackBuiltinEntriesProvider
import java.util.concurrent.CompletableFuture

class DWWorldGenProvider(output: PackOutput, registries: CompletableFuture<HolderLookup.Provider>) :
    DatapackBuiltinEntriesProvider(output, registries, BUILDER, setOf(Dimensionalworld.ID)) {

    companion object {
        private val BUILDER = RegistrySetBuilder()
            .add(Registries.DIMENSION_TYPE, DWDimensions::bootstrapType)
            .add(Registries.LEVEL_STEM, DWDimensions::bootstrapStem)
    }

}