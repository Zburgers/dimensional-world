package io.github.realgrond.dimensionalworld.common.item

import io.github.realgrond.dimensionalworld.common.world.DWPortalForcer
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.Item
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.Level

class ArtifactEnderGem(properties: Properties) : Item(properties) {

    override fun useOn(ctx: UseOnContext): InteractionResult {
        val level = ctx.level
        val clickedPos = ctx.clickedPos.relative(ctx.clickedFace)
        if (level.isClientSide) {
            return InteractionResult.PASS
        }
        if (!level.isEmptyBlock(clickedPos)) {
            return InteractionResult.PASS
        }
        val lit = tryCreatePortal(level, clickedPos)
        if (lit) {
            level.playSound(
                null,
                clickedPos,
                SoundEvents.ITEM_BREAK.value(),
                SoundSource.BLOCKS,
                1.0f,
                level.random.nextFloat() * 0.4f + 0.8f
            )
            ctx.itemInHand.shrink(1)
            return InteractionResult.CONSUME
        }
        return InteractionResult.PASS
    }

    private fun tryCreatePortal(level: Level, pos: BlockPos): Boolean {
        val server = level as? ServerLevel ?: return false
        // Allow lighting only in Overworld or custom dimensions (block Nether/End)
        val dim = server.dimension()
        if (dim == Level.NETHER || dim == Level.END) return false

        val forcer = DWPortalForcer(server)
        // Only light an existing valid frame near the click; do not create new frames
        return forcer.lightExistingFrameNear(pos).isPresent
    }
}
