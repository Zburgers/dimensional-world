package io.github.realgrond.dimensionalworld.common.block

import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import io.github.realgrond.dimensionalworld.common.world.DWPortalGeometry
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState

class PortalFrame(id: ResourceKey<Block>) : Block(Properties.ofFullCopy(Blocks.STONE).setId(id)) {

    /**
     * A ring corner only touches portal cells diagonally, so it never sends them a shape update.
     * When any frame block goes away, check the portal cells around it and clear those whose ring
     * is no longer intact. Clearing one cell makes its neighbours fail PortalBlock.updateShape,
     * which clears the rest of the opening.
     */
    override fun affectNeighborsAfterRemoval(state: BlockState, level: ServerLevel, pos: BlockPos, movedByPiston: Boolean) {
        super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston)
        for (cell in BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
            val cellState = level.getBlockState(cell)
            if (cellState.`is`(DWBlocks.PORTAL) &&
                !DWPortalGeometry.isInIntactPortal(level, cell, cellState.getValue(PortalBlock.AXIS))
            ) {
                level.setBlock(cell.immutable(), Blocks.AIR.defaultBlockState(), UPDATE_ALL)
            }
        }
    }
}
