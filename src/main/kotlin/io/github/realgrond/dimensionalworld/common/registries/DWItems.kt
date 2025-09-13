package io.github.realgrond.dimensionalworld.common.registries

import io.github.realgrond.dimensionalworld.common.Dimensionalworld
import io.github.realgrond.dimensionalworld.common.item.ArtifactEnderGem
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.world.item.CreativeModeTab
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.registries.DeferredRegister
import thedarkcolour.kotlinforforge.neoforge.forge.getValue

object DWItems {
    val ITEMS: DeferredRegister.Items = DeferredRegister.createItems(Dimensionalworld.ID)
    val CREATIVE_TABS: DeferredRegister<CreativeModeTab> =
        DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Dimensionalworld.ID)

    val DW_TAB: CreativeModeTab by CREATIVE_TABS.register("dw_tab") { _ ->
        CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.dimensionalworld"))
            .icon { ARTIFACT_ENDERGEM.defaultInstance }
            .displayItems {
                    _, out -> out.acceptAll(
                listOf(
                    ARTIFACT_ENDERGEM,
                    PORTAL_FRAME
                ).map { ItemStack(it) })
            }
            .build()
    }

    fun register(modBus: IEventBus) {
        ITEMS.register(modBus)
        CREATIVE_TABS.register(modBus)
    }

    val ARTIFACT_ENDERGEM: ArtifactEnderGem by ITEMS.register("artifact_endergem") { _ ->
        ArtifactEnderGem(Item.Properties().stacksTo(1).durability(64))
    }
    val PORTAL_FRAME: Item by ITEMS.registerSimpleBlockItem("portal_frame") { DWBlocks.PORTAL_FRAME }

}
