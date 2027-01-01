package ch.rezeptli.app.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeSummary
import ch.rezeptli.app.domain.steps.RecipeStep
import ch.rezeptli.app.domain.timer.TimerState
import ch.rezeptli.app.presentation.common.components.EmptyState
import ch.rezeptli.app.presentation.common.theme.LocalMotion
import ch.rezeptli.app.presentation.common.theme.MotionScheme
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.cooking.CookingScreen
import ch.rezeptli.app.presentation.cooking.CookingUiState
import ch.rezeptli.app.presentation.cooking.TimerActions
import ch.rezeptli.app.presentation.multiplayer.MultiplayerActions
import ch.rezeptli.app.presentation.multiplayer.MultiplayerScreen
import ch.rezeptli.app.presentation.multiplayer.MultiplayerStep
import ch.rezeptli.app.presentation.multiplayer.MultiplayerUiState
import ch.rezeptli.app.presentation.plan.WelcomePage
import ch.rezeptli.app.presentation.swipe.SwipeCardStack
import ch.rezeptli.app.presentation.websearch.WebSearchScreen
import ch.rezeptli.app.presentation.websearch.WebSearchUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Was sich bewegt, wird neu gezeichnet - nicht neu zusammengesetzt.
 *
 * Gezaehlt wird, bei wie vielen von sechzig Bildern die App ihren Aufbau aendern musste. Frueher war
 * es fast jedes: beim Ziehen einer Wischkarte, aber auch, solange auf einer leeren Seite nur das
 * Symbol schwebte oder in der Lobby der Code atmete - dort minutenlang, auf beiden Telefonen.
 */
@RunWith(AndroidJUnit4::class)
class RecompositionTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    /** Mit Bewegung, auch auf einem Testgeraet, das Animationen abgeschaltet hat - und nach unserer Uhr. */
    private fun zeige(inhalt: @Composable () -> Unit) {
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            RezeptliTheme {
                CompositionLocalProvider(LocalMotion provides MotionScheme.Full) { inhalt() }
            }
        }
        composeTestRule.mainClock.advanceTimeBy(BIS_ALLES_STEHT)
    }

    private fun aufbauten(): Long = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    /** Laesst sechzig Bilder vergehen und prueft, dass der Aufbau dabei hoechstens [erlaubt]-mal anders wurde. */
    private fun pruefeSechzigBilder(was: String, erlaubt: Int = 0, jeBild: () -> Unit = {}) {
        val vorher = aufbauten()
        repeat(BILDER) {
            jeBild()
            composeTestRule.mainClock.advanceTimeByFrame()
        }
        val neu = aufbauten() - vorher
        println("Neu zusammengesetzt bei $neu von $BILDER Bildern: $was")
        assertTrue("$was: bei $neu von $BILDER Bildern neu zusammengesetzt", neu <= erlaubt)
    }

    @Test
    fun beimZiehenEinerWischkarte() {
        zeige {
            SwipeCardStack(
                cards = listOf(RecipeSummary(id = 1L, title = "Rösti"), RecipeSummary(id = 2L, title = "Risotto")),
                onSwiped = { _, _ -> },
                onInfo = {},
            )
        }
        val karte = composeTestRule.onNodeWithContentDescription("Rezept Rösti", substring = true)
        karte.performTouchInput {
            down(center)
            moveBy(Offset(viewConfiguration.touchSlop + 1f, 0f))
        }

        // Einmal darf es sein: wenn der Stempel dazukommt und das Info-Zeichen geht.
        pruefeSechzigBilder("Ziehen", erlaubt = 1) { karte.performTouchInput { moveBy(Offset(2f, 0f)) } }
    }

    @Test
    fun aufEinerLeerenSeite() {
        zeige { EmptyState(icon = Icons.Filled.Search, title = "Nichts gefunden", message = "Ein anderes Wort?") }

        pruefeSechzigBilder("leere Seite")
    }

    @Test
    fun inDerLobbyBeimWarten() {
        zeige {
            MultiplayerScreen(
                uiState = MultiplayerUiState(step = MultiplayerStep.LOBBY, isHost = true, code = "ABC123"),
                actions = MultiplayerActions(),
            )
        }

        pruefeSechzigBilder("Lobby")
    }

    @Test
    fun waehrendDieUhrKlingelt() {
        zeige {
            CookingScreen(
                uiState = CookingUiState(
                    recipe = Recipe(
                        id = 1L,
                        title = "Rösti",
                        steps = listOf(RecipeStep(text = "Ziehen lassen.", timerMinutes = 5)),
                    ),
                    isLoading = false,
                    timer = TimerState(
                        recipeId = 1L,
                        stepPosition = 0,
                        title = "Rösti",
                        totalSeconds = 300,
                        remainingSeconds = 0,
                    ),
                ),
                onClose = {},
                onNextStep = {},
                onPreviousStep = {},
                timerActions = TimerActions(),
                onFinish = {},
            )
        }

        pruefeSechzigBilder("klingelnde Uhr")
    }

    @Test
    fun waehrendImWebGesuchtWird() {
        zeige {
            WebSearchScreen(
                uiState = WebSearchUiState(query = "Kürbis", hasSearched = true, isSearching = true, totalSources = 3),
                onBack = {},
                onQueryChange = {},
                onToggleSource = {},
                onSearch = {},
                onResultClick = {},
            )
        }

        pruefeSechzigBilder("Platzhalter der Suche")
    }

    @Test
    fun beiDerBegruessung() {
        zeige { WelcomePage() }

        pruefeSechzigBilder("Begruessung")
    }

    private companion object {
        const val BILDER = 60
        const val BIS_ALLES_STEHT = 3_000L
    }
}
