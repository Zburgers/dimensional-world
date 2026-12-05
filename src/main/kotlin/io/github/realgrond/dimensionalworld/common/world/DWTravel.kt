package io.github.realgrond.dimensionalworld.common.world

import com.mojang.logging.LogUtils
import io.github.realgrond.dimensionalworld.common.block.PortalBlock
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.BlockUtil
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityDimensions
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.CollisionGetter
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.level.portal.TeleportTransition
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.EntityCollisionContext
import net.minecraft.world.phys.shapes.Shapes
import kotlin.math.PI
import org.slf4j.Logger
import java.util.UUID

/**
 * Where [entity] (with everything riding it) arrives through a DW portal, or null to stay at the
 * source portal. Existing exits within 128 blocks of [exitPos] are tried closest first, then a new
 * exit is built.
 *
 * An exit is used only if the whole riding group arrives without colliding with blocks or
 * collidable entities (boats, minecarts, shulkers) and inside [border]: the entity at its arrival
 * position, and each passenger both where vanilla teleports it (its current offset from its
 * vehicle) and where vanilla then re-seats it (its seat, rotated with the vehicle's new yaw). For
 * a new exit this arrival is computed on the planned world before any block is written, and the
 * transition returned is exactly that arrival, so a null result leaves the target level unchanged
 * and a non-null one is never cancelled after building.
 *
 * [border] is the target level's world border; tests pass a smaller one.
 */
object DWTravel {

    private val LOGGER: Logger = LogUtils.getLogger()

    /** An arrival position and the yaw change (0 or 90 degrees) between source and exit portal. */
    class Arrival(val position: Vec3, val yRotDelta: Int)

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
        val asIs = PlannedLevel(target, emptyMap(), border)
        val destinationEntities = ArrivalEntities(target)
        val tried = HashSet<BlockPos>()
        for (found in forcer.findPortalsNear(exitPos)) {
            val state = target.getBlockState(found)
            val rectangle = BlockUtil.getLargestRectangleAround(
                found, state.getValue(BlockStateProperties.HORIZONTAL_AXIS), 21, Direction.Axis.Y, 21
            ) { p -> target.getBlockState(p) == state }
            if (!tried.add(rectangle.minCorner)) continue
            val arrival = arrival(asIs, border, rectangle, state.getValue(PortalBlock.AXIS), axis, offset, entity, destinationEntities) ?: continue
            return transition(target, entity, arrival, TeleportTransition.PLAY_PORTAL_SOUND.then { it.placePortalTicket(found) })
        }

