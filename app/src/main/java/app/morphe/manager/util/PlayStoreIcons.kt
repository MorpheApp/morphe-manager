/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import android.graphics.BitmapFactory
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import okhttp3.OkHttpClient
import okio.Buffer
import java.io.File
import java.io.IOException

/** What the icon service takes as a package name, so nothing else becomes a request or a file name. */
private val PACKAGE_NAME = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+""")

/**
 * Play Store icons of apps with no icon on the device, by package. Each is kept as the file the
 * service answers with, see [RemoteImageStore]. The HTTP cache holds an icon for a month and a
 * missing app for a day, so the service sees each device rarely.
 */
object PlayStoreIcons {
    private val store = RemoteImageStore(
        retryAfterMillis = 10 * 60_000L,
        urlOf = { packageName -> "$PLAY_STORE_ICON_URL/$packageName" },
        decode = { bytes -> bytes.takeIf { it.isImage() } },
        encode = { it }
    )

    /** Keeps icons in [dir] and fetches them with [client]. */
    fun init(dir: File, client: OkHttpClient) = store.init(dir, client)

    /**
     * Whether [packageName] is known to have no icon to show right now, without reading the disk:
     * not a package name, missing from the Play Store, or failed lately.
     */
    fun isUnavailable(packageName: String): Boolean =
        !PACKAGE_NAME.matches(packageName) || store.isUnavailable(packageName)

    /**
     * The icon file of [packageName] from disk, else from the network. Null where the Play Store
     * has no icon for it or cannot be reached.
     */
    suspend fun load(packageName: String): ByteArray? =
        if (isUnavailable(packageName)) null else store.load(packageName)

    private fun ByteArray.isImage(): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(this, 0, size, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }
}

/** Coil data for the Play Store icon of [packageName], loaded through [PlayStoreIcons]. */
data class PlayStoreIconData(val packageName: String)

/** Fails a Coil load, as fetchers do, for an app with no Play Store icon to show right now. */
class PlayStoreIconUnavailableException(packageName: String) :
    IOException("No Play Store icon for $packageName")

/** Loads [PlayStoreIconData] through [PlayStoreIcons], whose disk cache stands in for Coil's own. */
class PlayStoreIconFetcher(
    private val data: PlayStoreIconData,
    private val options: Options
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val bytes = PlayStoreIcons.load(data.packageName)
            ?: throw PlayStoreIconUnavailableException(data.packageName)
        return SourceResult(
            source = ImageSource(Buffer().write(bytes), options.context),
            mimeType = null,
            dataSource = DataSource.DISK
        )
    }

    class Factory : Fetcher.Factory<PlayStoreIconData> {
        override fun create(data: PlayStoreIconData, options: Options, imageLoader: ImageLoader): Fetcher =
            PlayStoreIconFetcher(data, options)
    }
}

/** Keys [PlayStoreIconData] by package, so Coil's memory cache keeps the drawn icon for the run. */
class PlayStoreIconKeyer : Keyer<PlayStoreIconData> {
    override fun key(data: PlayStoreIconData, options: Options): String = "play_store_icon:${data.packageName}"
}
