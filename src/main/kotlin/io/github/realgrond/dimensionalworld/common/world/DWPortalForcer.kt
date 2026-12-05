package io.github.realgrond.dimensionalworld.common.world

import io.github.realgrond.dimensionalworld.common.block.PortalBlock
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.BlockUtil
import net.minecraft.util.Mth
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.level.levelgen.Heightmap
import java.util.Optional

/**
 * Custom PortalForcer for DWPortal. Provides:
 * - findClosestPortalPosition: search for existing DW portals near a target position
 * - lightExistingFrameNear: detect a 4x5 portal-frame ring with a 2x3 air interior and light it
 * - createPortal: build a ring and DW portal interior at/near a target position
 *
 * Search order and placement follow the 1.21.1 original. On top of that, createPortal only uses
 * sites whose whole ring is inside the world border and between getMinY() and the logical top,
 * guarantees a two-high exit lane in front of or behind the opening, and builds nothing when no
 * safe site exists.
 */
class DWPortalForcer(private val level: ServerLevel) {

    private val minY: Int get() = level.getMinY()

    /** Highest usable block Y (inclusive): the 1.21.1 min(maxBuildHeight, minBuildHeight + logicalHeight) - 1. */
    private val topY: Int get() = minOf(level.getMaxY(), level.getMinY() + level.getLogicalHeight() - 1)

    fun findClosestPortalPosition(center: BlockPos, worldBorder: WorldBorder): Optional<BlockPos> {
        val radius = 128
        var best: BlockPos? = null
        var bestDist = Double.MAX_VALUE
        val maxY = topY

        for (spiral in BlockPos.spiralAround(center, radius, Direction.EAST, Direction.SOUTH)) {
            if (!worldBorder.isWithinBounds(spiral)) continue
            val top = minOf(maxY, level.getHeight(Heightmap.Types.MOTION_BLOCKING, spiral.x, spiral.z))
            var y = top
            while (y >= minY) {
                val p = BlockPos(spiral.x, y, spiral.z)
                val st = level.getBlockState(p)
                if (st.`is`(DWBlocks.PORTAL)) {
                    val d = p.distSqr(center)
                    if (d < bestDist) {
                        bestDist = d
                        best = p.immutable()
                    }
                    break
                }
                y--
            }
        }
        return Optional.ofNullable(best)
    }

    fun lightExistingFrameNear(pos: BlockPos): Optional<BlockUtil.FoundRectangle> {
        for (axis in arrayOf(Direction.Axis.X, Direction.Axis.Z)) {
            val hDir = DWPortalGeometry.along(axis)
            for (dy in -2..0) {
                for (dx in -1..0) {
                    val bottomLeft = pos.relative(hDir, dx).above(dy)
                    if (DWPortalGeometry.isReadyToLight(level, bottomLeft, axis)) {
                        return Optional.of(buildInterior(bottomLeft, axis))
                    }
                }
            }
        }
        return Optional.empty()
    }

