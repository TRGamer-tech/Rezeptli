package ch.rezeptli.app.data.web

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Ein totes Netz und eine schmale Leitung sind zweierlei: Das eine schweigt, die andere tropft. */
class FirstAnswerLimitTest {
    private val server = MockWebServer()
    private val http = OkHttpClient
        .Builder()
        .addInterceptor(FirstAnswerLimit(300, TimeUnit.MILLISECONDS))
        .build()

    @AfterEach
    fun aufraeumen() = server.shutdown()

    private fun laden(): String? = http
        .newCall(Request.Builder().url(server.url("/")).build())
        .execute()
        .use { it.body?.string() }

    @Test
    fun `kommt gar nichts, ist bald Schluss`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val beginn = System.nanoTime()

        assertThrows<IOException> { laden() }

        val dauer = (System.nanoTime() - beginn) / 1_000_000
        assertTrue(dauer < 3_000, "Die Grenze lag bei 300 ms, gewartet wurde $dauer ms")
    }

    @Test
    fun `was tropft, darf laenger dauern`() {
        server.enqueue(MockResponse().setBody("x".repeat(500)).throttleBody(100, 200, TimeUnit.MILLISECONDS))

        assertEquals(500, laden()?.length)
    }
}
