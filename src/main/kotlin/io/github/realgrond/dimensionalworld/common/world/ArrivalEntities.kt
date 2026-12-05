package io.github.realgrond.dimensionalworld.common.world

import io.github.realgrond.dimensionalworld.mixin.ServerLevelAccessor
import net.minecraft.core.SectionPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.TicketType
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.phys.AABB
import java.util.concurrent.TimeUnit

/** Loads the entity sections vanilla's collision query can see around a prospective arrival. */
internal class ArrivalEntities(private val level: ServerLevel) {
    private var timedOut = false

    fun isLoadedFor(boxes: List<AABB>): Boolean = pendingChunks(boxes).isEmpty()

    fun loadFor(boxes: List<AABB>): Boolean {
        if (timedOut) return false
        val pending = pendingChunks(boxes)
        if (pending.isEmpty()) return true

        val manager = (level as ServerLevelAccessor).dwEntityManager
        // A FULL chunk can still have an empty entity index until its separate entity file is read.
        // This vanilla ticket loads the chunk temporarily without persisting a forced-load entry.
        for (chunk in pending) level.chunkSource.addTicketAndLoadWithRadius(TicketType.ENDER_PEARL, chunk, 0)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        level.server.managedBlock {
            manager.processPendingLoads()
            val loaded = pending.all { level.areEntitiesLoaded(it.pack()) }
            timedOut = !loaded && System.nanoTime() - deadline >= 0
            loaded || timedOut
        }
        return !timedOut
    }

    private fun pendingChunks(boxes: List<AABB>): Set<ChunkPos> = buildSet {
        for (box in boxes) {
            // Match EntitySectionStorage's search margin for bodies centered outside the box.
            val range = box.inflate(2.0, 0.0, 2.0)
            for (x in SectionPos.posToSectionCoord(range.minX)..SectionPos.posToSectionCoord(range.maxX)) {
                for (z in SectionPos.posToSectionCoord(range.minZ)..SectionPos.posToSectionCoord(range.maxZ)) {
                    val chunk = ChunkPos(x, z)
                    if (!level.areEntitiesLoaded(chunk.pack())) add(chunk)
                }
            }
        }
    }
}
