package io.github.realgrond.dimensionalworld.common.registries

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import io.github.realgrond.dimensionalworld.common.block.PortalBlock
import io.github.realgrond.dimensionalworld.common.block.PortalFrame
import net.minecraft.core.registries.Registries
import net.minecraft.world.level.block.Block
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.registries.DeferredRegister
import thedarkcolour.kotlinforforge.neoforge.forge.getValue

object DWBlocks {
    val BLOCKS: DeferredRegister<Block> = DeferredRegister.create(Registries.BLOCK, Dimensionalworld.ID)

    val PORTAL: PortalBlock by BLOCKS.register("portal") { _ ->
        PortalBlock()
    }
    val PORTAL_FRAME: Block by BLOCKS.register("portal_frame") { _ ->
        PortalFrame()
    }

    fun register(modBus: IEventBus) {
        BLOCKS.register(modBus)
    }


}