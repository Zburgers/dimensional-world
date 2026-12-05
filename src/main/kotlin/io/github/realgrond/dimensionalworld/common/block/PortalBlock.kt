package io.github.realgrond.dimensionalworld.common.block

import io.github.realgrond.dimensionalworld.common.registries.DWDimensions
import io.github.realgrond.dimensionalworld.common.world.DWPortalGeometry
import io.github.realgrond.dimensionalworld.common.world.DWTravel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.InsideBlockEffectApplier
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelAccessor
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.ScheduledTickAccess
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlockContainer
import net.minecraft.world.level.block.Portal
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.EnumProperty
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.level.material.MapColor
import net.minecraft.world.level.portal.TeleportTransition
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape

class PortalBlock(id: ResourceKey<Block>) : Block(
    Properties.of()
        .setId(id)
        .mapColor(MapColor.COLOR_PURPLE)
        .noCollision()
        .lightLevel { 11 }
        .strength(-1.0f, 3_600_000.0f)
), Portal, LiquidBlockContainer {

    companion object {
        val AXIS: EnumProperty<Direction.Axis> = BlockStateProperties.HORIZONTAL_AXIS
        private val X_AXIS_AABB: VoxelShape = box(0.0, 0.0, 6.0, 16.0, 16.0, 10.0)
        private val Z_AXIS_AABB: VoxelShape = box(6.0, 0.0, 0.0, 10.0, 16.0, 16.0)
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
        if (target.isDebug || !level.isAllowedToEnterPortal(target) || !entity.canTeleport(level, target)) return null

        val worldBorder: WorldBorder = target.worldBorder
        val scale = DimensionType.getTeleportationScale(level.dimensionType(), target.dimensionType())
        val exitPos = worldBorder.clampToBounds(entity.x * scale, entity.y, entity.z * scale)

        // Treat as a non-Nether portal search/creation (no special nether rules)
        return DWTravel.findExit(target, worldBorder, entity, pos, exitPos)
    }

    override fun getLocalTransition(): Portal.Transition {
        return Portal.Transition.NONE
    }

    // Fluids never flow into or replace a portal cell. Vanilla's FlowingFluid excludes the nether
    // portal block by identity; for other blocks it asks LiquidBlockContainer.canPlaceLiquid.
    override fun canPlaceLiquid(user: LivingEntity?, level: BlockGetter, pos: BlockPos, state: BlockState, type: Fluid): Boolean = false

    override fun placeLiquid(level: LevelAccessor, pos: BlockPos, state: BlockState, fluidState: FluidState): Boolean = false
}
