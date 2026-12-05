package io.github.realgrond.dimensionalworld.common.world

import com.mojang.datafixers.util.Pair
import com.mojang.serialization.Codec
import com.mojang.serialization.DataResult
import com.mojang.serialization.DynamicOps
import net.minecraft.world.entity.ai.village.poi.PoiSection

/**
 * Makes vanilla re-index POI sections saved without the DW portal POI type.
 *
 * Worlds from before this port (or from before the DW POI type existed) can store a section as
 * valid while it holds DW portal blocks that it does not list. Vanilla's PoiManager trusts valid
 * sections: ensureLoadedAndValid only loads a chunk when one of its sections is missing or
 * invalid, so an exit lookup would miss such a portal and build a duplicate.
 *
 * The section codec is wrapped (see PoiSectionPackedMixin) so every section it writes carries
 * [MARKER], and a section read without it is treated as invalid, whatever its "Valid" flag. Vanilla
 * then handles it like a section invalidated by a data upgrade: the next lookup that needs it, or
 * the next load of its chunk, loads the chunk (to the EMPTY status) and rescans the section once,
 * keeping its existing records; the section is marked dirty and saved with the marker. The extra
 * key is ignored by vanilla if the mod is removed.
 */
object DWPoiIndex {

    const val MARKER = "dimensionalworld:poi_index"
    const val VERSION = 1

    @JvmStatic
    fun withMarker(codec: Codec<PoiSection.Packed>): Codec<PoiSection.Packed> = object : Codec<PoiSection.Packed> {
        override fun <T : Any?> encode(input: PoiSection.Packed, ops: DynamicOps<T>, prefix: T): DataResult<T> =
            codec.encode(input, ops, prefix).flatMap { ops.mergeToMap(it, ops.createString(MARKER), ops.createInt(VERSION)) }

        override fun <T : Any?> decode(ops: DynamicOps<T>, input: T): DataResult<Pair<PoiSection.Packed, T>> =
            codec.decode(ops, input).map { decoded ->
                val marked = ops.get(input, MARKER).flatMap(ops::getNumberValue).result()
                    .map { it.toInt() >= VERSION }
                    .orElse(false)
                if (marked || !decoded.first.isValid) decoded
                else Pair.of(PoiSection.Packed(false, decoded.first.records), decoded.second)
            }

        override fun toString(): String = "DWPoiIndex[$codec]"
    }
}
