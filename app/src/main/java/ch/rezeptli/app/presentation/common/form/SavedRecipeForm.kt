package ch.rezeptli.app.presentation.common.form

import androidx.lifecycle.SavedStateHandle
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.steps.RecipeStep
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Hebt ein offenes Rezeptformular auf, auch wenn Android die App im Hintergrund beendet.
 *
 * Das geschieht schneller, als man denkt: Wer beim Abtippen eines Rezepts in der Kamera oder der
 * Fotogalerie landet, kann danach vor einem leeren Formular stehen.
 *
 * Abgelegt wird Text und kein Objekt. Nach einem Update koennen Klassen anders heissen - ein Objekt aus
 * der alten Fassung liesse die neue beim Oeffnen abstuerzen, Text faellt schlimmstenfalls weg.
 */
class SavedRecipeForm(
    private val handle: SavedStateHandle,
    /** Wer zwei Formulare zugleich aufhebt, braucht zwei Namen. */
    private val key: String = KEY,
) {
    fun store(form: RecipeFormState) {
        val text = encode(form)
        // Android uebergibt allen Zustand in einem Paket von begrenzter Groesse und beendet die App, wenn es
        // zu gross wird. So lang ist kein Rezept - aber vielleicht, was jemand versehentlich einfuegt.
        if (text.length <= MAX_LENGTH) handle[key] = text else clear()
    }

    /** Das aufgehobene Formular - `null`, wenn keines da ist oder es sich nicht lesen laesst. */
    fun restore(): RecipeFormState? = handle.get<String>(key)?.let { text -> runCatching { decode(text) }.getOrNull() }

    fun clear() {
        handle.remove<String>(key)
    }

    companion object {
        private const val KEY = "rezeptformular"
        private const val MAX_LENGTH = 100_000

        /** Die Felder heissen wie im Formular - so faellt im Test auf, wenn eines vergessen geht. */
        internal fun encode(form: RecipeFormState): String = buildJsonObject {
            put("recipeId", form.recipeId)
            put("title", form.title)
            put("instructions", form.instructions)
            put("prepTimeText", form.prepTimeText)
            put("photoUri", form.photoUri)
            put("tags", buildJsonArray { form.tags.forEach { add(it) } })
            put("tagInput", form.tagInput)
            put("ingredients", buildJsonArray { form.ingredients.forEach { add(it.toJson()) } })
            put("nextIngredientKey", form.nextIngredientKey)
            put("createdAt", form.createdAt)
            put("lastCookedAt", form.lastCookedAt)
            put("cookCount", form.cookCount)
            put("sourceUrl", form.sourceUrl)
            put("sourceName", form.sourceName)
            put("servings", form.servings)
            put("kcalPerServing", form.kcalPerServing)
            put("proteinPerServing", form.proteinPerServing)
            put("importedSteps", buildJsonArray { form.importedSteps.forEach { add(it.toJson()) } })
            put("titleError", form.titleError)
            put("prepTimeError", form.prepTimeError)
        }.toString()

        private fun IngredientDraft.toJson() = buildJsonObject {
            put("key", key)
            put("name", name)
            put("amountText", amountText)
            put("unit", unit.name)
            put("note", note)
            put("canonicalName", canonicalName)
            put("needsReview", needsReview)
            put("rawLine", rawLine)
        }

        private fun RecipeStep.toJson() = buildJsonObject {
            put("id", id)
            put("recipeId", recipeId)
            put("position", position)
            put("text", text)
            put("timerMinutes", timerMinutes)
        }

        private fun decode(text: String): RecipeFormState {
            val root = Json.parseToJsonElement(text) as JsonObject
            return RecipeFormState(
                recipeId = root.text("recipeId").toLong(),
                title = root.text("title"),
                instructions = root.text("instructions"),
                prepTimeText = root.text("prepTimeText"),
                photoUri = root.textOrNull("photoUri"),
                tags = (root.getValue("tags") as JsonArray).map { (it as JsonPrimitive).content },
                tagInput = root.text("tagInput"),
                ingredients = root.objects("ingredients").map { it.toDraft() },
                nextIngredientKey = root.text("nextIngredientKey").toLong(),
                createdAt = root.text("createdAt").toLong(),
                lastCookedAt = root.textOrNull("lastCookedAt")?.toLong(),
                cookCount = root.text("cookCount").toInt(),
                sourceUrl = root.textOrNull("sourceUrl"),
                sourceName = root.textOrNull("sourceName"),
                servings = root.textOrNull("servings")?.toInt(),
                kcalPerServing = root.textOrNull("kcalPerServing")?.toInt(),
                proteinPerServing = root.textOrNull("proteinPerServing")?.toDouble(),
                importedSteps = root.objects("importedSteps").map { it.toStep() },
                titleError = root.text("titleError").toBoolean(),
                prepTimeError = root.text("prepTimeError").toBoolean(),
            )
        }

        private fun JsonObject.toDraft() = IngredientDraft(
            key = text("key").toLong(),
            name = text("name"),
            amountText = text("amountText"),
            unit = IngredientUnit.entries.firstOrNull { it.name == text("unit") } ?: IngredientUnit.NONE,
            note = text("note"),
            canonicalName = textOrNull("canonicalName"),
            needsReview = text("needsReview").toBoolean(),
            rawLine = textOrNull("rawLine"),
        )

        private fun JsonObject.toStep() = RecipeStep(
            id = text("id").toLong(),
            recipeId = text("recipeId").toLong(),
            position = text("position").toInt(),
            text = text("text"),
            timerMinutes = textOrNull("timerMinutes")?.toInt(),
        )

        private fun JsonObject.text(name: String): String = (getValue(name) as JsonPrimitive).content

        private fun JsonObject.textOrNull(name: String): String? = get(name).takeUnless { it is JsonNull }.content()

        private fun JsonElement?.content(): String? = (this as? JsonPrimitive)?.content

        private fun JsonObject.objects(name: String): List<JsonObject> =
            (getValue(name) as JsonArray).map { it as JsonObject }
    }
}
