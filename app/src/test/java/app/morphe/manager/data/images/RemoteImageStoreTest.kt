/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.data.images

import android.app.Application
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RemoteImageStoreTest {
    private val dir: File = Files.createTempDirectory("images").toFile()
    private val requests = AtomicInteger()
    private val shown = ConcurrentHashMap<String, String>()
    private var now = 0L

    /** What the network answers, null while it is away. */
    @Volatile
    private var answer: Pair<Int, String>? = 200 to "image:a"

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        requests.incrementAndGet()
        val (code, body) = answer ?: throw IOException("offline")
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .body(body.toResponseBody())
            .build()
    }.build()

    /** A store as a new run of the app has it, over the files the last one kept. */
    private fun newRun() = RemoteImageStore(
        dir = dir,
        client = client,
        retryAfterMillis = 1_000L,
        urlOf = { "https://example.com/$it" },
        decode = { bytes -> String(bytes).takeIf { it.startsWith("image:") } },
        encode = String::toByteArray,
        onLoaded = { key, picture -> if (picture != null) shown[key] = picture else shown.remove(key) },
        clock = { now }
    )

    private fun RemoteImageStore<String>.get(key: String = "a") = runBlocking { load(key) }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out" }
            Thread.sleep(10)
        }
    }

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun `a picture is kept and shown offline in the next run`() {
        assertEquals("image:a", newRun().get())

        answer = null
        assertEquals("image:a", newRun().get())
    }

    @Test
    fun `a kept picture is asked for again and replaced once it changed`() {
        newRun().get()

        answer = 200 to "image:b"
        assertEquals("image:a", newRun().get())
        awaitUntil { shown["a"] == "image:b" }
    }

    @Test
    fun `a kept picture taken down since is let go`() {
        newRun().get()

        answer = 404 to ""
        assertEquals("image:a", newRun().get())
        awaitUntil { "a" !in shown.keys }
    }

    @Test
    fun `a missing picture is not asked for twice in a run`() {
        answer = 404 to ""
        val store = newRun()

        assertNull(store.get())
        assertTrue(store.isUnavailable("a"))
        assertNull(store.get())
        assertEquals(1, requests.get())
        assertEquals(0L, File(dir, "a").length())
    }

    @Test
    fun `an unreachable address is tried again after the delay`() {
        answer = null
        val store = newRun()
        assertNull(store.get())

        answer = 200 to "image:a"
        assertNull(store.get())
        now = 1_000L
        assertEquals("image:a", store.get())
    }

    @Test
    fun `an answer that is no picture is not kept`() {
        answer = 200 to "<html>"

        assertNull(newRun().get())
        assertFalse(File(dir, "a").exists())
    }
}