        val check = DWPortalForcer.ArrivalCheck { rectangle, rectAxis, world ->
            arrival(world, border, rectangle, rectAxis, axis, offset, entity, destinationEntities)?.let {
                transition(target, entity, it, TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET))
            }
        }
        val altAxis = if (axis == Direction.Axis.X) Direction.Axis.Z else Direction.Axis.X
        for (tryAxis in arrayOf(axis, altAxis)) {
            val created = forcer.createPortal(exitPos, tryAxis, check) ?: continue
            return created.arrival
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

    /**
     * Where [entity] and its passengers arrive in [rectangle] (a portal on [rectAxis]) when the
     * target looks like [world], or null. As vanilla: the original's target, moved by
     * PortalShape.findCollisionFreePosition (run here against [world], so it sees planned blocks),
     * then the unmoved target; the first one where the whole group fits is used.
     */
    @JvmStatic
    fun arrival(
        world: CollisionGetter,
        border: WorldBorder,
        rectangle: BlockUtil.FoundRectangle,
        rectAxis: Direction.Axis,
        axis: Direction.Axis,
        offset: Vec3,
        entity: Entity
    ): Arrival? = arrival(world, border, rectangle, rectAxis, axis, offset, entity, null)

    private fun arrival(
        world: CollisionGetter,
        border: WorldBorder,
        rectangle: BlockUtil.FoundRectangle,
        rectAxis: Direction.Axis,
        axis: Direction.Axis,
        offset: Vec3,
        entity: Entity,
        destinationEntities: ArrivalEntities?
    ): Arrival? {
        val targetPos = arrivalTarget(rectangle, rectAxis, offset, entity)
        val dims = entity.getDimensions(entity.pose)
        val yRotDelta = if (axis == rectAxis) 0 else 90
        val bodies = ridingPositions(entity, yRotDelta)
        val lift = -bodies.minOf { it.offset.y }
        val starts = if (lift > 0) listOf(targetPos, targetPos.add(0.0, lift, 0.0)) else listOf(targetPos)
        for (start in starts) {
            val safe = collisionFreePosition(world, start, entity, dims)
            for (pos in listOf(safe, start).distinct()) {
                val boxes = arrivalBoxes(bodies, pos)
                if (!groupFits(world, border, boxes)) continue
                if (destinationEntities != null) {
                    if (!destinationEntities.loadFor(boxes.map { it.box })) continue
                    val updated = arrivalBoxes(ridingPositions(entity, yRotDelta), pos)
                    if (entity.isRemoved || !destinationEntities.isLoadedFor(updated.map { it.box }) ||
                        !groupFits(world, border, updated)
                    ) continue
                }
                return Arrival(pos, yRotDelta)
            }
        }
        return null
    }

    private fun transition(
        level: ServerLevel,
        entity: Entity,
        arrival: Arrival,
        post: TeleportTransition.PostTeleportTransition
    ): TeleportTransition {
        val speed = entity.deltaMovement
        val vec3 = if (arrival.yRotDelta == 0) speed else Vec3(speed.z, speed.y, -speed.x)
        // Absolute rotation (empty relatives set), same as the 1.21 DimensionTransition.
        return TeleportTransition(
            level, arrival.position, vec3, entity.yRot + arrival.yRotDelta, entity.xRot, PortalArrival(entity.uuid, post)
        )
    }

    /** Identifies DW transitions and seats the complete group as soon as the root arrives. */
    class PortalArrival(
        private val root: UUID,
        private val post: TeleportTransition.PostTeleportTransition
    ) : TeleportTransition.PostTeleportTransition {
        override fun onTransition(entity: Entity) {
            if (entity.uuid == root) seatPassengers(entity)
            post.onTransition(entity)
        }

        private fun seatPassengers(vehicle: Entity) {
            for (passenger in vehicle.passengers) {
                vehicle.positionRider(passenger)
                seatPassengers(passenger)
            }
        }
    }

    /** Vanilla PortalShape.findCollisionFreePosition, on any [CollisionGetter] rather than a ServerLevel. */
    private fun collisionFreePosition(world: CollisionGetter, bottomCenter: Vec3, entity: Entity, dims: EntityDimensions): Vec3 {
        if (dims.width() > 4.0f || dims.height() > 4.0f) return bottomCenter
        val halfHeight = dims.height() / 2.0
        val center = bottomCenter.add(0.0, halfHeight, 0.0)
        val allowedCenters = Shapes.create(
            AABB.ofSize(center, dims.width().toDouble(), 0.0, dims.width().toDouble()).expandTowards(0.0, 1.0, 0.0).inflate(1.0E-6)
        )
        return world.findFreePosition(entity, allowedCenters, center, dims.width().toDouble(), dims.height().toDouble(), dims.width().toDouble())
            .map { it.subtract(0.0, halfHeight, 0.0) }
            .orElse(bottomCenter)
    }

    /** Full boxes, both on transfer and after vanilla moves passengers to their seats. */
    @JvmStatic
    fun groupFits(world: CollisionGetter, border: WorldBorder, root: Entity, rootPos: Vec3, yRotDelta: Int): Boolean =
        groupFits(world, border, arrivalBoxes(ridingPositions(root, yRotDelta), rootPos))

    private data class Body(val entity: Entity, val offset: Vec3)

    private fun ridingPositions(root: Entity, yRotDelta: Int): List<Body> = buildList {
        val turn = (-yRotDelta * PI / 180).toFloat()
        add(Body(root, Vec3.ZERO))

        fun addPassengers(vehicle: Entity, seatedOffset: Vec3) {
            for (passenger in vehicle.passengers) {
                val transferred = passenger.position().subtract(root.position())
                val vehicleAnchor = vehicle.getPassengerRidingPosition(passenger).subtract(vehicle.position())
                val passengerAnchor = passenger.getVehicleAttachmentPoint(vehicle)
                // Vanilla adds the same yaw delta to the vehicle and passenger. Both attachment
                // vectors rotate with their respective entities before positionRider subtracts them.
                val seated = seatedOffset.add(vehicleAnchor.subtract(passengerAnchor).yRot(turn))
                add(Body(passenger, transferred))
                add(Body(passenger, seated))
                addPassengers(passenger, seated)
            }
        }

        addPassengers(root, Vec3.ZERO)
    }

    private data class ArrivalBox(val entity: Entity, val box: AABB)

    private fun arrivalBoxes(bodies: List<Body>, rootPos: Vec3): List<ArrivalBox> =
        bodies.map { (entity, offset) ->
            ArrivalBox(entity, entity.getDimensions(entity.pose).makeBoundingBox(rootPos.add(offset)))
        }

    private fun groupFits(world: CollisionGetter, border: WorldBorder, boxes: List<ArrivalBox>): Boolean =
        boxes.all { (entity, box) ->
            border.isWithinBounds(box) &&
                world.getBlockCollisionsFromContext(ArrivalCollisionContext(entity, box.minY), box).none() &&
                world.noEntityCollision(entity, box)
        }

    // CollisionContext.withPosition uses placement rules, which ignore scaffolding and powder snow.
    private class ArrivalCollisionContext(entity: Entity, bottomY: Double) : EntityCollisionContext(
        entity.isDescending,
        false,
        bottomY,
        (entity as? LivingEntity)?.mainHandItem ?: ItemStack.EMPTY,
        false,
        entity
    )
}
