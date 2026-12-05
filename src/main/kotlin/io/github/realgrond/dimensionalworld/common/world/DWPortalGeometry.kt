package io.github.realgrond.dimensionalworld.common.world

import io.github.realgrond.dimensionalworld.common.block.PortalBlock
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.BlockGetter

/**
 * Geometry of a Dimensional World portal: a 2x3 opening inside a 4x5 ring of portal frame blocks,
 * corners included, standing on the X or Z axis.
 *
 * Positions are given by the opening's bottom-left interior cell. "Along" is the positive
 * direction of the portal axis (EAST for X, SOUTH for Z), the same direction the forcer builds in.
 * Lighting, creation and revalidation all use these functions.
 */
object DWPortalGeometry {
    const val WIDTH = 2
    const val HEIGHT = 3

    fun along(axis: Direction.Axis): Direction = Direction.get(Direction.AxisDirection.POSITIVE, axis)

    /** Ring cells: along -1..WIDTH, up -1..HEIGHT, on the border only (14 blocks). */
    fun ring(bottomLeft: BlockPos, axis: Direction.Axis): List<BlockPos> {
        val dir = along(axis)
        val out = ArrayList<BlockPos>(14)
        for (up in -1..HEIGHT) {
            for (a in -1..WIDTH) {
                if (up == -1 || up == HEIGHT || a == -1 || a == WIDTH) {
                    out += bottomLeft.relative(dir, a).above(up)
                }
            }
        }
        return out
    }

    /** Interior cells: along 0 until WIDTH, up 0 until HEIGHT (6 blocks). */
    fun interior(bottomLeft: BlockPos, axis: Direction.Axis): List<BlockPos> {
        val dir = along(axis)
        val out = ArrayList<BlockPos>(WIDTH * HEIGHT)
        for (up in 0 until HEIGHT) {
            for (a in 0 until WIDTH) {
                out += bottomLeft.relative(dir, a).above(up)
            }
        }
        return out
    }

    fun isRingIntact(level: BlockGetter, bottomLeft: BlockPos, axis: Direction.Axis): Boolean =
        ring(bottomLeft, axis).all { level.getBlockState(it).`is`(DWBlocks.PORTAL_FRAME) }

    /** A complete ring around an empty opening: the Ender Gem may light it. */
    fun isReadyToLight(level: BlockGetter, bottomLeft: BlockPos, axis: Direction.Axis): Boolean =
        isRingIntact(level, bottomLeft, axis) && interior(bottomLeft, axis).all { level.getBlockState(it).isAir }

    /** A complete ring whose whole opening is DW portal on [axis]. */
    fun isLitPortal(level: BlockGetter, bottomLeft: BlockPos, axis: Direction.Axis): Boolean =
        isRingIntact(level, bottomLeft, axis) && interior(bottomLeft, axis).all {
            val state = level.getBlockState(it)
            state.`is`(DWBlocks.PORTAL) && state.getValue(PortalBlock.AXIS) == axis
        }

    /** Bottom-left cells of every 2x3 opening on [axis] that contains [cell]. */
    fun openingsContaining(cell: BlockPos, axis: Direction.Axis): List<BlockPos> {
        val dir = along(axis)
        val out = ArrayList<BlockPos>(WIDTH * HEIGHT)
        for (up in 0 until HEIGHT) {
            for (a in 0 until WIDTH) {
                out += cell.relative(dir, -a).below(up)
            }
        }
        return out
    }

    /** True if [cell] is part of a lit portal whose ring is intact. */
    fun isInIntactPortal(level: BlockGetter, cell: BlockPos, axis: Direction.Axis): Boolean =
        openingsContaining(cell, axis).any { isLitPortal(level, it, axis) }
}
