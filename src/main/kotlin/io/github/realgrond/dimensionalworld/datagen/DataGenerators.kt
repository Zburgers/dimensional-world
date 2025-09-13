package io.github.realgrond.dimensionalworld.datagen

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.data.event.GatherDataEvent

@EventBusSubscriber(modid = Dimensionalworld.ID, bus = EventBusSubscriber.Bus.MOD)
object DataGenerators {

    @SubscribeEvent
    fun gatherData(event: GatherDataEvent) {
        val generator = event.generator
        val packOutput = event.generator.packOutput
        val lookupProvider = event.lookupProvider
        val existingFileHelper = event.existingFileHelper

        generator.addProvider(event.includeServer(), DWWorldGenProvider(packOutput, lookupProvider))
        generator.addProvider(event.includeClient(), DWBlockModelProvider(packOutput, existingFileHelper))
        generator.addProvider(event.includeClient(), DWBlockStateProvider(packOutput, existingFileHelper))
        generator.addProvider(event.includeClient(), DWItemModelProvider(packOutput, existingFileHelper))
        generator.addProvider(event.includeServer(), DWLanguageProvider(packOutput))
        generator.addProvider(event.includeServer(), DWRecipeProvider(packOutput, lookupProvider))
    }

}