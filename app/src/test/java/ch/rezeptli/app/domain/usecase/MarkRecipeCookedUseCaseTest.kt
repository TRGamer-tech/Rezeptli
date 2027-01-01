package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.plan.MealLabel
import ch.rezeptli.app.domain.plan.PlanEntry
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.fake.FakePlanMemory
import ch.rezeptli.app.fake.FakePlanRepository
import ch.rezeptli.app.fake.FakeRecipeRepository
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Ein versehentlicher Vermerk soll spurlos verschwinden - an allen drei Orten, an denen er steht. */
class MarkRecipeCookedUseCaseTest {
    private val stunde = 60L * 60 * 1_000
    private val letztenSonntag = 1_700_000_000_000L
    private val heute = letztenSonntag + 5 * 24 * stunde

    private val sammlung = FakeRecipeRepository(
        listOf(Recipe(id = 1L, title = "Rösti", lastCookedAt = letztenSonntag, cookCount = 3)),
    )
    private val plan = FakePlanRepository(
        listOf(
            PlanEntry(
                day = Weekday.SONNTAG,
                recipeId = 1L,
                title = "Rösti",
                photoUri = null,
                prepTimeMinutes = 30,
                servings = 2,
                cost = 8.0,
                label = MealLabel.ALLTAG,
                cookedAt = letztenSonntag,
            ),
        ),
    )
    private val gedaechtnis = FakePlanMemory()
    private val vermerken = MarkRecipeCookedUseCase(sammlung, plan, gedaechtnis)

    private suspend fun stand() = listOf(
        sammlung.current(1L)?.lastCookedAt,
        sammlung.current(1L)?.cookCount,
        plan.currentPlan().single().cookedAt,
        gedaechtnis.cooked(),
    )

    @Test
    fun `zuruecknehmen stellt den Stand davor wieder her - Rezept, Mahlzeit und Gedaechtnis des Plans`() = runTest {
        gedaechtnis.noteCooked(listOf("rösti"), letztenSonntag)
        val davor = stand()

        val merkzettel = vermerken(1L, heute)
        assertEquals(listOf(heute, 4, heute, mapOf("rösti" to heute)), stand())

        // Frueher blieb nur: "noch nie gekocht" im Plan, und das Datum vom Sonntag war weg.
        vermerken.takeBack(1L, merkzettel)
        assertEquals(davor, stand())
    }

    @Test
    fun `zweimal kurz hintereinander vermerkt ist dieselbe Mahlzeit - auch beim Zuruecknehmen`() = runTest {
        vermerken(1L, heute)
        val merkzettel = vermerken(1L, heute + stunde)

        vermerken.takeBack(1L, merkzettel)

        assertEquals(heute, sammlung.current(1L)?.lastCookedAt)
        assertEquals(4, sammlung.current(1L)?.cookCount)
    }

    @Test
    fun `kam inzwischen ein anderer Vermerk dazu, wird nur der letzte gestrichen`() = runTest {
        val merkzettel = vermerken(1L, heute)
        // Etwa im Kochmodus am naechsten Tag.
        vermerken(1L, heute + 24 * stunde)

        vermerken.takeBack(1L, merkzettel)

        assertEquals(4, sammlung.current(1L)?.cookCount)
        assertNull(sammlung.current(1L)?.lastCookedAt)
    }

    @Test
    fun `ohne Merkzettel faellt der letzte Vermerk weg`() = runTest {
        vermerken.takeBack(1L, before = null)

        assertEquals(listOf(null, 2, null, emptyMap<String, Long>()), stand())
    }
}
