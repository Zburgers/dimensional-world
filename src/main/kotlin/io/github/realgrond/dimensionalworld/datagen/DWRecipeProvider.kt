package io.github.realgrond.dimensionalworld.datagen

import io.github.realgrond.dimensionalworld.common.registries.DWItems
import net.minecraft.core.HolderLookup
import net.minecraft.data.PackOutput
import net.minecraft.data.recipes.RecipeCategory
import net.minecraft.data.recipes.RecipeOutput
import net.minecraft.data.recipes.RecipeProvider
import net.minecraft.data.recipes.ShapedRecipeBuilder
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.concurrent.CompletableFuture

class DWRecipeProvider(packOutput: PackOutput, lookupProvider: CompletableFuture<HolderLookup.Provider>) :
    RecipeProvider(packOutput, lookupProvider) {

    override fun buildRecipes(recipeOutput: RecipeOutput) {
        ShapedRecipeBuilder.shaped(RecipeCategory.MISC, DWItems.ARTIFACT_ENDERGEM)
            .pattern(" E ")
            .pattern("EPE")
            .pattern(" E ")
            .define('E', Items.EMERALD)
            .define('P', Items.ENDER_PEARL)
            .unlockedBy(getHasName(Items.EMERALD), has(Items.EMERALD))
            .unlockedBy(getHasName(Items.ENDER_PEARL), has(Items.ENDER_PEARL))
            .save(recipeOutput)
        ShapedRecipeBuilder.shaped(RecipeCategory.MISC, ItemStack(DWItems.PORTAL_FRAME, 4))
            .pattern(" B ")
            .pattern("BVB")
            .pattern(" B ")
            .define('B', Items.STONE_BRICKS)
            .define('V', Items.VINE)
            .unlockedBy(getHasName(Items.STONE_BRICKS), has(Items.STONE_BRICKS))
            .unlockedBy(getHasName(Items.VINE), has(Items.VINE))
            .save(recipeOutput)
    }

}