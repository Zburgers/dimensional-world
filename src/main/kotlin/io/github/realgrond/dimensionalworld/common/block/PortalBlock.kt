package io.github.realgrond.dimensionalworld.common.block

import com.mojang.logging.LogUtils
import io.github.realgrond.dimensionalworld.common.registries.DWDimensions
import io.github.realgrond.dimensionalworld.common.world.DWPortalForcer
import io.github.realgrond.dimensionalworld.common.world.DWPortalGeometry
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.BlockUtil
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.InsideBlockEffectApplier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.ScheduledTickAccess
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.Portal
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.EnumProperty
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.material.MapColor
import net.minecraft.world.level.portal.PortalShape
import net.minecraft.world.level.portal.TeleportTransition
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape
import org.slf4j.Logger

class PortalBlock(id: ResourceKey<Block>) : Block(
    Properties.of()
        .setId(id)
        .mapColor(MapColor.COLOR_PURPLE)
        .noCollision()
        .lightLevel { 11 }
        .strength(-1.0f, 3_600_000.0f)
), Portal {

    companion object {
        val AXIS: EnumProperty<Direction.Axis> = BlockStateProperties.HORIZONTAL_AXIS
        private val X_AXIS_AABB: VoxelShape = box(0.0, 0.0, 6.0, 16.0, 16.0, 10.0)
        private val Z_AXIS_AABB: VoxelShape = box(6.0, 0.0, 0.0, 10.0, 16.0, 16.0)
        private val LOGGER: Logger = LogUtils.getLogger()
    }

    init {
        registerDefaultState(stateDefinition.any().setValue(AXIS, Direction.Axis.X))
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        builder.add(AXIS)
    }

    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape {
        return when (state.getValue(AXIS)) {
            Direction.Axis.Z -> Z_AXIS_AABB
            else -> X_AXIS_AABB
        }
    }

    override fun getCloneItemStack(level: LevelReader, pos: BlockPos, state: BlockState, includeData: Boolean): ItemStack =
        ItemStack.EMPTY

    override fun rotate(state: BlockState, rot: Rotation): BlockState {
        return when (rot) {
            Rotation.COUNTERCLOCKWISE_90, Rotation.CLOCKWISE_90 -> when (state.getValue(AXIS)) {
                Direction.Axis.Z -> state.setValue(AXIS, Direction.Axis.X)
                Direction.Axis.X -> state.setValue(AXIS, Direction.Axis.Z)
                else -> state
            }
            else -> state
        }
    }

    override fun updateShape(
        state: BlockState,
        level: LevelReader,
        ticks: ScheduledTickAccess,
        pos: BlockPos,
        directionToNeighbour: Direction,
        neighbourPos: BlockPos,
        neighbourState: BlockState,
        random: RandomSource
    ): BlockState {
        // Keep the cell only while it belongs to a full 2x3 opening of DW portal inside an intact
        // 4x5 ring. Ring corners are covered by PortalFrame.affectNeighborsAfterRemoval.
        return if (!DWPortalGeometry.isInIntactPortal(level, pos, state.getValue(AXIS))) {
            Blocks.AIR.defaultBlockState()
        } else {
            super.updateShape(state, level, ticks, pos, directionToNeighbour, neighbourPos, neighbourState, random)
        }
    }

    override fun entityInside(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        entity: Entity,
        effectApplier: InsideBlockEffectApplier,
        isPrecise: Boolean
    ) {
        if (entity.canUsePortal(false)) {
            entity.setAsInsidePortal(this, pos)
        }
    }

    override fun getPortalTransitionTime(level: ServerLevel, entity: Entity): Int {
        return 0
    }

    override fun getPortalDestination(level: ServerLevel, entity: Entity, pos: BlockPos): TeleportTransition? {
        // Disallow usage in Nether/End; allow Overworld and any custom dimensions
        val dim = level.dimension()
        if (dim == Level.NETHER || dim == Level.END) return null
        // Toggle between our dimension and the Overworld
        val targetKey = if (dim == DWDimensions.DIMENSION_KEY) Level.OVERWORLD else DWDimensions.DIMENSION_KEY
        val target = level.server.getLevel(targetKey) ?: return null

        val worldBorder: WorldBorder = target.worldBorder
        val scale = DimensionType.getTeleportationScale(level.dimensionType(), target.dimensionType())
        val exitPos = worldBorder.clampToBounds(entity.x * scale, entity.y, entity.z * scale)

        // Treat as a non-Nether portal search/creation (no special nether rules)
        return getExitPortal(target, entity, pos, exitPos, worldBorder)
    }

    private fun getExitPortal(
        targetLevel: ServerLevel,
        entity: Entity,
        originPortalPos: BlockPos,
        exitPos: BlockPos,
        worldBorder: WorldBorder
    ): TeleportTransition? {
        val forcer = DWPortalForcer(targetLevel)
        val optional = forcer.findClosestPortalPosition(exitPos, worldBorder)

        val rectangle: BlockUtil.FoundRectangle
        val post: TeleportTransition.PostTeleportTransition
        if (optional.isPresent) {
            val blockpos = optional.get()
            val blockstate = targetLevel.getBlockState(blockpos)
            rectangle = BlockUtil.getLargestRectangleAround(
                blockpos,
                blockstate.getValue(BlockStateProperties.HORIZONTAL_AXIS),
                21,
                Direction.Axis.Y,
                21
            ) { p -> targetLevel.getBlockState(p) == blockstate }
            post = TeleportTransition.PLAY_PORTAL_SOUND.then { it.placePortalTicket(blockpos) }
        } else {
            val axisFromOrigin = entity.level().getBlockState(originPortalPos).getOptionalValue(AXIS).orElse(Direction.Axis.X)
            var created = forcer.createPortal(exitPos, axisFromOrigin)
            if (created.isEmpty) {
                // Fallback: try the alternate axis as well
                val altAxis = if (axisFromOrigin == Direction.Axis.X) Direction.Axis.Z else Direction.Axis.X
                created = forcer.createPortal(exitPos, altAxis)
            }
            if (created.isEmpty) {
                LOGGER.error("Unable to create a portal at $exitPos in ${targetLevel.dimension().identifier()}, likely blocked by world border or height limits")
                return null
            }
            rectangle = created.get()
            post = TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET)
        }

        return getDimensionTransitionFromExit(entity, originPortalPos, rectangle, targetLevel, post)
    }

    private fun getDimensionTransitionFromExit(
        entity: Entity,
        pos: BlockPos,
        rectangle: BlockUtil.FoundRectangle,
        level: ServerLevel,
        post: TeleportTransition.PostTeleportTransition
    ): TeleportTransition? {
        val blockstate = entity.level().getBlockState(pos)
        val axis: Direction.Axis
        val offset: Vec3
        if (blockstate.hasProperty(BlockStateProperties.HORIZONTAL_AXIS)) {
            axis = blockstate.getValue(BlockStateProperties.HORIZONTAL_AXIS)
            val around = BlockUtil.getLargestRectangleAround(
                pos,
                axis,
                21,
                Direction.Axis.Y,
                21
            ) { p -> entity.level().getBlockState(p) == blockstate }
            offset = entity.getRelativePortalPosition(axis, around)
        } else {
            axis = Direction.Axis.X
            offset = Vec3(0.5, 0.0, 0.0)
        }
        return createDimensionTransition(level, rectangle, axis, offset, entity, entity.deltaMovement, entity.yRot, entity.xRot, post)
    }

    private fun createDimensionTransition(
        level: ServerLevel,
        rectangle: BlockUtil.FoundRectangle,
        axis: Direction.Axis,
        offset: Vec3,
        entity: Entity,
        speed: Vec3,
        yRot: Float,
        xRot: Float,
        post: TeleportTransition.PostTeleportTransition
    ): TeleportTransition? {
        val blockpos = rectangle.minCorner
        val blockstate = level.getBlockState(blockpos)
        val rectAxis = blockstate.getOptionalValue(BlockStateProperties.HORIZONTAL_AXIS).orElse(Direction.Axis.X)
        val d0 = rectangle.axis1Size.toDouble()
        val d1 = rectangle.axis2Size.toDouble()
        val dims = entity.getDimensions(entity.pose)
        val i = if (axis == rectAxis) 0 else 90
        val vec3 = if (axis == rectAxis) speed else Vec3(speed.z, speed.y, -speed.x)
        val d2 = dims.width().toDouble() / 2.0 + (d0 - dims.width()) * offset.x
        val d3 = (d1 - dims.height()) * offset.y
        val d4 = 0.5 + offset.z
        val flag = rectAxis == Direction.Axis.X
        val targetPos = Vec3(
            blockpos.x.toDouble() + if (flag) d2 else d4,
            blockpos.y.toDouble() + d3,
            blockpos.z.toDouble() + if (flag) d4 else d2
        )
        val safe = PortalShape.findCollisionFreePosition(targetPos, level, entity, dims)
        // findCollisionFreePosition returns its input unchanged when nothing fits. Never place the
        // entity inside blocks: stay at the source portal instead.
        if (!level.noCollision(entity, dims.makeBoundingBox(safe))) {
            LOGGER.warn("No collision-free exit for {} at {} in {}; staying at the source portal",
                entity.type.descriptionId, rectangle.minCorner, level.dimension().identifier())
            return null
        }
        // Absolute rotation (empty relatives set), same as the 1.21 DimensionTransition.
        return TeleportTransition(level, safe, vec3, yRot + i, xRot, post)
    }

    override fun getLocalTransition(): Portal.Transition {
        return Portal.Transition.NONE
    }
}
