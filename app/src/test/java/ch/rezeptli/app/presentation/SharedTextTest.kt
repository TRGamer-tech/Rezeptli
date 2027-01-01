package ch.rezeptli.app.presentation

import android.content.Intent
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SharedTextTest {
    private fun geteilt(text: String?, action: String = Intent.ACTION_SEND, flags: Int = 0) = mockk<Intent> {
        every { this@mockk.action } returns action
        every { type } returns "text/plain"
        every { this@mockk.flags } returns flags
        every { getStringExtra(Intent.EXTRA_TEXT) } returns text
    }

    @Test
    fun `nimmt, was eine andere App teilt`() {
        assertEquals("https://example.ch/a", sharedText(geteilt(" https://example.ch/a "), isRestored = false))
    }

    @Test
    fun `oeffnet denselben Import nicht noch einmal, wenn die App wiederkommt`() {
        val ausDerUebersicht = geteilt("https://example.ch/a", flags = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)

        assertNull(sharedText(geteilt("https://example.ch/a"), isRestored = true))
        assertNull(sharedText(ausDerUebersicht, isRestored = false))
    }

    @Test
    fun `ein gewoehnlicher Start ist nicht geteilt`() {
        assertNull(sharedText(geteilt(null, action = Intent.ACTION_MAIN), isRestored = false))
        assertNull(sharedText(geteilt("  "), isRestored = false))
        assertNull(sharedText(null, isRestored = false))
    }
}
