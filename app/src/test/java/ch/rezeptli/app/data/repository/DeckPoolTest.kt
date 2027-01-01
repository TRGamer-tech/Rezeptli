package ch.rezeptli.app.data.repository

import ch.rezeptli.app.data.web.PageFetcher
import ch.rezeptli.app.data.web.PrebuiltIndex
import ch.rezeptli.app.data.web.RecipeSource
import ch.rezeptli.app.data.web.SampleEntry
import ch.rezeptli.app.data.web.SitemapEntry
import ch.rezeptli.app.data.web.StructuredRecipeExtractor
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/** Der Vorrat des Wischstapels haengt an der Stapeldatei: dieselbe Datei, derselbe Vorrat. */
class DeckPoolTest {
    private var datei = listOf(karte("zuerst"))

    private val repository = WebRecipeRepositoryImpl(
        searcher = mockk(),
        prebuiltIndex = object : PrebuiltIndex {
            override suspend fun deckSample(): List<SampleEntry> = datei

            override suspend fun entriesFor(sourceId: String): List<SitemapEntry>? = null
        },
        fetcher = object : PageFetcher {
            override suspend fun fetch(url: String, source: RecipeSource?): String = error("nicht gefragt")
        },
        extractor = StructuredRecipeExtractor(),
        ioDispatcher = Dispatchers.Unconfined,
    )

    private fun karte(name: String) =
        SampleEntry(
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
        datei = listOf(karte("danach"))

        assertEquals(
            listOf("danach"),
            repository
                .deckPool()
                .entriesBySource
                .getValue("gutekueche")
                .map { it.title },
        )
    }
}
