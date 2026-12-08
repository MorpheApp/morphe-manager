/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.network.service

import android.util.Log
import app.morphe.manager.network.api.AccessTokens
import app.morphe.manager.network.api.ReleaseAPI
import app.morphe.manager.network.api.TokenHost
import app.morphe.manager.network.api.TokenRoute
import app.morphe.manager.util.LOG_TAG
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Downloads release assets, rerouting through the GitHub API when the direct link cannot be
 * reached.
 *
 * Manifests and release metadata point at github.com because that is what release tooling emits,
 * but networks that drop that host while leaving api.github.com alone are common enough to make
 * both patch bundles and manager updates unreachable. Everything that fetches a release asset
 * goes through here so neither has to know about the detour.
 *
 * The same detour reaches assets of a private repository: github.com does not take a token on
 * its download links, while the API serves them to a PAT that can read the repository. An asset
 * on another host is read with the token of that host, see [AccessTokens.routeFor].
 */
class AssetDownloader(
    private val http: HttpService,
    private val api: ReleaseAPI,
    private val tokens: AccessTokens
) {
    /**
     * Downloads [downloadUrl] into [saveLocation].
     *
     * An attempt that does not run to completion leaves nothing behind. The parallel downloader
     * fills the file at independent offsets, so a partial one is sparse. There is nothing to
     * resume from, and what stays on disk would pass for a whole file.
     */
    suspend fun downloadToFile(
        downloadUrl: String,
        saveLocation: File,
        onProgress: ((bytesRead: Long, contentLength: Long?) -> Unit)? = null
    ) {
        try {
            if (downloadTokenFirst(downloadUrl, saveLocation, onProgress)) return
            try {
                direct(downloadUrl, saveLocation, onProgress)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                when {
                    isTransientNetworkError(e) -> {
                        val signedUrl = resolveThroughApi(downloadUrl) ?: throw e
                        Log.i(LOG_TAG, "Retrying $downloadUrl through the GitHub API")
                        direct(signedUrl, saveLocation, onProgress)
                    }
                    e is HttpService.HttpException && e.status == HttpStatusCode.NotFound ->
                        if (!downloadPrivate(downloadUrl, saveLocation, onProgress)) throw e
                    else -> throw e
                }
            }
        } catch (error: Throwable) {
            saveLocation.delete()
            throw error
        }
    }

    private suspend fun direct(
        url: String,
        saveLocation: File,
        onProgress: ((bytesRead: Long, contentLength: Long?) -> Unit)?,
        token: String? = null
    ) = http.downloadToFile(
        saveLocation = saveLocation,
        builder = {
            url(url)
            token?.let { bearerAuth(it) }
        },
        onProgress = onProgress
    )

    private suspend fun direct(
        route: TokenRoute,
        saveLocation: File,
        onProgress: ((bytesRead: Long, contentLength: Long?) -> Unit)?
    ) = direct(route.url, saveLocation, onProgress, route.token)

    /**
     * Downloads an asset of a host that takes its token right away, see [TokenHost.tokenFirst].
     * Returns false when [downloadUrl] is no such asset, there is no token for it, or the host
     * turns the token down, all of which leave the download to go on without one.
     */
    private suspend fun downloadTokenFirst(
        downloadUrl: String,
        saveLocation: File,
        onProgress: ((bytesRead: Long, contentLength: Long?) -> Unit)?
    ): Boolean {
        val route = tokens.routeFor(downloadUrl)?.takeIf { it.host.tokenFirst } ?: return false
        try {
            direct(route, saveLocation, onProgress)
        } catch (e: HttpService.HttpException) {
            if (e.status != HttpStatusCode.Unauthorized) throw e
            tokens.reject(route.host, route.token)
            return false
        }
        return true
    }

    /**
     * Retries an asset the direct link reported missing with the token of its host, in case it
     * lives in a private repository. Returns false when there is no token or route to retry with.
     */
    private suspend fun downloadPrivate(
        downloadUrl: String,
        saveLocation: File,
        onProgress: ((bytesRead: Long, contentLength: Long?) -> Unit)?
    ): Boolean {
        val route = tokens.routeFor(downloadUrl)
        if (route != null) {
            Log.i(LOG_TAG, "Retrying $downloadUrl with the ${route.host.codeHost.label} token")
            direct(route, saveLocation, onProgress)
            return true
        }
        tokens.usable(TokenHost.GITHUB) ?: return false
        val signedUrl = resolveThroughApi(downloadUrl) ?: return false
        Log.i(LOG_TAG, "Retrying $downloadUrl through the GitHub API with the GitHub token")
        direct(signedUrl, saveLocation, onProgress)
        return true
    }

    /**
     * Resolves the pre-signed URL serving the same asset, or null when [downloadUrl] is not a
     * GitHub release link or the asset cannot be located.
     *
     * The signed URL is deliberately not cached: it expires within the hour, and resolving it per
     * download is cheaper than handling a rejected signature midway through one.
     */
    private suspend fun resolveThroughApi(downloadUrl: String): String? {
        val assetUrl = api.releaseAssetApiUrl(downloadUrl) ?: return null
        val token = tokens.usable(TokenHost.GITHUB)

        // The API serves the asset bytes only when octet-stream is the sole Accept value, and the
        // shared client always appends its own JSON one. Resolving the redirect gives a signed URL
        // that carries the content type itself and needs no headers to download.
        return http.resolveRedirect(assetUrl) {
            header(HttpHeaders.Accept, ContentType.Application.OctetStream.toString())
            token?.let { bearerAuth(it) }
        }
    }
}
