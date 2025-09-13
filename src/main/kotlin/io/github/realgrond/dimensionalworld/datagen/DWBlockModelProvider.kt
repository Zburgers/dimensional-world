package io.github.realgrond.dimensionalworld.datagen

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import net.minecraft.core.Direction
import net.minecraft.data.PackOutput
import net.neoforged.neoforge.client.model.generators.BlockModelProvider
import net.neoforged.neoforge.common.data.ExistingFileHelper

class DWBlockModelProvider(output: PackOutput, existingFileHelper: ExistingFileHelper) :
    BlockModelProvider(output, Dimensionalworld.ID, existingFileHelper) {

    override fun registerModels() {
        getBuilder("portal_ns")
            .texture("portal", Dimensionalworld.rl("block/portal"))
            .element().from(0f, 0f, 6f).to(16f, 16f, 10f)
            .face(Direction.NORTH).uvs(0f, 0f, 16f, 16f).cullface(Direction.NORTH).texture("#portal").end()
            .face(Direction.SOUTH).uvs(0f, 0f, 16f, 16f).cullface(Direction.SOUTH).texture("#portal").end()
            .end()

        getBuilder("portal_ew")
            .texture("portal", Dimensionalworld.rl("block/portal"))
            .element().from(6f, 0f, 0f).to(10f, 16f, 16f)
            .face(Direction.EAST).uvs(0f, 0f, 16f, 16f).cullface(Direction.EAST).texture("#portal").end()
            .face(Direction.WEST).uvs(0f, 0f, 16f, 16f).cullface(Direction.WEST).texture("#portal").end()
            .end()

        cubeAll("portal_frame", Dimensionalworld.rl("block/portal_frame"))
    }

}