package ch.rezeptli.app.data.local

import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.steps.RecipeStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Der Vorrat des Plans auf der Platte: schnell wieder da, und nie ein Grund fuer einen Fehler. */
class PlanStockFileTest {
    @TempDir
    lateinit var ordner: File

    private val tag = 24L * 60 * 60 * 1_000
    private var jetzt = System.currentTimeMillis()

    private val vorrat by lazy { PlanStockFile({ ordner }, Dispatchers.Unconfined) { jetzt } }

    private fun rezept(nummer: Int) = Recipe(
        title = "Kürbisrisotto $nummer",
        instructions = "Zwiebel andünsten.\n\nReis dazugeben und 20 Minuten köcheln.",
        steps = listOf(
            RecipeStep(position = 0, text = "Zwiebel andünsten."),
            RecipeStep(position = 1, text = "Reis dazugeben und 20 Minuten köcheln.", timerMinutes = 20),
        ),
        ingredients = listOf(
            Ingredient(name = "Risottoreis", amount = 300.0, unit = IngredientUnit.GRAMM, position = 0),
            Ingredient(name = "Rüebli", amount = 2.0, canonicalName = "Karotte", note = "geraffelt", position = 1),
            Ingredient(name = "Salz", position = 2),
        ),
        tags = listOf("Herbst", "Swissmilk"),
        prepTimeMinutes = 40,
        servings = 4,
        kcalPerServing = 512,
        proteinPerServing = 12.5,
        photoUri = "https://a.example/$nummer.jpg",
        sourceUrl = "https://a.example/rezept-$nummer",
        sourceName = "Swissmilk",
    )

    @Test
    fun `was geschrieben wurde, kommt nach einem Neustart genauso zurueck`() = runTest {
        val rezepte = (1..3).map(::rezept)
        vorrat.write(rezepte)

        val neuGestartet = PlanStockFile({ ordner }, Dispatchers.Unconfined) { jetzt }

        assertEquals(rezepte, neuGestartet.read())
        assertEquals(1, ordner.listFiles()!!.size, "Daneben bleibt nichts liegen")
    }

    @Test
    fun `nach einer Woche wird wieder nachgesehen`() = runTest {
        vorrat.write(listOf(rezept(1)))

        jetzt += 6 * tag
        assertEquals(1, vorrat.read().size)
        jetzt += 2 * tag
        assertEquals(emptyList<Recipe>(), vorrat.read())
    }

    @Test
    fun `ohne Datei, mit Unsinn darin oder ohne Ordner ist der Vorrat leer - und schreiben geht einfach nicht`() =
        runTest {
            assertEquals(emptyList<Recipe>(), vorrat.read())

            vorrat.write(listOf(rezept(1)))
            val datei = ordner.listFiles()!!.single()
            datei.writeText(datei.readText().take(200))
            assertEquals(emptyList<Recipe>(), vorrat.read(), "Eine abgeschnittene Datei")

            val nirgends = PlanStockFile({ File(ordner, "gibt/es/nicht") }, Dispatchers.Unconfined) { jetzt }
            nirgends.write(listOf(rezept(1)))
            assertEquals(emptyList<Recipe>(), nirgends.read())
        }
}
