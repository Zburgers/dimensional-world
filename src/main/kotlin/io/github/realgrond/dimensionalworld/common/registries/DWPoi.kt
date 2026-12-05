package io.github.realgrond.dimensionalworld.common.registries

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import net.fabricmc.fabric.api.`object`.builder.v1.world.poi.PoiHelper
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.entity.ai.village.poi.PoiType

/**
 * POI type for DW portal blocks, so exit lookup can use the POI index like vanilla nether portals
 * (no tickets, search distance 1, the same values as minecraft:nether_portal).
 */
object DWPoi {

    val PORTAL_KEY: ResourceKey<PoiType> =
        ResourceKey.create(Registries.POINT_OF_INTEREST_TYPE, Dimensionalworld.rl("portal"))

    val PORTAL: PoiType = PoiHelper.register(PORTAL_KEY.identifier(), 0, 1, DWBlocks.PORTAL)

    /** Touching this object runs its initializer, which registers the POI type. Call after DWBlocks. */
    fun register() {}
}
