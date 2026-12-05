package io.github.realgrond.dimensionalworld.mixin;

import io.github.realgrond.dimensionalworld.common.registries.DWBlocks;
import io.github.realgrond.dimensionalworld.common.registries.DWPoi;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Indexes DW portal blocks that a chunk section's stored POI data does not list.
 *
 * <p>Vanilla calls {@code checkConsistencyWithBlocks} for every section it reads from disk. It
 * scans a section only when no POI data was stored for it or the stored data is marked invalid.
 * Worlds made before the DW POI type existed can have sections stored as valid (because they held
 * another POI, such as a bed or a nether portal) that also hold DW portal blocks; vanilla never
 * rescans those, so this adds the missing records. It only does work for sections whose palette
 * contains a DW portal block.
 */
@Mixin(PoiManager.class)
public abstract class PoiManagerMixin {

	@Inject(method = "checkConsistencyWithBlocks", at = @At("TAIL"))
	private void dimensionalworld$indexPortals(SectionPos sectionPos, LevelChunkSection blockSection, CallbackInfo ci) {
		if (!blockSection.maybeHas(state -> state.is(DWBlocks.INSTANCE.getPORTAL()))) {
			return;
		}
		PoiManager self = (PoiManager) (Object) this;
		Holder<PoiType> type = BuiltInRegistries.POINT_OF_INTEREST_TYPE.getOrThrow(DWPoi.INSTANCE.getPORTAL_KEY());
		sectionPos.blocksInside().forEach(pos -> {
			if (blockSection.getBlockState(
					SectionPos.sectionRelative(pos.getX()),
					SectionPos.sectionRelative(pos.getY()),
					SectionPos.sectionRelative(pos.getZ())
				).is(DWBlocks.INSTANCE.getPORTAL())
				&& self.getType(pos).isEmpty()) {
				self.add(pos.immutable(), type);
			}
		});
	}
}
