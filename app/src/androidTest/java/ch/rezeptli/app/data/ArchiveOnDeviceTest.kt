package ch.rezeptli.app.data

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.domain.archive.PhotoFiles
import ch.rezeptli.app.domain.archive.RecipeArchiveReader
import ch.rezeptli.app.domain.archive.RecipeArchiveWriter
import ch.rezeptli.app.domain.archive.StoredPhoto
import ch.rezeptli.app.domain.model.Recipe
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Die Sicherung auf einem echten Android.
 *
 * Jede Version bringt ihren eigenen Packer mit, und der von Android 11 und 12 hat einen Fehler, den es auf dem
 * Rechner nicht gibt: Er verschluckte den Anfang der Rezepte, und der Export meldete trotzdem Erfolg.
 */
@RunWith(AndroidJUnit4::class)
class ArchiveOnDeviceTest {
    private class Fotos(val files: MutableMap<String, ByteArray> = mutableMapOf()) : PhotoFiles {
        override fun sizeOf(photoUri: String): Long = files[photoUri]?.size?.toLong() ?: 0L

        override fun open(photoUri: String, maxBytes: Long): InputStream? =
            files[photoUri]?.let(::ByteArrayInputStream)

        override fun save(input: InputStream, maxBytes: Long): String =
            "file:///neu/${files.size + 1}.jpg".also { files[it] = input.readBytes() }

        override fun delete(photoUri: String) {
            files.remove(photoUri)
        }

        override fun all(): List<StoredPhoto> = files.keys.map { StoredPhoto(it, 1L) }

        override var tidiedAt: Long = 0L
    }

    private fun foto(seite: Int): ByteArray {
        val farben = IntArray(seite * seite) { -0x1000000 or (it * 2_654_435) }
        val out = ByteArrayOutputStream()
        Bitmap
            .createBitmap(farben, seite, seite, Bitmap.Config.ARGB_8888)
            .compress(Bitmap.CompressFormat.JPEG, 90, out)
        return out.toByteArray()
    }

    private fun sammlung(anzahl: Int, mitFoto: Int): Pair<List<Recipe>, Fotos> {
        val fotos = Fotos()
        val rezepte = (1..anzahl).map { nummer ->
            val adresse = "file:///fotos/$nummer.jpg".takeIf { nummer <= mitFoto }
            adresse?.let { fotos.files[it] = foto(seite = 40 * nummer) }
            Recipe(
                id = nummer.toLong(),
                title = "Rösti Nummer $nummer",
                instructions = "Kartoffeln raffeln, würzen und $nummer Minuten braten. ".repeat(nummer),
                photoUri = adresse,
            )
        }
        return rezepte to fotos
    }

    private fun hinUndZurueck(anzahl: Int, mitFoto: Int) {
        val (rezepte, fotos) = sammlung(anzahl, mitFoto)
        val datei = ByteArrayOutputStream()
        RecipeArchiveWriter().write(datei, rezepte, exportedAt = 1L, photos = fotos)

        val ziel = Fotos()
        val zurueck = RecipeArchiveReader().read(ByteArrayInputStream(datei.toByteArray()), ziel).recipes

        assertEquals(rezepte.map { it.title }, zurueck.map { it.title })
        assertEquals(rezepte.map { it.instructions }, zurueck.map { it.instructions })
        rezepte.zip(zurueck).take(mitFoto).forEach { (vorher, nachher) ->
            assertArrayEquals(fotos.files[vorher.photoUri], ziel.files[nachher.photoUri])
        }
    }

    @Test
    fun mitEigenenFotosKommtAllesWiederHeraus() {
        hinUndZurueck(anzahl = 1, mitFoto = 1)
        hinUndZurueck(anzahl = 30, mitFoto = 4)
    }

    @Test
    fun ohneFotosAuch() = hinUndZurueck(anzahl = 30, mitFoto = 0)
}
