package io.github.realgrond.dimensionalworld.common.world

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import io.github.realgrond.dimensionalworld.common.block.PortalBlock
import io.github.realgrond.dimensionalworld.common.registries.DWBlocks
import io.github.realgrond.dimensionalworld.common.registries.DWPoi
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.Vec3i
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.BlockTags
import net.minecraft.tags.TagKey
import net.minecraft.util.BlockUtil
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.ai.village.poi.PoiManager
import net.minecraft.world.entity.ai.village.poi.PoiRecord
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.block.BaseRailBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.FallingBlock
import net.minecraft.world.level.block.SupportType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.RailShape
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.level.levelgen.Heightmap
import java.util.Optional

/**
 * Custom PortalForcer for DWPortal. Provides:
 * - findPortalsNear: existing DW portals near a target position, from the POI index
 * - lightExistingFrameNear: detect a 4x5 portal-frame ring with a 2x3 air interior and light it
 * - createPortal: build a ring and DW portal interior at/near a target position
 *
 * Search order and placement follow the 1.21.1 original. On top of that, createPortal plans every
 * block it would change before changing any, and commits a plan only if:
 * - the ring is inside [border] and between getMinY() and the logical top;
 * - there is a two-high exit lane in front of or behind the opening;
 * - every edit replaces only air, a replaceable block (grass, snow layers, fluids) or a block in
 *   #dimensionalworld:portal_carvable (natural terrain), and never a block entity, an unbreakable
 *   block, a #features_cannot_replace block or another portal's frame;
 * - every fluid next to a cleared cell, and every falling block above one, is sealed with a frame;
 * - no block outside the plan would lose support or be replaced by a neighbour shape update;
 * - the caller's [ArrivalCheck] computes an arrival in the planned world.
 * The plan is then written and the arrival returned, so a caller never has to undo a build. If no
 * plan passes, nothing is changed.
 *
 * [border] is the destination level's world border; tests pass a smaller one.
 */
