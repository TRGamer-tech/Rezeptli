package ch.rezeptli.app.navigation

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.rezeptli.app.R
import ch.rezeptli.app.presentation.common.theme.RezeptliTheme
import ch.rezeptli.app.presentation.navigation.Destinations
import ch.rezeptli.app.presentation.navigation.RezeptliBottomBar
import ch.rezeptli.app.presentation.navigation.TabZiel
import ch.rezeptli.app.presentation.navigation.openPlanAfterBuild
import ch.rezeptli.app.presentation.navigation.openRecipesAfterImport
import ch.rezeptli.app.presentation.navigation.openTab
import ch.rezeptli.app.smallscreen.GROESSTE_SCHRIFT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Ein Tipp auf einen Tab fuehrt zu diesem Tab - egal, auf welchem Weg man hergekommen ist.
 *
 * Gemeldet war ein toter Tab "Plan": Nach einem geteilten Rezept oder einem gescheiterten Bau
 * geschah beim Antippen nichts. Geprueft wird mit der echten Navigation und ihren Zielen; nur die
 * Bildschirme sind durch ihren Namen ersetzt.
 */
@RunWith(AndroidJUnit4::class)
class TabNavigationTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var navigation: NavHostController

    private fun zeige(start: String = Destinations.PLAN) {
        composeTestRule.setContent {
            navigation = rememberNavController()
            NavHost(navController = navigation, startDestination = start) {
                ZIELE.forEach { ziel -> composable(ziel) { Text(ziel) } }
            }
        }
    }

    private fun gehe(schritt: NavHostController.() -> Unit) {
        composeTestRule.runOnUiThread { navigation.schritt() }
        composeTestRule.waitForIdle()
    }

    private fun pruefe(ziel: String) = assertEquals(ziel, navigation.currentDestination?.route)

    @Test
    fun nachEinemGescheitertenBauFuehrtDerTabPlanZumPlan() {
        zeige()
        gehe { navigate(Destinations.PLAN_BUILD) }
        // "Nichts passt dazu" - und dann auf "Vorlieben aendern".
        gehe { navigate(Destinations.PREFERENCES) { popUpTo(Destinations.PLAN_BUILD) { inclusive = true } } }

        gehe { openTab(TabZiel.PLAN) }

        pruefe(Destinations.PLAN)
    }

    @Test
    fun nachDemNeubauAusDenVorliebenFuehrtZurueckNichtImKreis() {
        zeige()
        gehe { openTab(TabZiel.VORLIEBEN) }
        gehe { navigate(Destinations.PLAN_BUILD) }

        gehe { openPlanAfterBuild() }

        pruefe(Destinations.PLAN)
        assertNull("Unter dem Plan liegt nichts mehr", navigation.previousBackStackEntry)
    }

    @Test
    fun nachDerEinrichtungFuehrtDerErsteBauZumPlan() {
        zeige(start = Destinations.ONBOARDING)
        gehe { navigate(Destinations.PLAN_BUILD) { popUpTo(Destinations.ONBOARDING) { inclusive = true } } }

        gehe { openPlanAfterBuild() }

        pruefe(Destinations.PLAN)
        assertNull(navigation.previousBackStackEntry)
    }

    @Test
    fun nachEinemGeteiltenRezeptFuehrtDerTabPlanZumPlan() {
        zeige()
        gehe { navigate(Destinations.recipeImport("https://beispiel.ch/roesti")) }
        gehe { openRecipesAfterImport() }
        pruefe(Destinations.RECIPE_LIST)

        gehe { openTab(TabZiel.PLAN) }
        pruefe(Destinations.PLAN)

        // Auch ueber einen Umweg: Der Plan darf sich nicht merken, was einmal ueber ihm lag.
        gehe { openTab(TabZiel.EINKAUF) }
        gehe { openTab(TabZiel.PLAN) }
        pruefe(Destinations.PLAN)
    }

    @Test
    fun nachDemSpeichernLiegtDerImportNichtMehrUnterDerListe() {
        zeige()
        gehe { navigate(Destinations.recipeImport("https://beispiel.ch/roesti")) }
        gehe { openRecipesAfterImport() }

        gehe { popBackStack() }

        pruefe(Destinations.PLAN)
    }

    /** Der erste Start ueber "Teilen": Da liegt noch kein Plan auf dem Stapel, nur die Einrichtung. */
    @Test
    fun auchVorDerEinrichtungLiegtDerImportNichtMehrUnterDerListe() {
        zeige(start = Destinations.ONBOARDING)
        gehe { navigate(Destinations.recipeImport("https://beispiel.ch/roesti")) }
        gehe { openRecipesAfterImport() }
        pruefe(Destinations.RECIPE_LIST)

        gehe { popBackStack() }

        pruefe(Destinations.ONBOARDING)
    }

    @Test
    fun einRezeptAusDemPlanVerdecktDenPlanNichtFuerImmer() {
        zeige()
        gehe { navigate(Destinations.recipeDetail(7L)) }
        // "Zutaten stehen auf der Einkaufsliste - Oeffnen"
        gehe { openTab(TabZiel.EINKAUF) }

        gehe { openTab(TabZiel.PLAN) }

        pruefe(Destinations.PLAN)
    }

    @Test
    fun dieAnderenTabsBekommenZurueckWasInIhnenOffenWar() {
        zeige()
        gehe { openTab(TabZiel.REZEPTE) }
        gehe { navigate(Destinations.recipeDetail(7L)) }
        gehe { openTab(TabZiel.EINKAUF) }
        gehe { openTab(TabZiel.PLAN) }

        gehe { openTab(TabZiel.REZEPTE) }

        pruefe(Destinations.RECIPE_DETAIL)
    }

    /** Mit grosser Schrift stand "Vorlieb" und "Einkau" unter den Symbolen. */
    @Test
    fun auchMitGroessterSchriftIstKeinEtikettAbgeschnitten() {
        composeTestRule.setContent {
            val dichte = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(dichte, GROESSTE_SCHRIFT)) {
                RezeptliTheme(reduceMotion = true) { RezeptliBottomBar(navController = rememberNavController()) }
            }
        }

        val texte = InstrumentationRegistry.getInstrumentation().targetContext
        TabZiel.entries.forEach { ziel ->
            val name = texte.getString(ziel.labelRes)
            val etikett = composeTestRule.onNodeWithText(name, useUnmergedTree = true).getBoundsInRoot()
            val tab = composeTestRule.onNodeWithText(name).getBoundsInRoot()
            assertTrue("$name: $etikett ragt aus $tab", etikett.left >= tab.left && etikett.right <= tab.right)
        }
    }

    /** Die Zahl am Einkaufswagen sieht man - der Screenreader bekam sie nie zu hoeren. */
    @Test
    fun dieZahlAmEinkaufswagenWirdVorgelesen() {
        composeTestRule.setContent {
            RezeptliTheme(reduceMotion = true) {
                RezeptliBottomBar(navController = rememberNavController(), openShoppingItems = 7)
            }
        }

        val einkauf = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.tab_einkauf)
        composeTestRule
            .onNode(hasText(einkauf))
            .assert(hasStateDescription("7 offene Posten auf der Einkaufsliste"))
    }

    private companion object {
        val ZIELE = TabZiel.entries.map { it.route } + listOf(
            Destinations.ONBOARDING,
            Destinations.PLAN_BUILD,
            Destinations.RECIPE_IMPORT,
            Destinations.RECIPE_DETAIL,
        )
    }
}
