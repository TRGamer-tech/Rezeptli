package ch.rezeptli.app.data.repository

import ch.rezeptli.app.data.web.SampleEntry
import ch.rezeptli.app.data.web.StructuredRecipeExtractor
import ch.rezeptli.app.domain.timer.MonotonicClock
import ch.rezeptli.app.fake.FakePageFetcher
import ch.rezeptli.app.fake.FakePrebuiltIndex
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/** Der Vorrat des Wischstapels haengt an der Stapeldatei: dieselbe Datei, derselbe Vorrat. */
class DeckPoolTest {
    private val index = FakePrebuiltIndex(sample = listOf(karte("zuerst")))

    private val repository = WebRecipeRepositoryImpl(
        searcher = mockk(),
        prebuiltIndex = index,
        fetcher = FakePageFetcher(),
        extractor = StructuredRecipeExtractor(),
        ioDispatcher = Dispatchers.Unconfined,
        scope = CoroutineScope(Dispatchers.Unconfined),
        clock = MonotonicClock { 0L },
    )

    private fun karte(name: String) = SampleEntry(
        url = "https://www.gutekueche.ch/$name-rezept-1",
        title = name,
        imageUrl = null,
        sourceId = "gutekueche",
    )

    @Test
    fun `solange dieselbe Datei gilt, wird der Vorrat nicht neu gebaut`() = runTest {
        assertSame(repository.deckPool(), repository.deckPool())
    }

    @Test
    fun `eine neue Datei ergibt einen neuen Vorrat`() = runTest {
        repository.deckPool()
        index.sample = listOf(karte("danach"))

        val karten = repository.deckPool().entriesBySource.getValue("gutekueche")

        assertEquals(listOf("danach"), karten.map { it.title })
    }
}
