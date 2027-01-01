package ch.rezeptli.app.domain.usecase

import ch.rezeptli.app.domain.archive.StoredPhoto
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.repository.RecipeRepository
import ch.rezeptli.app.fake.FakePhotoFiles
import ch.rezeptli.app.fake.FakeRecipeRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/** Was hier geloescht wird, kommt nicht zurueck - darum geht es in den meisten Faellen darum, was bleibt. */
@OptIn(ExperimentalCoroutinesApi::class)
class TidyPhotosUseCaseTest {
    private val stunde = 60L * 60 * 1_000
    private val jetzt = 1_700_000_000_000L
    private val ordner = "file:///data/user/0/ch.rezeptli.app/files/recipe-photos"

    private val verwaist = StoredPhoto("$ordner/verwaist.jpg", storedAt = jetzt - 25 * stunde)

    private fun verwaiste(vararg fotos: StoredPhoto, rezepte: List<String?>) =
        OrphanedPhotos.among(fotos.toList(), rezepte, jetzt).map { it.uri.substringAfterLast('/') }

    @Test
    fun `weg kommt nur, worauf kein Rezept zeigt`() {
        val rezepte = listOf("$ordner/gratin.jpg", null, "https://beispiel.ch/roesti.jpg")

        assertEquals(
            listOf("verwaist.jpg"),
            verwaiste(StoredPhoto("$ordner/gratin.jpg", storedAt = 1L), verwaist, rezepte = rezepte),
        )
    }

    @Test
    fun `ein Foto von heute bleibt - es kann noch in einem offenen Formular stehen`() {
        val frisch = verwaist.copy(storedAt = jetzt - 23 * stunde)
        val ausDerZukunft = verwaist.copy(storedAt = jetzt + stunde)
        val ohneDatum = verwaist.copy(storedAt = 0L)

        assertEquals(emptyList<String>(), verwaiste(frisch, ausDerZukunft, ohneDatum, rezepte = listOf(null)))
    }

    @Test
    fun `verglichen wird der Dateiname, nicht der Weg dorthin`() {
        // Nach einem Umzug kann derselbe Ordner anders heissen als in der Datenbank.
        val frueher = "file:///data/data/ch.rezeptli.app/files/recipe-photos/verwaist.jpg"

        assertEquals(emptyList<String>(), verwaiste(verwaist, rezepte = listOf(frueher)))
    }

    @Test
    fun `gibt es gar kein Rezept, bleiben alle Fotos`() {
        // Eine leere Datenbank neben vollen Fotos ist eher ein Schaden als ein Grund zum Aufraeumen.
        assertEquals(emptyList<String>(), verwaiste(verwaist, rezepte = emptyList()))
    }

    private val fotos = FakePhotoFiles(mapOf("$ordner/gratin.jpg" to ByteArray(1), verwaist.uri to ByteArray(1)))
    private val sammlung = FakeRecipeRepository(
        // Auch ein Rezept, das nur im Wochenplan steht, braucht sein Foto.
        listOf(Recipe(id = 1L, title = "Gratin", photoUri = "$ordner/gratin.jpg", inCollection = false)),
    )

    private fun aufraeumen(repository: RecipeRepository = sammlung) =
        TidyPhotosUseCase(repository, fotos, UnconfinedTestDispatcher())

    @Test
    fun `aufgeraeumt wird hoechstens einmal am Tag`() = runTest {
        assertEquals(1, aufraeumen()(jetzt))
        assertEquals(setOf("$ordner/gratin.jpg"), fotos.files.keys)

        fotos.files[verwaist.uri] = ByteArray(1)
        assertEquals(0, aufraeumen()(jetzt + 23 * stunde))
        assertEquals(1, aufraeumen()(jetzt + 24 * stunde))
    }

    @Test
    fun `laesst sich die Sammlung nicht lesen, wird nichts geloescht - und spaeter noch einmal versucht`() = runTest {
        val kaputt = object : RecipeRepository by sammlung {
            override suspend fun photoUris(): List<String?> = throw IOException("Datenbank nicht lesbar")
        }

        assertTrue(runCatching { aufraeumen(kaputt)(jetzt) }.isFailure)

        assertEquals(2, fotos.files.size)
        assertEquals(1, aufraeumen()(jetzt + stunde))
    }
}
