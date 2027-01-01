package ch.rezeptli.app.data.local

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Macht aus einem Bild ein Rezeptfoto: aufrecht, hoechstens [MAX_SIDE] Pixel lang und als JPEG.
 *
 * Telefone fotografieren mit 12 bis 200 Megapixeln. Zu sehen ist davon hoechstens, was auf den Bildschirm
 * passt - der Rest kostete Speicher, machte das Blaettern zaeh und liess Sicherungen entstehen, die zu
 * gross zum Einlesen waren.
 *
 * [legacy] waehlt den Weg fuer Android 8: Den bequemeren ImageDecoder gibt es erst ab Android 9. Im Test
 * laufen beide.
 */
class PhotoShrinker internal constructor(private val legacy: Boolean) {
    @Inject
    constructor() : this(legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.P)

    /**
     * Schreibt das Bild [source] verkleinert nach [target]. Ein JPEG, das schon klein ist, wird
     * unveraendert kopiert. `false`, wenn sich [source] nicht als Bild lesen laesst; eine
     * [IOException] heisst, dass sich [target] nicht schreiben liess.
     */
    fun shrink(source: File, target: File): Boolean {
        if (isSmallJpeg(source)) {
            source.copyTo(target, overwrite = true)
            return true
        }
        val photo = decode(source)?.onWhite() ?: return false
        val isWritten = target.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        photo.recycle()
        if (!isWritten) throw IOException("Foto liess sich nicht schreiben")
        return true
    }

    private fun isSmallJpeg(file: File): Boolean {
        if (file.length() > SMALL_BYTES) return false
        val bounds = boundsOf(file)
        return bounds.outMimeType == "image/jpeg" && max(bounds.outWidth, bounds.outHeight) <= MAX_SIDE
    }

    private fun boundsOf(file: File) =
        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }

    /** Ein Bild kann von irgendwoher kommen und jeden Fehler ausloesen - dann ist es eben keines. */
    private fun decode(file: File): Bitmap? = try {
        if (!legacy && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decodeUpright(file) else decodeLegacy(file)
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** Der ImageDecoder beachtet die Ausrichtung von selbst und laedt nur so viel, wie am Ende uebrig bleibt. */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeUpright(file: File): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val scale = scaleFor(info.size.width, info.size.height)
            decoder.setTargetSize(scaled(info.size.width, scale), scaled(info.size.height, scale))
            // Ein Bild im Grafikspeicher liesse sich danach nicht weiterverarbeiten.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }

    private fun decodeLegacy(file: File): Bitmap? {
        val bounds = boundsOf(file)
        val longest = max(bounds.outWidth, bounds.outHeight)
        // Beim Laden laesst sich nur halbieren - auf das genaue Mass bringt es danach die Matrix.
        var sample = 1
        while (longest / (sample * 2) >= MAX_SIDE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = BitmapFactory.decodeFile(file.path, options) ?: return null

        val scale = scaleFor(raw.width, raw.height)
        val matrix = Matrix().apply {
            setScale(scaled(raw.width, scale) / raw.width.toFloat(), scaled(raw.height, scale) / raw.height.toFloat())
            turnUpright(orientationOf(file))
        }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }

    /** Die Kamera dreht nicht das Bild, sondern schreibt dazu, wie es zu drehen ist. */
    @SuppressLint("ExifInterface") // Das Paket von Android genuegt: gelesen wird nur die Ausrichtung.
    private fun orientationOf(file: File): Int =
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)

    private fun Matrix.turnUpright(orientation: Int) {
        val (turn, isMirrored) = when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0f to true
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f to false
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f to true
            ExifInterface.ORIENTATION_TRANSPOSE -> 90f to true
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f to false
            ExifInterface.ORIENTATION_TRANSVERSE -> 270f to true
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f to false
            else -> 0f to false
        }
        postRotate(turn)
        if (isMirrored) postScale(-1f, 1f)
    }

    /** JPEG kennt keine Durchsicht - ohne diesen Schritt wuerde aus ihr Schwarz. */
    private fun Bitmap.onWhite(): Bitmap {
        if (!hasAlpha()) return this
        val opaque = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(this@onWhite, 0f, 0f, null)
        }
        recycle()
        return opaque
    }

    private fun scaleFor(width: Int, height: Int): Float = minOf(1f, MAX_SIDE / max(width, height).toFloat())

    private fun scaled(side: Int, scale: Float): Int = (side * scale).roundToInt().coerceAtLeast(1)

    companion object {
        /** Breiter ist auch ein grosses Tablet kaum - und dort steht das Foto selten ueber die ganze Breite. */
        const val MAX_SIDE = 2048
        private const val QUALITY = 85

        /** So gross wird ein Foto mit diesen Massen hoechstens. Ein kleineres noch einmal zu packen kostet nur Schaerfe. */
        private const val SMALL_BYTES = 1_500_000L
    }
}