    fun createPortal(base: BlockPos, axis: Direction.Axis): Optional<BlockUtil.FoundRectangle> {
        val dir = DWPortalGeometry.along(axis)
        var bestDist = -1.0
        var bestPos: BlockPos? = null
        var altDist = -1.0
        var altPos: BlockPos? = null
        val worldBorder = level.worldBorder
        val maxY = topY
        val mutable = base.mutable()

        // Same scan as the 1.21.1 original (including its column offset and footing rule), with
        // one extra condition: the whole ring must fit the border and height bounds.
        for (spiral in BlockPos.spiralAround(base, 16, Direction.EAST, Direction.SOUTH)) {
            val k = minOf(maxY, level.getHeight(Heightmap.Types.MOTION_BLOCKING, spiral.x, spiral.z))
            if (worldBorder.isWithinBounds(spiral) && worldBorder.isWithinBounds(spiral.relative(dir))) {
                spiral.move(dir.opposite, 1)
                var l = k
                while (l >= minY) {
                    spiral.y = l
                    if (canPortalReplaceBlock(spiral)) {
                        val firstEmptyY = l
                        var l2 = l
                        while (l2 > minY && canPortalReplaceBlock(spiral.below())) {
                            l2--
                        }
                        if (l2 + 4 <= maxY) {
                            val j1 = firstEmptyY - l2
                            if (j1 <= 0 || j1 >= 3) {
                                spiral.y = l2
                                if (canHostFrame(spiral, mutable, dir, 0) && ringFits(spiral, axis)) {
                                    val d2 = base.distSqr(spiral)
                                    if (canHostFrame(spiral, mutable, dir, -1) && canHostFrame(spiral, mutable, dir, 1) &&
                                        (bestDist == -1.0 || bestDist > d2)
                                    ) {
                                        bestDist = d2
                                        bestPos = spiral.immutable()
                                    }
                                    if (bestDist == -1.0 && (altDist == -1.0 || altDist > d2)) {
                                        altDist = d2
                                        altPos = spiral.immutable()
                                    }
                                }
                            }
                        }
                    }
                    l--
                }
            }
        }

        val origin: BlockPos
        val full = bestPos
        val partial = altPos
        if (full != null) {
            // Free space on both sides: both lanes are already walkable.
            origin = full
        } else if (partial != null && ensureExitLane(partial, axis)) {
            origin = partial
        } else {
            origin = findFallbackSite(base, axis) ?: return Optional.empty()
            clearPocket(origin, axis)
        }

        val frameState = DWBlocks.PORTAL_FRAME.defaultBlockState()
        for (p in DWPortalGeometry.ring(origin, axis)) {
            level.setBlock(p, frameState, Block.UPDATE_ALL)
        }
        return Optional.of(buildInterior(origin, axis))
    }

    /**
     * The 1.21.1 fallback position (column offset by one against the axis, y clamped to
     * [minY + 1, topY - 9], clamped to the border), then nearby positions in order of distance,
     * keeping the first whose ring and vanilla-style pocket fit the border and height bounds.
     */
    private fun findFallbackSite(base: BlockPos, axis: Direction.Axis): BlockPos? {
        val dir = DWPortalGeometry.along(axis)
        val side = dir.clockWise
        val low = minY + 1
        val high = topY - 9
        if (high < low) return null
        val start = level.worldBorder.clampToBounds(
            BlockPos(base.x - dir.stepX, Mth.clamp(base.y, low, high), base.z - dir.stepZ)
        )
        val candidates = ArrayList<BlockPos>()
        for (a in -3..3) for (s in -3..3) candidates += start.relative(dir, a).relative(side, s)
        candidates.sortBy { it.distSqr(start) }
        return candidates.firstOrNull { ringFits(it, axis) && pocketCells(it, axis).all { (p, _) -> inBounds(p) } }
    }

    /** Vanilla PortalForcer pocket: one cell either side of the opening's two columns, heights -1..2. */
    private fun pocketCells(origin: BlockPos, axis: Direction.Axis): List<Pair<BlockPos, Boolean>> {
        val dir = DWPortalGeometry.along(axis)
        val side = dir.clockWise
        val out = ArrayList<Pair<BlockPos, Boolean>>(24)
        for (s in -1..1) for (a in 0 until DWPortalGeometry.WIDTH) for (h in -1..2) {
            out += origin.relative(dir, a).relative(side, s).above(h) to (h < 0)
        }
        return out
    }

    /** Floor cells become frame blocks, the rest air: a walkable lane on both sides of the opening. */
    private fun clearPocket(origin: BlockPos, axis: Direction.Axis) {
        val frame = DWBlocks.PORTAL_FRAME.defaultBlockState()
        val air = Blocks.AIR.defaultBlockState()
        for ((p, floor) in pocketCells(origin, axis)) {
            level.setBlockAndUpdate(p, if (floor) frame else air)
        }
    }

