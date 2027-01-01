package ch.rezeptli.app.data.web

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class WebIndexCacheTest {
    @TempDir
    lateinit var ordner: File

    private val cache by lazy {
        WebIndexCache(mockk<Context> { every { cacheDir } returns ordner }, Dispatchers.Unconfined)
    }
    private val datei get() = File(ordner, "web-index/swissmilk.tsv")

    private val roesti = SitemapEntry("https://www.swissmilk.ch/roesti", "Rösti", "https://www.swissmilk.ch/roesti.jpg")
    private val waehe = SitemapEntry("https://www.swissmilk.ch/waehe", "Wähe")

    private fun altern(tage: Long) =
        datei.setLastModified(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(tage) - 60_000)

    @Test
    fun `gibt zurueck, was es bekommen hat - mit und ohne Bild`() = runTest {
        cache.write("swissmilk", listOf(roesti, waehe))

        assertEquals(listOf(roesti, waehe), cache.read("swissmilk"))
        assertEquals(listOf("swissmilk.tsv"), ordner.resolve("web-index").list()?.toList())
    }

    @Test
    fun `ist der Speicher voll, bleibt das bisherige Verzeichnis`() = runTest {
        cache.write("swissmilk", listOf(roesti))
        val reisstAb = object : AbstractList<SitemapEntry>() {
            override val size = 2

            override fun get(index: Int): SitemapEntry = if (index == 0) waehe else throw IOException("Kein Platz mehr")
        }

        cache.write("swissmilk", reisstAb)

        assertEquals(listOf(roesti), cache.read("swissmilk"), "Ein halbes Verzeichnis waere eine Woche lang das ganze")
    }

    @Test
    fun `eine leere Datei ist kein Verzeichnis`() = runTest {
        cache.write("swissmilk", listOf(roesti))
        datei.writeText("")

        assertNull(cache.read("swissmilk"))
    }

    @Test
    fun `nach einer Woche ist es abgelaufen, taugt aber noch als Notbehelf`() = runTest {
        cache.write("swissmilk", listOf(roesti))
        altern(tage = 7)

        assertNull(cache.read("swissmilk"))
        assertEquals(listOf(roesti), cache.readExpired("swissmilk"))
        assertEquals(listOf(roesti), cache.read("swissmilk"), "Und zwar fuer die naechste Stunde")
    }

    @Test
    fun `nach einem Monat taugt es auch dafuer nicht mehr`() = runTest {
        cache.write("swissmilk", listOf(roesti))
        altern(tage = 30)

        assertNull(cache.readExpired("swissmilk"))
    }
}
