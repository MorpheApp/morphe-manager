/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import app.morphe.manager.data.images.PlayStoreIcons
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import okio.Buffer
import java.io.IOException

/** Coil data for the Play Store icon of [packageName], loaded through [PlayStoreIcons]. */
data class PlayStoreIconData(val packageName: String)

/** Fails a Coil load, as fetchers do, for an app with no Play Store icon to show right now. */
class PlayStoreIconUnavailableException(packageName: String) :
    IOException("No Play Store icon for $packageName")

/** Loads [PlayStoreIconData] through [PlayStoreIcons], whose disk cache stands in for Coil's own. */
class PlayStoreIconFetcher(
    private val icons: PlayStoreIcons,
    private val data: PlayStoreIconData,
    private val options: Options
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val bytes = icons.load(data.packageName)
            ?: throw PlayStoreIconUnavailableException(data.packageName)
        return SourceFetchResult(
            source = ImageSource(Buffer().write(bytes), options.fileSystem),
            mimeType = null,
            dataSource = DataSource.DISK
        )
    }

    class Factory(private val icons: PlayStoreIcons) : Fetcher.Factory<PlayStoreIconData> {
        override fun create(data: PlayStoreIconData, options: Options, imageLoader: ImageLoader): Fetcher =
            PlayStoreIconFetcher(icons, data, options)
    }
}

/** Keys [PlayStoreIconData] by package, so Coil's memory cache keeps the drawn icon for the run. */
class PlayStoreIconKeyer : Keyer<PlayStoreIconData> {
    override fun key(data: PlayStoreIconData, options: Options): String = "play_store_icon:${data.packageName}"
}
