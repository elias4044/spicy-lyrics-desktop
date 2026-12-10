package spicy.desktop

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NetworkDefaultsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `http cache persists across restarts and clearing it forces a fresh request`() {
        var requests = 0
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests++
            exchange.responseHeaders.add("Cache-Control", if (exchange.requestURI.path == "/private") "no-store" else "public, max-age=3600")
            val bytes = "cached response".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        val data = temporary.newFolder()
        fun engine() = LyricsEngine(data, SettingsStore(File(data, "settings.json")))
        fun read(engine: LyricsEngine, path: String = "/cached") = engine.client.newCall(Request.Builder()
            .url("http://127.0.0.1:${server.address.port}$path").build()).execute().use { it.body!!.string() }
        val first = engine()
        try {
            assertEquals("cached response", read(first))
            read(first)
            assertEquals(1, requests)
            first.close()
            val restarted = engine()
            try {
                read(restarted)
                assertEquals(1, requests)
                restarted.clearCache()
                read(restarted)
                assertEquals(2, requests)
                read(restarted, "/private")
                read(restarted, "/private")
                assertEquals(4, requests)
            } finally { restarted.close() }
        } finally {
            first.close()
            server.stop(0)
        }
    }

    @Test fun `user agent survives redirects and cloned model sync clients`() {
        val received = CopyOnWriteArrayList<Pair<String, String?>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            received += exchange.requestMethod to exchange.requestHeaders.getFirst("User-Agent")
            exchange.requestBody.close()
            if (exchange.requestURI.path == "/redirect") {
                exchange.responseHeaders.add("Location", "/lyrics")
                exchange.sendResponseHeaders(302, -1)
            } else exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        val data = temporary.newFolder()
        val engine = LyricsEngine(data, SettingsStore(File(data, "settings.json")))
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            engine.client.newCall(Request.Builder().url("$base/redirect").build()).execute().close()
            val cloned = engine.client.newBuilder().callTimeout(120, TimeUnit.SECONDS).build()
            cloned.newCall(Request.Builder().url("$base/sync").header("User-Agent", "")
                .post(ByteArray(0).toRequestBody()).build()).execute().close()
            assertEquals(listOf("GET", "GET", "POST"), received.map { it.first })
            assertTrue(received.all { it.second == DESKTOP_USER_AGENT })
            engine.client.newCall(Request.Builder().url("$base/browser-provider")
                .header("User-Agent", "Mozilla/5.0").build()).execute().close()
            assertEquals("Mozilla/5.0", received.last().second)
            val providerClient = engine.client.newBuilder()
                .dns(object : okhttp3.Dns {
                    override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
                }).build()
            for (host in listOf("lrc.red", "api.spicylyrics.org", "spicetify.app")) {
                providerClient.newCall(Request.Builder().url("http://$host:${server.address.port}/lyrics")
                    .header("User-Agent", "Mozilla/5.0").build()).execute().close()
                assertEquals(if (host == "lrc.red") LRC_RED_USER_AGENT else DESKTOP_USER_AGENT, received.last().second)
            }
        } finally {
            server.stop(0)
            engine.close()
        }
    }
}
