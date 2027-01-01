package ch.rezeptli.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.data.local.PhotoShrinker
import ch.rezeptli.app.data.local.PhotoStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class PhotoStorageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val photos = PhotoStorage(context, PhotoShrinker(), Dispatchers.IO)
    private val folder = File(context.filesDir, "recipe-photos")
    private val picked = File(context.cacheDir, "gewaehlt.jpg")

    @Before
    @After
    fun cleanUp() {
        folder.deleteRecursively()
        picked.delete()
    }

    /** Rauschen laesst sich nicht packen - das Bild ist so gross wie eines aus der Kamera. */
    private fun takePicture(width: Int, height: Int): File {
        val random = Random(1)
        val pixels = IntArray(width * height) { random.nextInt() or (0xFF shl 24) }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        return picked.also { file ->
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
    }

    @Test
    fun einGewaehltesFotoLiegtVerkleinertImOrdnerDerApp() = runTest {
        val uri = photos.savePhoto(Uri.fromFile(takePicture(3000, 2000)))!!

        val stored = folder.listFiles()!!.single()
        assertEquals(Uri.fromFile(stored).toString(), uri)
        assertEquals(stored.length(), photos.sizeOf(uri))
        assertTrue("${stored.length()} statt ${picked.length()} Bytes", stored.length() < picked.length())
        // Daneben bleibt nichts liegen.
        assertTrue(context.cacheDir.listFiles()!!.none { it.name.startsWith("foto") && it.isFile })

        photos.deletePhoto(uri)
        assertEquals(0L, photos.sizeOf(uri))
    }

    @Test
    fun wasKeinBildIstOderZuGrossWirdNichtAbgelegt() {
        val noise = Random(1).nextBytes(5_000)

        assertNull(photos.save(noise.inputStream(), maxBytes = 4_999))
        assertNull(photos.save(ByteArray(0).inputStream(), maxBytes = 4_999))
        assertTrue(folder.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun einFotoVonFrueherGehtVerkleinertInDieSicherung() {
        // So lag es vor dieser Fassung im Ordner: in voller Groesse.
        folder.mkdirs()
        val old = takePicture(3000, 2250).copyTo(File(folder, "alt.jpg"))
        val uri = Uri.fromFile(old).toString()

        assertEquals(old.length(), photos.open(uri, maxBytes = Long.MAX_VALUE)!!.use { it.readBytes().size }.toLong())

        val limit = old.length() - 1
        val small = photos.open(uri, limit)!!.use { it.readBytes() }
        assertTrue("${small.size} von hoechstens $limit Bytes", small.size <= limit)
        assertEquals(2048, BitmapFactory.decodeByteArray(small, 0, small.size).width)
        // Das Original bleibt, wie es ist.
        assertEquals(limit + 1, old.length())

        assertNull(photos.open(uri, maxBytes = 1_000))
        assertNull(photos.open("file:///data/fremd/foto.jpg", maxBytes = Long.MAX_VALUE))
    }

    @Test
    fun einFotoOhneRezeptLaesstSichFesthalten() = runTest {
        val uri = photos.savePhoto(Uri.fromFile(takePicture(200, 100)))!!
        val stored = folder.listFiles()!!.single()
        stored.setLastModified(1_000L)

        assertTrue(photos.keep(uri))
        assertTrue(stored.lastModified() > 1_000L)

        stored.delete()
        assertFalse(photos.keep(uri))
        assertNotNull(folder.listFiles())
    }
}
