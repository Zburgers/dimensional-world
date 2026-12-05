package io.github.realgrond.dimensionalworld.common.registries

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import io.github.realgrond.dimensionalworld.common.block.PortalBlock
import io.github.realgrond.dimensionalworld.common.block.PortalFrame
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.block.Block

object DWBlocks {

    private fun blockKey(name: String): ResourceKey<Block> =
        ResourceKey.create(Registries.BLOCK, Dimensionalworld.rl(name))

    private fun <T : Block> registerBlock(name: String, factory: (ResourceKey<Block>) -> T): T {
        val key = blockKey(name)
        return Registry.register(BuiltInRegistries.BLOCK, key, factory(key))
    }

    val PORTAL: PortalBlock = registerBlock("portal") { PortalBlock(it) }
    val PORTAL_FRAME: PortalFrame = registerBlock("portal_frame") { PortalFrame(it) }

    /** Touching this object runs its initializer, which registers every block. */
    fun register() {}

}
