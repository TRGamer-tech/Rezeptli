package ch.rezeptli.app.presentation.common.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Ein Text, der auch mit sehr grosser Schrift nicht mitten im Wort umbricht: Ist das laengste Wort
 * breiter als der Platz, wird er gerade so viel kleiner.
 *
 * Sonst stand "Vegetarisc" in der einen Zeile einer Kachel und "h" in der naechsten. Gerechnet wird
 * erst ab [LARGE_FONT] - vorher hat jedes Wort Platz, und Listen sollen dafuer nichts bezahlen.
 */
@Composable
fun WholeWordText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val isLarge = LocalDensity.current.fontScale >= LARGE_FONT
    Text(
        text = text,
        style = style,
        color = color,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
        modifier = if (isLarge) modifier.shrinkToFit(widestOf(text.split(WORD_END), style)) else modifier,
    )
}

/** So breit ist das laengste der [words], in der Schriftgroesse, die die Person eingestellt hat. */
@Composable
internal fun widestOf(words: List<String>, style: TextStyle): Int {
    val measurer = rememberTextMeasurer()
    return remember(words, style, measurer) {
        words.maxOf { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }
    }
}

/**
 * Verkleinert einen Text, bis ein Wort von der Breite [widest] in seinen Platz passt - aber hoechstens auf
 * die Haelfte: Eine Adresse als Titel soll lesbar bleiben, auch wenn sie dafuer umbricht.
 *
 * [share] ist der Anteil des Platzes, den das Wort hoechstens bekommt.
 */
internal fun Modifier.shrinkToFit(widest: Int, share: Float = 1f): Modifier = layout { measurable, constraints ->
    val room = if (constraints.hasBoundedWidth) constraints.maxWidth * share else Float.POSITIVE_INFINITY
    val scale = if (widest <= room) 1f else (room / widest).coerceAtLeast(MIN_SCALE)
    if (scale == 1f) {
        val normal = measurable.measure(constraints)
        layout(normal.width, normal.height) { normal.place(0, 0) }
    } else {
        // Gemessen wird in dem Platz, den der Text in seiner eigenen Groesse braeuchte, und dann verkleinert.
        fun enlarged(size: Int) = if (size == Constraints.Infinity) size else ceil(size / scale).toInt()
        val large = measurable.measure(
            Constraints(
                minWidth = enlarged(constraints.minWidth),
                maxWidth = enlarged(constraints.maxWidth),
                maxHeight = enlarged(constraints.maxHeight),
            ),
        )
        val width = (large.width * scale).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = (large.height * scale).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            large.placeWithLayer(x = (width - large.width) / 2, y = (height - large.height) / 2) {
                scaleX = scale
                scaleY = scale
            }
        }
    }
}

/** Ab dieser Schriftgroesse kann ein deutsches Wort breiter werden als eine Kachel. */
private const val LARGE_FONT = 1.3f
private const val MIN_SCALE = 0.5f

/** Hier darf eine Zeile enden: an einem Leerzeichen und nach einem Bindestrich. */
private val WORD_END = Regex("\\s+|(?<=-)")
