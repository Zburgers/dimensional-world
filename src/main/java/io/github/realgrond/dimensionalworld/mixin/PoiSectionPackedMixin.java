package io.github.realgrond.dimensionalworld.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.serialization.Codec;
import io.github.realgrond.dimensionalworld.common.world.DWPoiIndex;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Wraps the POI section codec so sections saved without the DW index marker are read as invalid
 * and rescanned by vanilla once. See {@link DWPoiIndex}.
 */
@Mixin(PoiSection.Packed.class)
public abstract class PoiSectionPackedMixin {

	@ModifyExpressionValue(
		method = "<clinit>",
		at = @At(value = "INVOKE", target = "Lcom/mojang/serialization/codecs/RecordCodecBuilder;create(Ljava/util/function/Function;)Lcom/mojang/serialization/Codec;")
	)
	private static Codec<PoiSection.Packed> dimensionalworld$markIndexed(Codec<PoiSection.Packed> original) {
		return DWPoiIndex.withMarker(original);
	}
}
