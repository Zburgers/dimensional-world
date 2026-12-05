package io.github.realgrond.dimensionalworld.common

import com.mojang.logging.LogUtils
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import io.github.realgrond.dimensionalworld.common.registries.DWItems
import net.fabricmc.api.ModInitializer
import net.minecraft.resources.Identifier
import org.slf4j.Logger

/**
 * Main mod entrypoint (Fabric). Blocks are registered before items because the portal frame
 * item refers to the portal frame block.
 */
object Dimensionalworld : ModInitializer {

    const val ID = "dimensionalworld"
    val LOGGER: Logger = LogUtils.getLogger()

    override fun onInitialize() {
        DWBlocks.register()
        DWItems.register()
        LOGGER.info("Loaded 'RealGronds Dimensional World'")
    }

    fun rl(loc: String): Identifier {
        return Identifier.fromNamespaceAndPath(ID, loc)
    }

}
