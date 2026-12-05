package io.github.realgrond.dimensionalworld.common.world

import com.mojang.logging.LogUtils
import io.github.realgrond.dimensionalworld.common.block.PortalBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.BlockUtil
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.level.portal.PortalShape
import net.minecraft.world.level.portal.TeleportTransition
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.BooleanOp
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.Shapes
import org.slf4j.Logger

/**
 * Where [entity] (with everything riding it) arrives through a DW portal, or null to stay at the
 * source portal. Existing exits within 128 blocks of [exitPos] are tried closest first, then a new
 * exit is built. An exit is used only if the arrival box of the entity and of every passenger, at
 * the offsets they keep when teleported together, is inside [border] and free of block collisions.
 * Creation checks the arrival on the planned blocks before changing any, so a null result leaves
 * the target level unchanged.
 *
 * [border] is the target level's world border; tests pass a smaller one.
 */
object DWTravel {

    private val LOGGER: Logger = LogUtils.getLogger()

    @JvmStatic
    fun findExit(
        target: ServerLevel,
        border: WorldBorder,
        entity: Entity,
        originPortalPos: BlockPos,
        exitPos: BlockPos
    ): TeleportTransition? {
        val source = entity.level().getBlockState(originPortalPos)
        val axis: Direction.Axis
        val offset: Vec3
        if (source.hasProperty(BlockStateProperties.HORIZONTAL_AXIS)) {
            axis = source.getValue(BlockStateProperties.HORIZONTAL_AXIS)
            val around = BlockUtil.getLargestRectangleAround(originPortalPos, axis, 21, Direction.Axis.Y, 21) { p ->
                entity.level().getBlockState(p) == source
            }
            offset = entity.getRelativePortalPosition(axis, around)
        } else {
            axis = Direction.Axis.X
            offset = Vec3(0.5, 0.0, 0.0)
        }

        val forcer = DWPortalForcer(target, border)
        val tried = HashSet<BlockPos>()
        for (found in forcer.findPortalsNear(exitPos)) {
            val state = target.getBlockState(found)
            val rectangle = BlockUtil.getLargestRectangleAround(
                found, state.getValue(BlockStateProperties.HORIZONTAL_AXIS), 21, Direction.Axis.Y, 21
            ) { p -> target.getBlockState(p) == state }
            if (!tried.add(rectangle.minCorner)) continue
            val post = TeleportTransition.PLAY_PORTAL_SOUND.then { it.placePortalTicket(found) }
            transition(target, border, rectangle, state.getValue(PortalBlock.AXIS), axis, offset, entity, post)?.let { return it }
        }

        val arrival = DWPortalForcer.ArrivalCheck { rectangle, rectAxis, blocks ->
            groupFits(blocks, border, entity, arrivalTarget(rectangle, rectAxis, offset, entity))
        }
        val altAxis = if (axis == Direction.Axis.X) Direction.Axis.Z else Direction.Axis.X
        for (tryAxis in arrayOf(axis, altAxis)) {
            val created = forcer.createPortal(exitPos, tryAxis, arrival)
            if (created.isPresent) {
                return transition(
                    target, border, created.get(), tryAxis, axis, offset, entity,
                    TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET)
                )
            }
        }
        LOGGER.warn(
            "No DW portal exit for {} near {} in {}: no existing exit or new site fits it inside the world border; staying at the source portal",
            entity.type.descriptionId, exitPos, target.dimension().identifier()
        )
        return null
    }

    /** Arrival position in [rectangle], as in the 1.21.1 original (before collision adjustment). */
    private fun arrivalTarget(rectangle: BlockUtil.FoundRectangle, rectAxis: Direction.Axis, offset: Vec3, entity: Entity): Vec3 {
        val corner = rectangle.minCorner
        val dims = entity.getDimensions(entity.pose)
        val d2 = dims.width().toDouble() / 2.0 + (rectangle.axis1Size - dims.width()) * offset.x
        val d3 = (rectangle.axis2Size - dims.height()) * offset.y
        val d4 = 0.5 + offset.z
        val flag = rectAxis == Direction.Axis.X
        return Vec3(
            corner.x + if (flag) d2 else d4,
            corner.y + d3,
            corner.z + if (flag) d4 else d2
        )
    }

    private fun transition(
        level: ServerLevel,
        border: WorldBorder,
        rectangle: BlockUtil.FoundRectangle,
        rectAxis: Direction.Axis,
        axis: Direction.Axis,
        offset: Vec3,
        entity: Entity,
        post: TeleportTransition.PostTeleportTransition
    ): TeleportTransition? {
        val dims = entity.getDimensions(entity.pose)
        val targetPos = arrivalTarget(rectangle, rectAxis, offset, entity)
        val safe = PortalShape.findCollisionFreePosition(targetPos, level, entity, dims)
        // findCollisionFreePosition returns its input when nothing fits, and ignores the world
        // border and passengers; check both here.
        val pos = sequenceOf(safe, targetPos).firstOrNull { p ->
            level.noCollision(entity, dims.makeBoundingBox(p)) && groupFits(level, border, entity, p)
        } ?: return null
        val speed = entity.deltaMovement
        val i = if (axis == rectAxis) 0 else 90
        val vec3 = if (axis == rectAxis) speed else Vec3(speed.z, speed.y, -speed.x)
        // Absolute rotation (empty relatives set), same as the 1.21 DimensionTransition.
        return TeleportTransition(level, pos, vec3, entity.yRot + i, entity.xRot, post)
    }

    /**
     * True if [root] placed at [rootPos], and each passenger at the same offset from it as now,
     * is inside [border] and does not collide with any block in [blocks].
     */
    @JvmStatic
    fun groupFits(blocks: BlockGetter, border: WorldBorder, root: Entity, rootPos: Vec3): Boolean {
        val delta = rootPos.subtract(root.position())
        val dims = root.getDimensions(root.pose)
        return root.selfAndPassengers.allMatch { e ->
            val box = if (e === root) dims.makeBoundingBox(rootPos) else e.boundingBox.move(delta)
            border.isWithinBounds(box) && !collidesWithBlocks(blocks, e, box)
        }
    }

    private fun collidesWithBlocks(blocks: BlockGetter, entity: Entity, box: AABB): Boolean {
        val boxShape = Shapes.create(box)
        val context = CollisionContext.of(entity)
        // One cell below the box, like vanilla, for blocks taller than a cell (fences, walls).
        for (p in BlockPos.betweenClosed(
            Mth.floor(box.minX), Mth.floor(box.minY) - 1, Mth.floor(box.minZ),
            Mth.floor(box.maxX), Mth.floor(box.maxY), Mth.floor(box.maxZ)
        )) {
            val shape = blocks.getBlockState(p).getCollisionShape(blocks, p, context)
            if (!shape.isEmpty && Shapes.joinIsNotEmpty(shape.move(p), boxShape, BooleanOp.AND)) return true
        }
        return false
    }
}
