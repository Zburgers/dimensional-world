package io.github.realgrond.dimensionalworld.common

import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import io.github.realgrond.dimensionalworld.common.registries.DWItems
import net.minecraft.resources.ResourceLocation
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.fml.common.Mod
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger
import thedarkcolour.kotlinforforge.neoforge.forge.MOD_BUS

/**
 * Main mod class.
 *
 * An example for blocks is in the `blocks` package of this mod.
 */
@Mod(Dimensionalworld.ID)
@EventBusSubscriber(bus = EventBusSubscriber.Bus.MOD)
object Dimensionalworld {

    const val ID = "dimensionalworld"
    val LOGGER: Logger = LogManager.getLogger(Dimensionalworld.javaClass)

    init {
        DWBlocks.register(MOD_BUS)
        DWItems.register(MOD_BUS)
    }

    @SubscribeEvent
    fun onCommonSetup(ignored: FMLCommonSetupEvent) {
        LOGGER.info("Loaded 'RealGronds Dimensional World'")
    }

    fun rl(loc: String): ResourceLocation {
        return ResourceLocation.fromNamespaceAndPath(ID, loc)
    }

}