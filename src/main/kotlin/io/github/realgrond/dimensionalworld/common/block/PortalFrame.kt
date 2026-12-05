package io.github.realgrond.dimensionalworld.common.block

import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks

class PortalFrame(id: ResourceKey<Block>) : Block(Properties.ofFullCopy(Blocks.STONE).setId(id))