    /**
     * A partial site has room for the ring but not for both sides. Keep it if one side already
     * has a lane (sturdy floor, two passable cells above, in front of both opening columns);
     * otherwise clear a lane on the first side that fits the bounds. False if neither side can.
     */
    private fun ensureExitLane(origin: BlockPos, axis: Direction.Axis): Boolean {
        val dir = DWPortalGeometry.along(axis)
        val side = dir.clockWise
        val sides = intArrayOf(-1, 1)
        fun laneCells(s: Int) = (0 until DWPortalGeometry.WIDTH).flatMap { a ->
            val floor = origin.relative(dir, a).relative(side, s).below()
            listOf(floor, floor.above(), floor.above(2), floor.above(3))
        }
        for (s in sides) {
            val cells = laneCells(s)
            if (cells.all(::inBounds) && isLane(origin, dir, side, s)) return true
        }
        for (s in sides) {
            val cells = laneCells(s)
            if (!cells.all(::inBounds)) continue
            val frame = DWBlocks.PORTAL_FRAME.defaultBlockState()
            val air = Blocks.AIR.defaultBlockState()
            for (a in 0 until DWPortalGeometry.WIDTH) {
                val floor = origin.relative(dir, a).relative(side, s).below()
                if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) {
                    level.setBlockAndUpdate(floor, frame)
                }
                for (h in 1..3) level.setBlockAndUpdate(floor.above(h), air)
            }
            return true
        }
        return false
    }

    private fun isLane(origin: BlockPos, dir: Direction, side: Direction, s: Int): Boolean {
        for (a in 0 until DWPortalGeometry.WIDTH) {
            val floor = origin.relative(dir, a).relative(side, s).below()
            if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) return false
            for (h in 1..2) {
                val p = floor.above(h)
                val st = level.getBlockState(p)
                if (!st.getCollisionShape(level, p).isEmpty || !st.fluidState.isEmpty) return false
            }
        }
        return true
    }

    private fun ringFits(origin: BlockPos, axis: Direction.Axis): Boolean =
        DWPortalGeometry.ring(origin, axis).all(::inBounds)

    /** Whole block inside the world border, and between getMinY() and the logical top. */
    private fun inBounds(p: BlockPos): Boolean {
        val border = level.worldBorder
        return p.y in minY..topY &&
            border.isWithinBounds(p.x.toDouble(), p.z.toDouble()) &&
            border.isWithinBounds(p.x + 1.0 - 1.0E-5, p.z + 1.0 - 1.0E-5)
    }

    private fun buildInterior(bottomLeft: BlockPos, axis: Direction.Axis): BlockUtil.FoundRectangle {
        val portal = DWBlocks.PORTAL.defaultBlockState().setValue(PortalBlock.AXIS, axis)
        for (p in DWPortalGeometry.interior(bottomLeft, axis)) {
            level.setBlock(p, portal, Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE)
        }
        return BlockUtil.FoundRectangle(bottomLeft.immutable(), DWPortalGeometry.WIDTH, DWPortalGeometry.HEIGHT)
    }

    private fun canPortalReplaceBlock(pos: BlockPos): Boolean {
        val st = level.getBlockState(pos)
        return st.canBeReplaced() && st.fluidState.isEmpty
    }

    private fun canHostFrame(originalPos: BlockPos, offsetPos: BlockPos.MutableBlockPos, direction: Direction, offsetScale: Int): Boolean {
        val cw = direction.clockWise
        for (i in -1..2) {
            for (j in -1..3) {
                offsetPos.setWithOffset(
                    originalPos,
                    direction.stepX * i + cw.stepX * offsetScale,
                    j,
                    direction.stepZ * i + cw.stepZ * offsetScale
                )
                if (j < 0 && !level.getBlockState(offsetPos).isFaceSturdy(level, offsetPos, Direction.UP)) return false
                if (j >= 0 && !canPortalReplaceBlock(offsetPos)) return false
            }
        }
        return true
    }
}
