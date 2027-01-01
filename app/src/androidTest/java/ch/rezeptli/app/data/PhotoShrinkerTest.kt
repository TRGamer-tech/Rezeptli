package ch.rezeptli.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.data.local.PhotoShrinker
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Laedt und schreibt echte Bilder - das kann nur Android selbst. Geprueft werden beide Wege, der alte und der neue. */
@RunWith(AndroidJUnit4::class)
class PhotoShrinkerTest {
    private val folder = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "foto-test")
    private val target = File(folder, "klein.jpg")
    private val bothWays = listOf(PhotoShrinker(legacy = false), PhotoShrinker(legacy = true))

    @Before
    fun setUp() {
        folder.mkdirs()
    }

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    /** Ein Bild aus vier Feldern: oben rot und gruen, unten blau und gelb. */
    private fun picture(
        width: Int,
        height: Int,
        format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG,
        orientation: Int? = null,
    ): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val (x, y) = width / 2f to height / 2f

        fun field(color: Int, left: Float, top: Float) =
            canvas.drawRect(left, top, left + x, top + y, Paint().apply { this.color = color })
        field(Color.RED, 0f, 0f)
        field(Color.GREEN, x, 0f)
        field(Color.BLUE, 0f, y)
        field(Color.YELLOW, x, y)
        return File(folder, "bild").also { file ->
            file.outputStream().use { bitmap.compress(format, 95, it) }
            orientation?.let {
                ExifInterface(file.path).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, it.toString())
                    saveAttributes()
                }
            }
        }
    }

    private fun Bitmap.fields(): String {
        fun name(x: Int, y: Int): Char {
            val pixel = getPixel(x, y)
            return mapOf('R' to Color.RED, 'G' to Color.GREEN, 'B' to Color.BLUE, 'Y' to Color.YELLOW)
                .minBy { (_, c) ->
                    abs(Color.red(pixel) - Color.red(c)) + abs(Color.green(pixel) - Color.green(c)) +
                        abs(Color.blue(pixel) - Color.blue(c))
                }.key
        }
        val (x, y) = width / 4 to height / 4
        return "${name(x, y)}${name(3 * x, y)}${name(x, 3 * y)}${name(3 * x, 3 * y)}"
    }

    private fun result(): Bitmap = BitmapFactory.decodeFile(target.path)

    @Test
    fun einGrossesFotoWirdKleinerUndBleibtWasEsZeigt() {
        bothWays.forEach { shrinker ->
            assertTrue(shrinker.shrink(picture(4000, 3000), target))

            val photo = result()
            assertEquals(2048 to 1536, photo.width to photo.height)
            assertEquals("RGBY", photo.fields())
        }
    }

    @Test
    fun einHochformatDerKameraStehtDanachAufrecht() {
        // Was die Kamera dazuschreibt, und wie das Bild damit aussehen muss: oben links, oben rechts, unten links, unten rechts.
        val upright = mapOf(
            ExifInterface.ORIENTATION_NORMAL to "RGBY",
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL to "GRYB",
            ExifInterface.ORIENTATION_ROTATE_180 to "YBGR",
            ExifInterface.ORIENTATION_FLIP_VERTICAL to "BYRG",
            ExifInterface.ORIENTATION_TRANSPOSE to "RBGY",
            ExifInterface.ORIENTATION_ROTATE_90 to "BRYG",
            ExifInterface.ORIENTATION_TRANSVERSE to "YGBR",
            ExifInterface.ORIENTATION_ROTATE_270 to "GYRB",
        )
        bothWays.forEachIndexed { way, shrinker ->
            upright.forEach { (orientation, expected) ->
                assertTrue(shrinker.shrink(picture(2400, 1200, orientation = orientation), target))

                val photo = result()
                val isTurned = orientation >= ExifInterface.ORIENTATION_TRANSPOSE
                val size = if (isTurned) 1024 to 2048 else 2048 to 1024
                assertEquals("Weg $way, Ausrichtung $orientation", size, photo.width to photo.height)
                assertEquals("Weg $way, Ausrichtung $orientation", expected, photo.fields())
            }
        }
    }

    @Test
    fun einKleinesFotoBleibtByteFuerByteWieEsIst() {
        val small = picture(1600, 1200, orientation = ExifInterface.ORIENTATION_ROTATE_90)

        bothWays.forEach { shrinker ->
            assertTrue(shrinker.shrink(small, target))
            assertArrayEquals(small.readBytes(), target.readBytes())
        }
    }

    @Test
    fun durchsichtigeStellenWerdenWeissStattSchwarz() {
        val transparent = File(folder, "durchsichtig.png").also { file ->
            file.outputStream().use {
                Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }

        bothWays.forEach { shrinker ->
            assertTrue(shrinker.shrink(transparent, target))
            val pixel = result().getPixel(150, 100)
            assertTrue("Farbe ${Integer.toHexString(pixel)}", Color.red(pixel) > 240 && Color.blue(pixel) > 240)
        }
    }

    @Test
    fun wasKeinBildIstWirdGemeldetStattDieAppZuBeenden() {
        val letter = File(folder, "brief.jpg").apply { writeText("Liebe Grossmutter") }

        bothWays.forEach { shrinker -> assertFalse(shrinker.shrink(letter, target)) }
    }
}
