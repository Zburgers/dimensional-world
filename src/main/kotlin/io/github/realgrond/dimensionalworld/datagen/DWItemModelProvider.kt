package io.github.realgrond.dimensionalworld.datagen

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import io.github.realgrond.dimensionalworld.common.registries.DWItems
import net.minecraft.data.PackOutput
import net.neoforged.neoforge.client.model.generators.ItemModelProvider
import net.neoforged.neoforge.common.data.ExistingFileHelper

class DWItemModelProvider(output: PackOutput, existingFileHelper: ExistingFileHelper) :
    ItemModelProvider(output, Dimensionalworld.ID, existingFileHelper) {
    override fun registerModels() {
        basicItem(DWItems.ARTIFACT_ENDERGEM)
        simpleBlockItem(DWBlocks.PORTAL_FRAME)
    }
}