class DWPortalForcer @JvmOverloads constructor(
    private val level: ServerLevel,
    private val border: WorldBorder = level.worldBorder
) {

    /**
     * Where entities arrive in [rectangle] (a portal on [axis]) when the level looks like [world],
     * or null if they cannot. [world] is the level with the plan's edits applied and the forcer's
     * border; nothing has been written when this runs.
     */
    fun interface ArrivalCheck<T : Any> {
        fun arrive(rectangle: BlockUtil.FoundRectangle, axis: Direction.Axis, world: LevelReader): T?
    }

    /** A portal that was built, and the arrival its [ArrivalCheck] computed before building it. */
    class Created<T : Any>(val rectangle: BlockUtil.FoundRectangle, val arrival: T)

    private val minY: Int get() = level.getMinY()

    /** Highest usable block Y (inclusive): the 1.21.1 min(maxBuildHeight, minBuildHeight + logicalHeight) - 1. */
    private val topY: Int get() = minOf(level.getMaxY(), level.getMinY() + level.getLogicalHeight() - 1)

    /**
     * DW portal cells within [SEARCH_RADIUS] blocks (a square, like the original 128-block spiral),
     * inside the border and between getMinY() and the logical top, closest first, then lowest.
     * Uses the POI index like vanilla PortalForcer: only chunks whose POI data is missing or invalid
     * are loaded, and only to the EMPTY status.
     */
    fun findPortalsNear(center: BlockPos): List<BlockPos> {
        val poi = level.poiManager
        poi.ensureLoadedAndValid(level, center, SEARCH_RADIUS)
        return poi.getInSquare({ it.`is`(DWPoi.PORTAL_KEY) }, center, SEARCH_RADIUS, PoiManager.Occupancy.ANY)
            .map(PoiRecord::getPos)
            .filter { it.y in minY..topY && border.isWithinBounds(it) && level.getBlockState(it).`is`(DWBlocks.PORTAL) }
            .sorted(Comparator.comparingDouble<BlockPos> { it.distSqr(center) }.thenComparingInt(Vec3i::getY))
            .toList()
    }

    fun findClosestPortalPosition(center: BlockPos): Optional<BlockPos> =
        Optional.ofNullable(findPortalsNear(center).firstOrNull())

    fun lightExistingFrameNear(pos: BlockPos): Optional<BlockUtil.FoundRectangle> {
        for (axis in arrayOf(Direction.Axis.X, Direction.Axis.Z)) {
            val hDir = DWPortalGeometry.along(axis)
            for (dy in -2..0) {
                for (dx in -1..0) {
                    val bottomLeft = pos.relative(hDir, dx).above(dy)
                    if (DWPortalGeometry.isReadyToLight(level, bottomLeft, axis)) {
                        val portal = DWBlocks.PORTAL.defaultBlockState().setValue(PortalBlock.AXIS, axis)
                        for (p in DWPortalGeometry.interior(bottomLeft, axis)) {
                            level.setBlock(p, portal, INTERIOR_FLAGS)
                        }
                        return Optional.of(rectangle(bottomLeft))
                    }
                }
            }
        }
        return Optional.empty()
    }

    /** [createPortal] with no arrival requirement. */
    fun createPortal(base: BlockPos, axis: Direction.Axis): Optional<BlockUtil.FoundRectangle> =
        Optional.ofNullable(createPortal(base, axis) { rectangle, _, _ -> rectangle }?.rectangle)

    fun <T : Any> createPortal(base: BlockPos, axis: Direction.Axis, arrival: ArrivalCheck<T>): Created<T>? {
        if (level.isDebug) return null
        val dir = DWPortalGeometry.along(axis)
        val full = ArrayList<Pair<Double, BlockPos>>()
        val partial = ArrayList<Pair<Double, BlockPos>>()
        val maxY = topY
        val mutable = base.mutable()

        // Same scan as the 1.21.1 original (including its column offset and footing rule), with
        // one extra condition: the whole ring must fit the border and height bounds. Every site is
        // kept, so a site whose plan fails can fall through to the next closest.
        for (spiral in BlockPos.spiralAround(base, 16, Direction.EAST, Direction.SOUTH)) {
            val k = minOf(maxY, level.getHeight(Heightmap.Types.MOTION_BLOCKING, spiral.x, spiral.z))
            if (border.isWithinBounds(spiral) && border.isWithinBounds(spiral.relative(dir))) {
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
                                    if (canHostFrame(spiral, mutable, dir, -1) && canHostFrame(spiral, mutable, dir, 1)) {
                                        full += d2 to spiral.immutable()
                                    } else {
                                        partial += d2 to spiral.immutable()
                                    }
                                }
                            }
                        }
                    }
                    l--
                }
            }
        }

        // Free space on both sides: both lanes are already walkable.
        for ((_, origin) in full.sortedBy { it.first }) {
            plan(origin, axis, emptyMap())?.let { p -> commitIfArrives(p, origin, axis, arrival)?.let { return it } }
        }
        // Room for the ring only: use a lane that exists, or clear one.
        for ((_, origin) in partial.sortedBy { it.first }) {
            for (lane in laneOptions(origin, axis)) {
                plan(origin, axis, lane)?.let { p -> commitIfArrives(p, origin, axis, arrival)?.let { return it } }
            }
        }
        // No site: a vanilla-style pocket.
        for (origin in fallbackSites(base, axis)) {
            plan(origin, axis, pocket(origin, axis))?.let { p -> commitIfArrives(p, origin, axis, arrival)?.let { return it } }
        }
        return null
    }

    /** Every block change one site needs, in commit order, and the level as it would look after them. */
    private class Plan(val edits: LinkedHashMap<BlockPos, Edit>, val world: PlannedLevel)

    private class Edit(val state: BlockState, val flags: Int)

    /**
     * Plans [origin]: seals, then [clearing] (lane or pocket cells), then the ring, then the
     * opening. Null if any edit is out of bounds or may not replace the block there, or if a block
     * next to an edit would not survive it.
     */
    private fun plan(origin: BlockPos, axis: Direction.Axis, clearing: Map<BlockPos, BlockState>): Plan? {
        val body = LinkedHashMap<BlockPos, Edit>()
        for ((p, st) in clearing) body[p] = Edit(st, Block.UPDATE_ALL)
        // The ring goes in after the clearing and the opening last, as in the original: a portal
        // cell placed before its ring is complete is removed by the ring's shape updates. Remove
        // before re-adding so a cell the clearing already listed moves to its later slot.
        for (p in DWPortalGeometry.ring(origin, axis)) {
            body.remove(p)
            body[p] = Edit(FRAME, Block.UPDATE_ALL)
        }
        val portal = DWBlocks.PORTAL.defaultBlockState().setValue(PortalBlock.AXIS, axis)
        for (p in DWPortalGeometry.interior(origin, axis)) {
            body.remove(p)
            body[p] = Edit(portal, INTERIOR_FLAGS)
        }

        // A fluid next to a cleared cell would flood the lane, and a falling block above one would
        // drop into it. Replace those neighbours with frame blocks first.
        val seals = LinkedHashMap<BlockPos, Edit>()
        for ((p, edit) in body) {
            if (!edit.state.isAir) continue
            for (d in Direction.entries) {
                val n = p.relative(d)
                if (n in body || n in seals) continue
                val st = level.getBlockState(n)
                if (!st.fluidState.isEmpty || (d == Direction.UP && st.block is FallingBlock)) {
                    seals[n] = Edit(FRAME, Block.UPDATE_ALL)
                }
            }
        }

        val edits = LinkedHashMap<BlockPos, Edit>(seals)
        edits.putAll(body)
        if (!canApply(edits)) return null
        return Plan(edits, PlannedLevel(level, edits.mapValues { it.value.state }, border))
    }

    private fun canApply(edits: Map<BlockPos, Edit>): Boolean {
        return edits.all { (pos, edit) -> mayReplace(pos, edit.state) } && neighboursSurvive(edits)
    }

    /**
     * Computes the arrival on the planned world; if there is one, writes the plan and returns it.
     * Every check (bounds, replaceable blocks, neighbours, arrival) has passed before the first
     * block is written, so nothing after this can cancel the travel.
     */
    private fun <T : Any> commitIfArrives(plan: Plan, origin: BlockPos, axis: Direction.Axis, arrival: ArrivalCheck<T>): Created<T>? {
        val rectangle = rectangle(origin)
        val arrived = arrival.arrive(rectangle, axis, plan.world) ?: return null
        // Loading saved entities can run server tasks. Recheck the edits against the live world.
        if (!canApply(plan.edits)) return null
        for ((p, edit) in plan.edits) level.setBlock(p, edit.state, edit.flags)
        return Created(rectangle, arrived)
    }

    /**
     * True if [p] may become [target]: inside the border and the build height, the block there is
     * not a block entity, unbreakable, in #features_cannot_replace, or another ring's frame, and it
     * is air, replaceable (grass, snow layers, fluids) or natural terrain in
     * #dimensionalworld:portal_carvable.
     */
    private fun mayReplace(p: BlockPos, target: BlockState): Boolean {
        if (!inBounds(p)) return false
        val current = level.getBlockState(p)
        if (current == target) return true
        if (current.hasBlockEntity()) return false
        if (current.getDestroySpeed(level, p) < 0) return false
        if (current.`is`(BlockTags.FEATURES_CANNOT_REPLACE)) return false
        if (current.`is`(DWBlocks.PORTAL_FRAME) || current.`is`(DWBlocks.PORTAL)) return false
        return current.isAir || current.canBeReplaced() || current.`is`(PORTAL_CARVABLE)
    }

    /**
     * True if every block next to an edit (and not itself edited) keeps its support and its block
     * after the edits: it can still survive where it could before, and the shape update its edited
     * neighbour sends it would not turn it into another block (a wall sign or torch losing its wall,
     * a bed or door losing its other half).
     */
    private fun neighboursSurvive(edits: Map<BlockPos, Edit>): Boolean {
        val random = RandomSource.create(0L)
        val applied = HashMap<BlockPos, BlockState>()
        val world = PlannedLevel(level, applied, border)
        for ((p, edit) in edits) {
            if (level.getBlockState(p) == edit.state) continue
            // Check in commit order, since a block can lose support before a later edit adds it back.
            applied[p] = edit.state
            for (d in Direction.entries) {
                val n = p.relative(d)
                if (n in edits) continue
                val st = level.getBlockState(n)
                if (st.isAir) continue
                if (st.canSurvive(level, n) && !st.canSurvive(world, n)) return false
                val rail = st.block as? BaseRailBlock
                if (rail != null && losesSlopeSupport(st.getValue(rail.shapeProperty), d.opposite, world, p)) return false
                val updated = st.updateShape(world, PlannedLevel.NoTicks, n, d.opposite, p, edit.state, random)
                if (!updated.`is`(st.block)) return false
            }
        }
        return true
    }

    // BaseRailBlock checks the high end of an ascending rail in neighborChanged, separately
    // from the floor support checked by canSurvive.
    private fun losesSlopeSupport(shape: RailShape, direction: Direction, world: PlannedLevel, pos: BlockPos): Boolean {
        val support = when (shape) {
            RailShape.ASCENDING_EAST -> Direction.EAST
            RailShape.ASCENDING_WEST -> Direction.WEST
            RailShape.ASCENDING_NORTH -> Direction.NORTH
            RailShape.ASCENDING_SOUTH -> Direction.SOUTH
            else -> return false
        }
        return direction == support &&
            !world.getBlockState(pos).isFaceSturdy(world, pos, Direction.UP, SupportType.RIGID)
    }

    /**
     * Lane options for a partial site, in order: an existing lane in front of or behind the
     * opening (no edits), then a cleared one (frame floor if not sturdy, three air cells above).
     */
    private fun laneOptions(origin: BlockPos, axis: Direction.Axis): List<Map<BlockPos, BlockState>> {
        val dir = DWPortalGeometry.along(axis)
        val side = dir.clockWise
        val out = ArrayList<Map<BlockPos, BlockState>>(4)
        fun floors(s: Int) = (0 until DWPortalGeometry.WIDTH).map { a -> origin.relative(dir, a).relative(side, s).below() }
        fun cellsFit(s: Int) = floors(s).all { f -> (0..3).all { inBounds(f.above(it)) } }
        for (s in SIDES) {
            if (cellsFit(s) && isLane(floors(s))) out += emptyMap()
        }
        for (s in SIDES) {
            if (!cellsFit(s)) continue
            val cleared = LinkedHashMap<BlockPos, BlockState>()
            for (floor in floors(s)) {
                if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) cleared[floor] = FRAME
                for (h in 1..3) cleared[floor.above(h)] = AIR
            }
            out += cleared
        }
        return out
    }

    private fun isLane(floors: List<BlockPos>): Boolean = floors.all { floor ->
        level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP) && (1..2).all { h ->
            val p = floor.above(h)
            val st = level.getBlockState(p)
            st.getCollisionShape(level, p).isEmpty && st.fluidState.isEmpty
        }
    }

    /**
     * The 1.21.1 fallback position (column offset by one against the axis, y clamped to
     * [minY + 1, topY - 9], clamped to the border), then nearby positions in order of distance,
     * keeping those whose ring and vanilla-style pocket fit the border and height bounds.
     */
    private fun fallbackSites(base: BlockPos, axis: Direction.Axis): List<BlockPos> {
        val dir = DWPortalGeometry.along(axis)
        val side = dir.clockWise
        val low = minY + 1
        val high = topY - 9
        if (high < low) return emptyList()
        val start = border.clampToBounds(
            BlockPos(base.x - dir.stepX, Mth.clamp(base.y, low, high), base.z - dir.stepZ)
        )
        val candidates = ArrayList<BlockPos>()
        for (a in -3..3) for (s in -3..3) candidates += start.relative(dir, a).relative(side, s)
        candidates.sortBy { it.distSqr(start) }
        return candidates.filter { ringFits(it, axis) && pocket(it, axis).keys.all(::inBounds) }
    }

    /** Vanilla PortalForcer pocket: one cell either side of the opening's two columns, heights -1..2; frame floor, air above. */
    private fun pocket(origin: BlockPos, axis: Direction.Axis): Map<BlockPos, BlockState> {
        val dir = DWPortalGeometry.along(axis)
        val side = dir.clockWise
        val out = LinkedHashMap<BlockPos, BlockState>(24)
        for (s in -1..1) for (a in 0 until DWPortalGeometry.WIDTH) for (h in -1..2) {
            out[origin.relative(dir, a).relative(side, s).above(h)] = if (h < 0) FRAME else AIR
        }
        return out
    }

    private fun ringFits(origin: BlockPos, axis: Direction.Axis): Boolean =
        DWPortalGeometry.ring(origin, axis).all(::inBounds)

    /** Whole block inside the world border, and between getMinY() and the logical top. */
    private fun inBounds(p: BlockPos): Boolean = p.y in minY..topY && blockInBorder(p)

    private fun blockInBorder(p: BlockPos): Boolean =
        border.isWithinBounds(p.x.toDouble(), p.z.toDouble()) &&
            border.isWithinBounds(p.x + 1.0 - 1.0E-5, p.z + 1.0 - 1.0E-5)

    private fun rectangle(bottomLeft: BlockPos) =
        BlockUtil.FoundRectangle(bottomLeft.immutable(), DWPortalGeometry.WIDTH, DWPortalGeometry.HEIGHT)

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

    companion object {
        /** The original's 128-block search, as a square like its spiral. */
        const val SEARCH_RADIUS = 128
        private const val INTERIOR_FLAGS = Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE
        private val SIDES = intArrayOf(-1, 1)

        /** Natural terrain a forced exit may carve; see data/dimensionalworld/tags/block/portal_carvable.json. */
        @JvmField
        val PORTAL_CARVABLE: TagKey<Block> = TagKey.create(Registries.BLOCK, Dimensionalworld.rl("portal_carvable"))
        private val FRAME: BlockState get() = DWBlocks.PORTAL_FRAME.defaultBlockState()
        private val AIR: BlockState get() = Blocks.AIR.defaultBlockState()
    }
}
