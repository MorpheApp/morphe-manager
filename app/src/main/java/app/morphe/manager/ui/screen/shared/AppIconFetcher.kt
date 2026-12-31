/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import me.zhanghai.android.appiconloader.AppIconLoader

/** Loads the icon of an app on the device through [AppIconLoader], which draws it as a launcher does. */
class AppIconFetcher(
    private val loader: AppIconLoader,
    private val app: ApplicationInfo
) : Fetcher {
    override suspend fun fetch(): FetchResult = ImageFetchResult(
        image = loader.loadIcon(app).asImage(),
        // There is no larger version to load, which is what lets Coil answer from its memory cache
        isSampled = false,
        dataSource = DataSource.DISK
    )

    class Factory(context: Context) : Fetcher.Factory<PackageInfo> {
        // Non-adaptive icons are drawn as they are rather than shrunk onto a white plate: icon
        // packs on One UI hand out finished bitmap icons, and the plate showed around each of them
        private val shrinkNonAdaptiveIcons = false
        private val loader = AppIconLoader(AppIconPixels, shrinkNonAdaptiveIcons, context)

        override fun create(data: PackageInfo, options: Options, imageLoader: ImageLoader): Fetcher? =
            data.applicationInfo?.let { AppIconFetcher(loader, it) }
    }
}
