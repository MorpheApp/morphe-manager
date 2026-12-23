/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import android.os.SystemClock
import android.util.Log
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** How long a picture nothing has shown stays on disk, long enough to outlast a break from the app. */
private const val UNUSED_MILLIS = 30L * 24 * 60 * 60 * 1000

// What an address with no picture answers, 400 being how some services refuse a name they do not know
private val MISSING_CODES = setOf(400, 404, 410)

/**
 * Pictures from the network, kept on disk so a cold start shows them without waiting for it. An
 * empty file stands for a key that has none. The files are dated by when they were last shown, and
 * the ones left unused for [UNUSED_MILLIS] are deleted at startup.
 *
 * A kept picture is given as it is and asked for again once a run. That goes through the HTTP cache
 * of the client, which decides whether the answer it keeps still holds.
 *
 * @param retryAfterMillis How long a key whose address could not be reached is left alone. A list
 * scrolling the same rows back would otherwise ask again on every pass.
 * @param decode Reads a picture from its file, null for bytes that are not one.
 * @param onLoaded Hears of every picture loaded or changed, null for a key that turned out to have none.
 */
internal class RemoteImageStore<T : Any>(
    retryAfterMillis: Long,
    private val urlOf: (key: String) -> String = { it },
    private val fileNameOf: (key: String) -> String = { it },
    private val decode: (ByteArray) -> T?,
    private val encode: (T) -> ByteArray,
    private val onLoaded: (key: String, picture: T?) -> Unit = { _, _ -> },
    clock: () -> Long = SystemClock::elapsedRealtime
) {
    @Volatile
    private var dir: File? = null

    @Volatile
    private var client: OkHttpClient? = null

    // Outlives whoever asked, so a load a closed dialog started is still kept
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // One load per key at a time, so a card and a dialog over it share one request
    private val loads = ConcurrentHashMap<String, Deferred<T?>>()

    /** Keys the network has been asked about in this run. */
    private val asked = ConcurrentHashMap.newKeySet<String>()

    /** Keys with no picture, as last answered. */
    private val missing = ConcurrentHashMap.newKeySet<String>()

    private val failed = RecentFailures(retryAfterMillis, clock)

    /** Keeps pictures in [dir] and fetches them with [client]. */
    fun init(dir: File, client: OkHttpClient) {
        this.dir = dir
        this.client = client
        scope.launch { dir.deleteFilesUnusedFor(UNUSED_MILLIS) }
    }

    /** Whether [key] is known to have no picture to show right now, without reading the disk. */
    fun isUnavailable(key: String): Boolean = key in missing || failed.isRecent(key)

    /** The picture of [key] from disk, else from the network. Null where it has none or cannot be reached. */
    suspend fun load(key: String): T? {
        if (isUnavailable(key)) return null
        val load = loads.computeIfAbsent(key) {
            scope.async(start = CoroutineStart.LAZY) { loadUncached(key) }
        }
        return try {
            load.await()
        } finally {
            loads.remove(key, load)
        }
    }

    private fun loadUncached(key: String): T? {
        val file = dir?.resolve(fileNameOf(key))
        val kept = file?.takeIf { it.isFile }?.readKept()
        val picture = kept?.let(decode)
        if (file != null && (picture != null || kept?.isEmpty() == true)) {
            file.setLastModified(System.currentTimeMillis())
            if (picture == null) missing.add(key) else onLoaded(key, picture)
            // Last, as an answer from the HTTP cache can be quick enough to be overwritten by the kept one
            refresh(key, file)
            return picture
        }

        asked.add(key)
        return when (val answer = fetch(key)) {
            is Answer.Picture -> answer.picture.also {
                onLoaded(key, it)
                file?.keep(it)
            }
            Answer.Missing -> {
                missing.add(key)
                file?.keep(null)
                null
            }
            Answer.Unreachable -> {
                failed.add(key)
                null
            }
        }
    }

    /** Asks for a kept picture again. The one on screen stays, and whatever shows it next gets the new one. */
    private fun refresh(key: String, file: File) {
        if (!asked.add(key)) return
        scope.launch {
            when (val answer = fetch(key)) {
                is Answer.Picture -> {
                    file.keep(answer.picture)
                    onLoaded(key, answer.picture)
                    missing.remove(key)
                }
                Answer.Missing -> {
                    file.keep(null)
                    onLoaded(key, null)
                }
                // Offline, the kept answer is the best there is
                Answer.Unreachable -> Unit
            }
        }
    }

    private sealed interface Answer<out T> {
        class Picture<T>(val picture: T) : Answer<T>
        data object Missing : Answer<Nothing>
        data object Unreachable : Answer<Nothing>
    }

    private fun fetch(key: String): Answer<T> {
        val client = checkNotNull(client) { "RemoteImageStore.init was not called" }
        val url = urlOf(key).toHttpUrlOrNull() ?: return Answer.Unreachable
        val request = Request.Builder().url(url).header(HttpHeaders.UserAgent, MORPHE_USER_AGENT).build()
        return try {
            client.newCall(request).execute().use { response ->
                val picture = if (response.isSuccessful) decode(response.body.bytes()) else null
                when {
                    picture != null -> Answer.Picture(picture)
                    response.code in MISSING_CODES -> Answer.Missing
                    else -> {
                        // A success without a picture is a captive portal or a proxy answering in its place
                        Log.d(LOG_TAG, "No picture at $url, answered ${response.code}")
                        Answer.Unreachable
                    }
                }
            }
        } catch (e: IOException) {
            Log.d(LOG_TAG, "Picture at $url could not be fetched", e)
            Answer.Unreachable
        }
    }

    private fun File.readKept(): ByteArray? = try {
        readBytes()
    } catch (e: IOException) {
        Log.w(LOG_TAG, "Could not read the kept picture $name", e)
        null
    }

    /** Written beside and moved into place, so a run that dies halfway never leaves a broken picture to read back. */
    private fun File.keep(picture: T?) {
        try {
            writeAtomically { it.write(picture?.let(encode) ?: ByteArray(0)) }
        } catch (e: IOException) {
            Log.w(LOG_TAG, "Could not keep the picture $name", e)
        }
    }
}

/** Keys that failed lately. Entries expire, so one missed while offline is tried again in the same session. */
internal class RecentFailures(
    private val retryAfterMillis: Long,
    private val clock: () -> Long
) {
    private val failedAt = ConcurrentHashMap<String, Long>()

    fun add(key: String) {
        failedAt[key] = clock()
    }

    fun isRecent(key: String): Boolean {
        val at = failedAt[key] ?: return false
        if (clock() - at < retryAfterMillis) return true
        failedAt.remove(key, at)
        return false
    }
}
