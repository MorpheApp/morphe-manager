/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import android.graphics.BitmapFactory
import coil.request.Options
import okhttp3.OkHttpClient
import java.io.File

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
