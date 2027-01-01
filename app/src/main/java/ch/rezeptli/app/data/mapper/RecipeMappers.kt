package ch.rezeptli.app.data.mapper

import ch.rezeptli.app.data.local.entity.IngredientEntity
import ch.rezeptli.app.data.local.entity.RecipeEntity
import ch.rezeptli.app.data.local.entity.RecipeStepEntity
import ch.rezeptli.app.data.local.entity.RecipeSummaryProjection
import ch.rezeptli.app.data.local.entity.RecipeWithDetails
import ch.rezeptli.app.data.local.entity.ShoppingItemEntity
import ch.rezeptli.app.data.local.entity.SwipeResultEntity
import ch.rezeptli.app.data.local.entity.SwipeSessionEntity
import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.domain.model.ShoppingItem
import ch.rezeptli.app.domain.model.SwipeDecision
import ch.rezeptli.app.domain.model.SwipeSession
import ch.rezeptli.app.domain.steps.RecipeStep

/**
 * Trennzeichen der zusammengefassten Tag-Spalte aus [RecipeSummaryProjection] - in den Abfragen steht es als
 * `char(31)`. Ein Steuerzeichen, weil es niemand eintippt: Mit "|" wurden aus "Znacht|schnell" zwei Tags.
 */
internal const val TAG_SEPARATOR = "\u001F"

fun RecipeWithDetails.toDomain(): Recipe = Recipe(
    id = recipe.id,
    title = recipe.title,
    instructions = recipe.instructions,
    steps = steps.sortedBy { it.position }.map { it.toDomain() },
    ingredients = ingredients.sortedBy { it.position }.map { it.toDomain() },
    tags = tags.map { it.tag }.sorted(),
    prepTimeMinutes = recipe.prepTimeMinutes,
    servings = recipe.servings,
    kcalPerServing = recipe.kcalPerServing,
    proteinPerServing = recipe.proteinPerServing,
    photoUri = recipe.photoUri,
    createdAt = recipe.createdAt,
    updatedAt = recipe.updatedAt,
    lastCookedAt = recipe.lastCookedAt,
    cookCount = recipe.cookCount,
    sourceUrl = recipe.sourceUrl,
    sourceName = recipe.sourceName,
    inCollection = recipe.inCollection,
)

fun RecipeStepEntity.toDomain(): RecipeStep = RecipeStep(
    id = id,
    recipeId = recipeId,
    position = position,
    text = text,
    timerMinutes = timerMinutes,
)

fun RecipeStep.toEntity(recipeId: Long, position: Int): RecipeStepEntity = RecipeStepEntity(
    id = id,
    recipeId = recipeId,
    position = position,
    text = text.trim(),
    timerMinutes = timerMinutes,
)

fun IngredientEntity.toDomain(): Ingredient = Ingredient(
    id = id,
    recipeId = recipeId,
    name = name,
    amount = amount,
    unit = unit,
    note = note,
    canonicalName = canonicalName,
    position = position,
)

fun Ingredient.toEntity(recipeId: Long, position: Int): IngredientEntity = IngredientEntity(
    id = id,
    recipeId = recipeId,
    name = name.trim(),
    amount = amount,
    unit = unit,
    note = note?.trim()?.takeIf { it.isNotEmpty() },
    canonicalName = canonicalName?.trim()?.takeIf { it.isNotEmpty() },
    position = position,
)

fun Recipe.toEntity(now: Long): RecipeEntity = RecipeEntity(
    id = id,
    title = title.trim(),
    instructions = instructions.trim(),
    prepTimeMinutes = prepTimeMinutes,
    servings = servings,
    kcalPerServing = kcalPerServing,
    proteinPerServing = proteinPerServing,
    photoUri = photoUri,
    createdAt = if (createdAt == 0L) now else createdAt,
    updatedAt = now,
    lastCookedAt = lastCookedAt,
    cookCount = cookCount,
    sourceUrl = sourceUrl,
    sourceName = sourceName,
    inCollection = inCollection,
)

fun RecipeSummaryProjection.toDomain(): RecipeSummary = RecipeSummary(
    id = id,
    title = title,
    photoUri = photoUri,
    prepTimeMinutes = prepTimeMinutes,
    tags = tags
        ?.split(TAG_SEPARATOR)
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.sorted()
        .orEmpty(),
    lastCookedAt = lastCookedAt,
    cookCount = cookCount,
)

fun SwipeSessionEntity.toDomain(): SwipeSession = SwipeSession(
    id = id,
    startedAt = startedAt,
    finishedAt = finishedAt,
    mode = mode,
)

fun SwipeResultEntity.toDomain(): SwipeDecision = SwipeDecision(
    sessionId = sessionId,
    recipeId = recipeId,
    liked = liked,
    decidedAt = decidedAt,
    participantId = participantId,
)

fun SwipeDecision.toEntity(): SwipeResultEntity = SwipeResultEntity(
    sessionId = sessionId,
    participantId = participantId,
    recipeId = recipeId,
    liked = liked,
    decidedAt = decidedAt,
)

fun ShoppingItemEntity.toDomain(): ShoppingItem = ShoppingItem(
    id = id,
    name = name,
    matchKey = matchKey,
    amount = amount,
    unit = unit,
    category = category,
    isChecked = isChecked,
    isManual = isManual,
    sourceNote = sourceNote,
    addedAt = addedAt,
    packText = packText,
    price = price,
    fromPlan = fromPlan,
    isRemoved = isRemoved,
)

fun ShoppingItem.toEntity(): ShoppingItemEntity = ShoppingItemEntity(
    id = id,
    name = name.trim(),
    matchKey = matchKey,
    amount = amount,
    unit = unit,
    category = category,
    isChecked = isChecked,
    isManual = isManual,
    sourceNote = sourceNote,
    addedAt = addedAt,
    packText = packText,
    price = price,
    fromPlan = fromPlan,
    isRemoved = isRemoved,
)
