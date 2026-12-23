/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import app.morphe.manager.R
import app.morphe.manager.data.images.AvatarCache
import app.morphe.manager.ui.theme.ThemeTraitsDefaults
import app.morphe.manager.util.accentColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

private val AvatarCache.Accent.uiColor: Color? get() = color?.let(::Color)

/** [accentColor] of the app's own icon, which never changes while the app runs. */
@Volatile
private var launcherAccent: AvatarCache.Accent? = null

/**
 * [accentColor] of the avatar at [url], or at [fallbackUrl] where that one fails to load. Null
 * until it has loaded, or where the avatar has no color of its own.
 */
@Composable
fun rememberAvatarAccent(url: String?, fallbackUrl: String? = null): Color? {
    val avatars: AvatarCache = koinInject()
    // An avatar already in the cache is read right away, so what shows it opens in its color. The
    // fallback's only stands in while the avatar it backs up is tried
    val known = remember(url) { url?.let(avatars::accent) }
    var accent by remember(url, fallbackUrl) {
        mutableStateOf((known ?: fallbackUrl?.let(avatars::accent))?.uiColor)
    }
    LaunchedEffect(url, fallbackUrl) {
        if (known != null) return@LaunchedEffect
        val loadedUrl = avatars.load(url, fallbackUrl) ?: return@LaunchedEffect
        accent = withContext(Dispatchers.Default) { avatars.accent(loadedUrl)?.uiColor }
    }
    return accent
}

/**
 * [accentColor] of a source's icon: the app's own for the source that ships with it, the avatar's
 * for the rest, after [ThemeTraitsDefaults.accentColorOrNull]. Null while the avatar loads, or where
 * the icon has no color of its own.
 */
@Composable
fun rememberSourceAccent(isDefault: Boolean, avatarUrl: String?, fallbackAvatarUrl: String?): Color? {
    val context = LocalContext.current
    val defaultAccent = remember(isDefault) {
        if (isDefault) {
            (launcherAccent ?: AvatarCache.Accent(
                ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)?.toBitmap()?.accentColor()
            ).also { launcherAccent = it }).uiColor
        } else null
    }
    val avatarAccent = rememberAvatarAccent(
        url = avatarUrl.takeUnless { isDefault },
        fallbackUrl = fallbackAvatarUrl.takeUnless { isDefault }
    )
    return ThemeTraitsDefaults.accentColorOrNull(defaultAccent ?: avatarAccent)
}

/**
 * The avatar at [url], or at [fallbackUrl] where that one fails to load. Null until one has
 * loaded, while one already cached is there from the first frame.
 */
@Composable
fun rememberAvatarBitmap(url: String?, fallbackUrl: String? = null): Bitmap? {
    val avatars: AvatarCache = koinInject()
    val cached = remember(url) { url?.let { avatars[it] } }
    var bitmap by remember(url, fallbackUrl) { mutableStateOf(cached ?: fallbackUrl?.let { avatars[it] }) }
    LaunchedEffect(url, fallbackUrl) {
        // A cached fallback only stands in while the avatar it backs up is tried
        if (cached == null) {
            bitmap = avatars.load(url, fallbackUrl)?.let { avatars[it] } ?: bitmap
        }
    }
    return bitmap
}

/**
 * Displays a remote avatar image loaded from [url].
 * If [url] fails to load, falls back to [fallbackUrl].
 * Renders nothing until a bitmap is available, then fades in over whatever stood in for it. One
 * already cached shows at once.
 */
@Composable
fun RemoteAvatar(
    modifier: Modifier = Modifier,
    url: String,
    fallbackUrl: String? = null
) {
    val bitmap = rememberAvatarBitmap(url, fallbackUrl)
    val alpha = remember(url) { Animatable(if (bitmap != null) 1f else 0f) }

    LaunchedEffect(url, bitmap != null) {
        if (bitmap != null) alpha.animateTo(1f, tween(Defaults.ANIMATION_DURATION))
    }

    bitmap?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.graphicsLayer { this.alpha = alpha.value }
        )
    }
}
