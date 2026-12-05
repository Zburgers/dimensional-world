package io.github.realgrond.dimensionalworld.common.world

import io.github.realgrond.dimensionalworld.common.block.PortalBlock
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.BlockUtil
import net.minecraft.util.Mth
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.level.levelgen.Heightmap
import java.util.Optional

/**
 * Custom PortalForcer for DWPortal. Provides:
 * - findClosestPortalPosition: search for existing DW portals near a target position
 * - lightExistingFrameNear: detect a 4x5 stone-brick frame with 2x3 air interior and light it with DW portal blocks
 * - createPortal: build a stone-brick frame and DW portal interior at/near a target position
 *
 * 26.2 height bounds: getMinY() is the lowest block and getMaxY() the highest (inclusive).
 * maxBuildHeight below is the exclusive bound the 1.21 code used (getMaxY() + 1).
 */
class DWPortalForcer(private val level: ServerLevel) {

    private val minBuildHeight: Int get() = level.getMinY()
    private val maxBuildHeight: Int get() = level.getMaxY() + 1

    /** Highest usable block Y (inclusive). Same as the 1.21 min(maxBuildHeight, minBuildHeight + logicalHeight) - 1. */
    private val topY: Int get() = minOf(maxBuildHeight, minBuildHeight + level.getHeight()) - 1

