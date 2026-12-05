package io.github.realgrond.dimensionalworld.common.registries

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import io.github.realgrond.dimensionalworld.common.item.ArtifactEnderGem
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.CreativeModeTab
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack

object DWItems {

    private fun itemKey(name: String): ResourceKey<Item> =
        ResourceKey.create(Registries.ITEM, Dimensionalworld.rl(name))

    val ARTIFACT_ENDERGEM: ArtifactEnderGem = run {
        val key = itemKey("artifact_endergem")
        Registry.register(
            BuiltInRegistries.ITEM,
            key,
            ArtifactEnderGem(Item.Properties().setId(key).stacksTo(1).durability(64))
        )
    }

    val PORTAL_FRAME: Item = run {
        val key = itemKey("portal_frame")
        Registry.register(
            BuiltInRegistries.ITEM,
            key,
            BlockItem(DWBlocks.PORTAL_FRAME, Item.Properties().setId(key))
        )
    }

    val DW_TAB: CreativeModeTab = run {
        val key = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Dimensionalworld.rl("dw_tab"))
        Registry.register(
            BuiltInRegistries.CREATIVE_MODE_TAB,
            key,
            CreativeModeTab.builder(CreativeModeTab.Row.TOP, 0)
                .title(Component.translatable("itemGroup.dimensionalworld"))
                .icon { ARTIFACT_ENDERGEM.defaultInstance }
                .displayItems { _, output ->
                    output.acceptAll(listOf(ARTIFACT_ENDERGEM, PORTAL_FRAME).map { ItemStack(it) })
                }
                .build()
        )
    }

    /** Touching this object runs its initializer, which registers every item and the creative tab. */
    fun register() {}

}
