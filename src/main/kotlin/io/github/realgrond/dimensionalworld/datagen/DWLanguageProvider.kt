package io.github.realgrond.dimensionalworld.datagen

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import io.github.realgrond.dimensionalworld.common.registries.DWItems
import net.minecraft.data.PackOutput
import net.neoforged.neoforge.common.data.LanguageProvider

class DWLanguageProvider(packOutput: PackOutput) : LanguageProvider(packOutput, Dimensionalworld.ID, "en_us") {
    override fun addTranslations() {
        add("itemGroup.dimensionalworld", "Dimensional World")
        add(DWBlocks.PORTAL_FRAME, "Dimensional Portal Frame")
        add(DWBlocks.PORTAL, "Dimensional Portal")
        add(DWItems.ARTIFACT_ENDERGEM, "Ender Gem Artifact")
    }
}