    fun findClosestPortalPosition(center: BlockPos, worldBorder: WorldBorder): Optional<BlockPos> {
        val radius = 128
        var best: BlockPos? = null
        var bestDist = Double.MAX_VALUE
        val maxY = topY

        for (spiral in BlockPos.spiralAround(center, radius, Direction.EAST, Direction.SOUTH)) {
            if (!worldBorder.isWithinBounds(spiral)) continue
            val top = minOf(maxY, level.getHeight(Heightmap.Types.MOTION_BLOCKING, spiral.x, spiral.z))
            var y = top
            while (y >= minBuildHeight) {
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
        val axes = arrayOf(Direction.Axis.X, Direction.Axis.Z)
        for (axis in axes) {
            val hDir = if (axis == Direction.Axis.X) Direction.EAST else Direction.SOUTH
            val up = Direction.UP
            for (dy in -2..0) {
                for (dx in -1..0) {
                    val bottomLeftInner = pos.relative(hDir, dx).relative(up, dy)
                    if (validateFrame(bottomLeftInner, hDir, up)) {
                        val rect = buildInterior(bottomLeftInner, axis)
                        return Optional.of(rect)
                    }
                }
            }
        }
        return Optional.empty()
    }

    fun createPortal(base: BlockPos, axis: Direction.Axis): Optional<BlockUtil.FoundRectangle> {
        val dir = Direction.get(Direction.AxisDirection.POSITIVE, axis)
        var bestDist = -1.0
        var bestPos: BlockPos? = null
        var altDist = -1.0
        var altPos: BlockPos? = null
        val worldBorder = level.worldBorder
        val maxY = topY
        val offset = 1
        val mutable = base.mutable()

        for (spiral in BlockPos.spiralAround(base, 16, Direction.EAST, Direction.SOUTH)) {
            val k = minOf(maxY, level.getHeight(Heightmap.Types.MOTION_BLOCKING, spiral.x, spiral.z))
            if (worldBorder.isWithinBounds(spiral) && worldBorder.isWithinBounds(spiral.relative(dir))) {
                spiral.move(dir.opposite, 1)
                var l = k
                while (l >= minBuildHeight) {
                    spiral.y = l
                    if (canPortalReplaceBlock(spiral.mutable())) {
                        val topBlockY = l
                        var l2 = l
                        val down = Direction.DOWN
                        while (l2 > minBuildHeight && canPortalReplaceBlock(spiral.mutable().move(down))) {
                            l2--
                        }
                        if (l2 + 4 <= maxY) {
                            val j1 = topBlockY - l2
                            if (j1 <= 0 || j1 >= 3) {
                                spiral.y = l2
                                if (canHostFrame(spiral, mutable, dir, 0)) {
                                    val d2 = base.distSqr(spiral)
                                    if (canHostFrame(spiral, mutable, dir, -1) && canHostFrame(spiral, mutable, dir, 1) && (bestDist == -1.0 || bestDist > d2)) {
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

        if (bestDist == -1.0 && altDist != -1.0) {
            bestPos = altPos
            bestDist = altDist
        }

        if (bestDist == -1.0) {
            val minY = minBuildHeight + 1
            val topLimit = maxY - 9
            if (topLimit < minY) return Optional.empty()
            var blockpos = BlockPos(
                base.x - dir.stepX * offset,
                Mth.clamp(base.y, minY, topLimit),
                base.z - dir.stepZ * offset
            ).immutable()
            blockpos = worldBorder.clampToBounds(blockpos)

            // Ensure full frame fits inside border by nudging inward if needed
            val dirCW = dir.clockWise
            val candidates = listOf(
                blockpos,
                blockpos.relative(dir.opposite, 2),
                blockpos.relative(dirCW.opposite, 2),
                blockpos.relative(dir.opposite, 2).relative(dirCW.opposite, 2)
            )
            val fitting = candidates.firstOrNull { frameFitsBorder(it, dir, worldBorder) }
            bestPos = (fitting ?: blockpos)
        }

        val origin = bestPos!!
        // Build 4x5 frame with stone bricks around bestPos and fill interior with DW portal
        val frameState = DWBlocks.PORTAL_FRAME.defaultBlockState()
        for (l1 in -1..2) {
            for (j2 in -1..3) {
                if (l1 == -1 || l1 == 2 || j2 == -1 || j2 == 3) {
                    mutable.setWithOffset(origin, l1 * dir.stepX, j2, l1 * dir.stepZ)
                    level.setBlock(mutable, frameState, 3)
                }
            }
        }

        val portalState = DWBlocks.PORTAL.defaultBlockState().setValue(PortalBlock.AXIS, axis)
        for (k2 in 0..1) {
            for (l2 in 0..2) {
                mutable.setWithOffset(origin, k2 * dir.stepX, l2, k2 * dir.stepZ)
                level.setBlock(mutable, portalState, 18)
            }
        }
        return Optional.of(BlockUtil.FoundRectangle(origin.immutable(), 2, 3))
    }

    private fun frameFitsBorder(origin: BlockPos, dir: Direction, border: WorldBorder): Boolean {
        // Check the 4x5 frame extents
        for (l1 in -1..2) {
            for (j2 in -1..3) {
                val x = origin.x + l1 * dir.stepX
                val y = origin.y + j2
                val z = origin.z + l1 * dir.stepZ
                if (!border.isWithinBounds(x.toDouble(), z.toDouble())) return false
                if (y < minBuildHeight || y > maxBuildHeight) return false
            }
        }
        return true
    }

    private fun validateFrame(bottomLeftInner: BlockPos, hDir: Direction, up: Direction): Boolean {
        // Validate 4x5 outer (stone bricks) with 2x3 inner (air)
        for (dy in -1..3) {
            for (dx in -1..2) {
                val p = bottomLeftInner.relative(hDir, dx).relative(up, dy)
                val onBorder = dy == -1 || dy == 3 || dx == -1 || dx == 2
                val st = level.getBlockState(p)
                if (onBorder) {
                    if (!isValidFrameBlock(st)) return false
                } else {
                    if (!st.isAir) return false
                }
            }
        }
        return true
    }

    private fun buildInterior(bottomLeftInner: BlockPos, axis: Direction.Axis): BlockUtil.FoundRectangle {
        val portal = DWBlocks.PORTAL.defaultBlockState().setValue(PortalBlock.AXIS, axis)
        for (iy in 0..2) {
            for (ix in 0..1) {
                val p = when (axis) {
                    Direction.Axis.X -> bottomLeftInner.offset(ix, iy, 0)
                    Direction.Axis.Z -> bottomLeftInner.offset(0, iy, ix)
                    else -> bottomLeftInner.offset(ix, iy, 0)
                }
                level.setBlock(p, portal, 18)
            }
        }
        return BlockUtil.FoundRectangle(bottomLeftInner, 2, 3)
    }

    private fun isValidFrameBlock(state: BlockState): Boolean = state.`is`(DWBlocks.PORTAL_FRAME)

    private fun canPortalReplaceBlock(pos: BlockPos.MutableBlockPos): Boolean {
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
                if (j >= 0 && !canPortalReplaceBlock(offsetPos.mutable())) return false
            }
        }
        return true
    }
}
