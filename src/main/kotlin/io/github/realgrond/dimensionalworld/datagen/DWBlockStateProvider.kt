package io.github.realgrond.dimensionalworld.datagen

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import io.github.realgrond.dimensionalworld.common.block.PortalBlock
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import net.minecraft.core.Direction
import net.minecraft.data.PackOutput
import net.neoforged.neoforge.client.model.generators.BlockStateProvider
import net.neoforged.neoforge.common.data.ExistingFileHelper

class DWBlockStateProvider(output: PackOutput, existingFileHelper: ExistingFileHelper) : BlockStateProvider(output, Dimensionalworld.ID, existingFileHelper) {
    override fun registerStatesAndModels() {
        simpleBlock(DWBlocks.PORTAL_FRAME)

        getVariantBuilder(DWBlocks.PORTAL)
            .partialState().with(PortalBlock.AXIS, Direction.Axis.Z)
            .modelForState().modelFile(models().getExistingFile(Dimensionalworld.rl("block/portal_ew"))).addModel()
            .partialState().with(PortalBlock.AXIS, Direction.Axis.X)
            .modelForState().modelFile(models().getExistingFile(Dimensionalworld.rl("block/portal_ns"))).addModel()

    }
}