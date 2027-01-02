package ch.rezeptli.app.presentation.websearch

import ch.rezeptli.app.domain.model.WebSearchResult
import ch.rezeptli.app.domain.profile.Country
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.ranking.SourceRankingService
import ch.rezeptli.app.domain.usecase.SearchWebRecipesUseCase
import ch.rezeptli.app.fake.FakeUserProfileRepository
import ch.rezeptli.app.fake.FakeWebRecipeRepository
import ch.rezeptli.app.util.MainDispatcherExtension
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalCoroutinesApi::class)
class WebSearchViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val treffer = listOf(
        result("Risotto", "https://a.ch/1", "cookaround", Country.ITALIEN),
        result("Risotto Milanese", "https://b.ch/2", "swissmilk", Country.SCHWEIZ),
        result("Risottoreis", "https://c.ch/3", "einfachkochen", Country.DEUTSCHLAND),
        result("Risotto Verde", "https://d.ch/4", "ichkoche", Country.OESTERREICH),
    )

    private val webRepository = FakeWebRecipeRepository(results = treffer)
    private val profileRepository = FakeUserProfileRepository(UserProfile(country = Country.SCHWEIZ))

    private fun createViewModel() = WebSearchViewModel(
        SearchWebRecipesUseCase(webRepository, profileRepository, SourceRankingService()),
    )

    private fun result(title: String, url: String, sourceId: String, country: Country) = WebSearchResult(
        title = title,
        url = url,
        sourceId = sourceId,
        sourceName = sourceId,
        country = country,
    )

    @Test
    fun `waermt die voreingestellten Quellen beim Oeffnen vor`() = runTest {
        createViewModel()
        advanceUntilIdle()

        assertEquals(
            WebSearchUiState.DEFAULT_SOURCES,
            webRepository.warmedUpSources,
            "Die Verzeichnisse muessen geladen werden, bevor jemand sucht",
        )
    }

    @Test
    fun `zeigt Zwischenstaende an, statt auf die letzte Quelle zu warten`() = runTest {
        val viewModel = createViewModel()
        viewModel.onQueryChange("Risotto")

        viewModel.onSearch()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isSearching)
        assertEquals(treffer.size, state.results.size)
        assertEquals(state.totalSources, state.finishedSources)
    }

    @Test
    fun `sortiert die Treffer nach dem Wohnland`() = runTest {
        val viewModel = createViewModel()
        viewModel.onQueryChange("Risotto")

        viewModel.onSearch()
        advanceUntilIdle()

        assertEquals(
            "swissmilk",
            viewModel.uiState.value.results
                .first()
                .sourceId,
        )
    }

    @Test
    fun `meldet erst nach der letzten Quelle, dass nichts gefunden wurde`() = runTest {
        val leer = FakeWebRecipeRepository(results = emptyList())
        val viewModel = WebSearchViewModel(
            SearchWebRecipesUseCase(leer, profileRepository, SourceRankingService()),
        )
        viewModel.onQueryChange("Gibtsnicht")

        viewModel.onSearch()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isEmptyResult)
    }

    @Test
    fun `sucht nicht ohne Suchbegriff`() = runTest {
        val viewModel = createViewModel()

        viewModel.onSearch()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.hasSearched)
    }

    @Test
    fun `waehrend einer neuen Suche stehen keine alten Treffer mehr da`() = runTest {
        val viewModel = createViewModel()
        viewModel.onQueryChange("Risotto")
        viewModel.onSearch()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.hasResults())

        // Die zweite Suche wird angehalten, solange das Tor zu ist.
        val tor = CompletableDeferred<Unit>()
        webRepository.gate = tor
        viewModel.onQueryChange("Anderes")
        viewModel.onSearch()
        advanceUntilIdle()

        val waehrendDerSuche = viewModel.uiState.value
        assertTrue(waehrendDerSuche.isSearching)
        assertFalse(
            waehrendDerSuche.hasResults(),
            "Treffer der vorigen Suche duerfen nicht stehen bleiben",
        )
        // Solange gesucht wird, ist "nichts gefunden" noch keine Aussage.
        assertFalse(waehrendDerSuche.isEmptyResult)

        tor.complete(Unit)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.hasResults())
    }

    @Test
    fun `sucht gleich weiter, wenn eine Quelle dazukommt`() = runTest {
        val viewModel = createViewModel()
        viewModel.onQueryChange("Risotto")
        warten()

        viewModel.onToggleSource("ichkoche")
        warten()

        assertEquals(WebSearchUiState.DEFAULT_SOURCES + "ichkoche", webRepository.lastSourceIds)
        assertTrue(viewModel.uiState.value.hasResults())
    }

    @Test
    fun `ohne Quelle gibt es nichts zu suchen - und auch keine alten Treffer`() = runTest {
        val viewModel = createViewModel()
        viewModel.onQueryChange("Risotto")
        warten()

        WebSearchUiState.DEFAULT_SOURCES.forEach(viewModel::onToggleSource)
        warten()

        assertFalse(viewModel.uiState.value.hasResults())
        assertFalse(viewModel.uiState.value.hasSearched)
    }

    @Test
    fun `sagt, wenn es am Netz liegt und nicht am Stichwort`() = runTest {
        val ohneNetz = FakeWebRecipeRepository(results = emptyList())
        val viewModel = WebSearchViewModel(
            SearchWebRecipesUseCase(ohneNetz, profileRepository, SourceRankingService()),
        )

        ohneNetz.unreachableSources = 2
        viewModel.onQueryChange("Risotto")
        warten()
        assertTrue(viewModel.uiState.value.isUnreachable)

        ohneNetz.unreachableSources = 1
        viewModel.onSearch()
        warten()
        assertFalse(viewModel.uiState.value.isUnreachable)
        assertTrue(viewModel.uiState.value.isPartlyUnreachable)
    }

    @Test
    fun `sagt auch bei Treffern, wenn eine Quelle nicht geantwortet hat`() = runTest {
        val web = FakeWebRecipeRepository(results = treffer)
        val viewModel = WebSearchViewModel(SearchWebRecipesUseCase(web, profileRepository, SourceRankingService()))
        viewModel.onQueryChange("Risotto")
        warten()
        assertFalse(viewModel.uiState.value.isIncomplete)

        web.unreachableSources = 1
        viewModel.onSearch()
        warten()
        assertTrue(viewModel.uiState.value.hasResults() && viewModel.uiState.value.isIncomplete)
    }

    /** Laesst die Tipp-Pause verstreichen - sie laeuft auf der Uhr des Main-Dispatchers. */
    private fun warten() = mainDispatcher.testDispatcher.scheduler.advanceUntilIdle()

    private fun WebSearchUiState.hasResults(): Boolean = results.isNotEmpty()
}
