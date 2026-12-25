/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.data.images

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.annotation.ColorInt
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.util.Options
import app.morphe.manager.util.accentColor
import app.morphe.manager.util.calculateSampleSize
import app.morphe.manager.util.sha256Fingerprint
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Connect and read timeout of an avatar download, short as its fallback waits for it. */
private const val AVATAR_TIMEOUT_SECONDS = 5L

/** Longest side an avatar is kept at, which covers its largest slot on a high density screen. */
private const val AVATAR_MAX_SIDE = 256

/**
 * How an avatar is kept on disk. Lossy WebP keeps a photo a fraction of its lossless size with
 * nothing to see at the size an avatar is drawn, and keeps transparency, unlike JPEG.
 */
@Suppress("DEPRECATION")
private val AVATAR_FORMAT = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    Bitmap.CompressFormat.WEBP_LOSSY
} else {
    // Lossy below a quality of 100 on the versions without the explicit format
    Bitmap.CompressFormat.WEBP
}
private const val AVATAR_QUALITY = 90

/** Avatars held for as long as the process lives, by address, over the [RemoteImageStore] that keeps them on disk. */
class AvatarCache(fs: Filesystem, client: OkHttpClient) {
    private val cache = ConcurrentHashMap<String, Bitmap>()

    // Kept beside the bitmaps, so a list that brings the same avatars back on every scroll reads
    // each one's color once rather than every time its row returns
    private val accents = ConcurrentHashMap<String, Accent>()

    private val store = RemoteImageStore(
        dir = fs.avatarCacheDir,
        client = client.newBuilder()
            .connectTimeout(AVATAR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(AVATAR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build(),
        retryAfterMillis = 5 * 60_000L,
        fileNameOf = { url -> url.toByteArray().sha256Fingerprint() },
        decode = ::decodeAvatar,
        encode = { bitmap ->
            ByteArrayOutputStream().also { bitmap.compress(AVATAR_FORMAT, AVATAR_QUALITY, it) }.toByteArray()
        },
        onLoaded = { url, bitmap ->
            if (bitmap != null) cache[url] = bitmap else cache.remove(url)
            // A picture replaced by a newer one has a color of its own
            accents.remove(url)
        }
    )

    operator fun get(url: String): Bitmap? = cache[url]

    /**
     * Loads the avatar at [url], or at [fallbackUrl] where that one has none, and returns the
     * address that gave one, whose bitmap is then in the cache.
     */
    suspend fun load(url: String?, fallbackUrl: String?): String? =
        listOfNotNull(url, fallbackUrl).firstOrNull { cache.containsKey(it) || store.load(it) != null }

    /** [accentColor] of the avatar at [url], or null while its bitmap is not in the cache. */
    fun accent(url: String): Accent? =
        accents[url] ?: cache[url]?.let { bitmap -> Accent(bitmap.accentColor()).also { accents[url] = it } }

    /** An avatar's accent, [color] null for one with no color of its own, which the map cannot hold bare. */
    class Accent(@param:ColorInt val color: Int?)
}

private fun decodeAvatar(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val options = BitmapFactory.Options().apply {
        inSampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight, AVATAR_MAX_SIDE)
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}
