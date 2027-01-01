/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.content.Context
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Path as AndroidPath
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.os.Process
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import app.morphe.manager.data.images.PlayStoreIcons
import app.morphe.manager.domain.apk.AppDataResolver
import app.morphe.manager.domain.apk.AppDataSource
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.compose.useExistingImageAsPlaceholder
import coil3.decode.DataSource
import coil3.imageLoader
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size as CoilSize
import coil3.transform.Transformation
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.roundedfilled.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.zhanghai.android.appiconloader.iconloaderlib.BaseIconFactory
import me.zhanghai.android.appiconloader.iconloaderlib.IconNormalizer
import org.koin.compose.koinInject

/**
 * Universal app icon component.
 *
 * Automatically resolves icon from available sources:
 * installed app → original APK → patched APK → Play Store → fallback
 *
 * A handed in [packageInfo] and one resolved from [packageName] share one code path, so the icon
 * stays on screen when a card gets its info later.
 *
 * @param storePackageName The name the Play Store knows the app by, where it is not [packageName],
 *   as for a patched app renamed on the way or a clone. Null shows no Play Store icon.
 */
@Composable
fun AppIcon(
    modifier: Modifier = Modifier,
    packageInfo: PackageInfo? = null,
    packageName: String? = null,
    storePackageName: String? = packageName,
    contentDescription: String?,
    preferredSource: AppDataSource = AppDataSource.INSTALLED,
    placeholderGradientColors: List<Color>? = null
) {
    // Always called, a conditional call would recreate the icon below it
    val resolved = rememberResolvedIcon(packageName.takeIf { packageInfo == null }, preferredSource)
    val resolving = packageInfo == null && packageName != null && resolved == null
    val shownInfo = packageInfo ?: resolved?.packageInfo
    val shownDrawable = resolved?.drawable
    // An icon that came along with its page is there soon after it, and would only flash a placeholder
    val settled = LocalPageSettled.current
    val cameWithPage = remember { !settled }
    // The glass icon is that of an app without one, so it never stands in for an icon still loading:
    // a card coming in for its shimmer would flash it on the way to the icon
    val placeholder: @Composable (loading: Boolean) -> Unit = { loading ->
        when {
            loading -> AppIconShimmer(delayed = cameWithPage)
            placeholderGradientColors != null -> GlassPlaceholderIcon(
                gradientColors = placeholderGradientColors,
                modifier = Modifier.fillMaxSize()
            )
            else -> FallbackIcon(
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    when {
        shownInfo != null -> SimpleAppIcon(
            packageInfo = shownInfo,
            contentDescription = contentDescription,
            modifier = modifier,
            fallback = placeholder
        )
        // No packageInfo but a Drawable (rare path)
        shownDrawable != null -> DrawableAppIcon(
            drawable = shownDrawable,
            contentDescription = contentDescription,
            modifier = modifier
        )
        // Nothing on the device has an icon for it
        !resolving && storePackageName != null -> PlayStoreIcon(
            packageName = storePackageName,
            contentDescription = contentDescription,
            modifier = modifier,
            fallback = placeholder
        )
        else -> Box(modifier = modifier, contentAlignment = Alignment.Center) { placeholder(resolving) }
    }
}

/** What [AppDataResolver] found for a package: its PackageInfo, else a raw Drawable. */
private class ResolvedIcon(val packageInfo: PackageInfo?, val drawable: Drawable?)

/** The icon resolved for [packageName], or null while it is being resolved or without a name. */
@Composable
private fun rememberResolvedIcon(packageName: String?, preferredSource: AppDataSource): ResolvedIcon? {
    val appDataResolver: AppDataResolver = koinInject()
    // An app looked up before has its icon from the first frame
    val known = remember(packageName, preferredSource) {
        packageName?.let { appDataResolver.known(it, preferredSource) }?.packageInfo?.let { ResolvedIcon(it, null) }
    }
    return produceState(known, packageName, preferredSource) {
        // Set first, so another package never shows the icon of the one before it
        value = known
        if (packageName == null || known != null) return@produceState
        value = withContext(Dispatchers.IO) {
            val resolvedData = appDataResolver.resolveAppData(packageName, preferredSource)
            // Decoded only without packageInfo, which Coil loads on its own
            ResolvedIcon(
                packageInfo = resolvedData.packageInfo,
                drawable = if (resolvedData.packageInfo == null) resolvedData.icon else null
            )
        }
    }.value
}

/**
 * Placeholder of an icon still loading. Adaptive icons only paint their inner square, so one
 * filling the whole slot reads as the larger of the two while a fast scroll waits for the real one.
 *
 * @param delayed Holds it back until the load lasts, see [rememberLoadLasts].
 */
@Composable
private fun AppIconShimmer(delayed: Boolean) {
    ShimmerBox(
        modifier = Modifier
            .fillMaxSize(AppIconContentFraction)
            .then(if (delayed) Modifier.shownOnceLoadLasts() else Modifier),
        shape = AppIconShape
    )
}

/**
 * Simple icon display when PackageInfo is already available. [fallback] shows while it loads
 * (loading true) and where the APK it came from cannot be read (loading false).
 */
@OptIn(ExperimentalCoilApi::class)
@Composable
internal fun SimpleAppIcon(
    packageInfo: PackageInfo,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    fallback: @Composable (loading: Boolean) -> Unit
) {
    val context = LocalContext.current
    // Keyed by the APK the info came from as well: an installed app and the copies Morphe keeps
    // for it share a package name and version, yet a patch can have replaced the icon in between
    val cacheKey = "${packageInfo.packageName}:${packageInfo.versionName}:" +
            packageInfo.applicationInfo?.sourceDir
    val request = remember(cacheKey) {
        ImageRequest.Builder(context)
            .data(packageInfo)
            .memoryCacheKey(cacheKey)
            // The last icon shown stays up while one from another APK loads
            .useExistingImageAsPlaceholder(true)
            .build()
    }

    // Painter rather than the subcomposing variant: subcomposition runs during measurement, and a
    // list of icons pays for it on every measure pass. The loading state is cheap to overlay here
    var state by remember { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    // Collecting the state of the painter instead lags behind it, and the slot stays blank meanwhile
    val painter = rememberAsyncImagePainter(request, onState = { state = it })
    // An icon in memory is there by the first frame, so a row scrolled in is spared the fallback
    val inMemory = remember { context.imageLoader.memoryCache?.get(MemoryCache.Key(cacheKey)) != null }
    val blank = if (state is AsyncImagePainter.State.Empty) !inMemory else state.painter == null
    val failed = state is AsyncImagePainter.State.Error

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (blank) fallback(!failed)

        Image(
            painter = painter,
            contentDescription = contentDescription.takeUnless { failed },
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Icon display from a raw [Drawable] - used when packageInfo is unavailable but
 * the resolver produced a Drawable directly.
 */
@Composable
private fun DrawableAppIcon(
    drawable: Drawable,
    contentDescription: String?,
    modifier: Modifier = Modifier
) {
    // Coil can load Drawable directly without needing PackageInfo
    AsyncImage(
        model = drawable,
        contentDescription = contentDescription,
        modifier = modifier
    )
}

/**
 * Icon of [packageName] from the Play Store, for an app with no icon on the device. Drawn by
 * [InstalledIconLook] like the icon of an installed app, so an app looks the same whether it is
 * installed or not. [fallback] shows while it loads (loading true) and where the Play Store has
 * no icon or cannot be reached (loading false).
 */
@Composable
private fun PlayStoreIcon(
    packageName: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    fallback: @Composable (loading: Boolean) -> Unit
) {
    val icons: PlayStoreIcons = koinInject()

    // Known without a request, so a row scrolled back in does not flash the loading state
    if (icons.isUnavailable(packageName)) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) { fallback(false) }
        return
    }

    val context = LocalContext.current
    val request = remember(packageName) {
        ImageRequest.Builder(context)
            // Kept on disk by PlayStoreIcons, and drawn icons in Coil's memory cache for the run
            .data(PlayStoreIconData(packageName))
            .transformations(InstalledIconLook(context.applicationContext))
            .build()
    }
    val fadeIn = rememberIconFadeIn(packageName)
    val painter = rememberAsyncImagePainter(request, onState = { fadeIn.state = it })
    val state = fadeIn.state

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (state !is AsyncImagePainter.State.Success || fadeIn.isFading) {
            fallback(state !is AsyncImagePainter.State.Error)
        }
        Image(
            painter = painter,
            contentDescription = contentDescription.takeIf { state is AsyncImagePainter.State.Success },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = fadeIn.alpha }
        )
    }
}

/**
 * Fades an icon in once its painter has loaded it, over what stands in for it, as
 * [RemoteAvatar] fades in an avatar. An icon Coil had in memory shows at
 * once. Started over for each [key]. Only for icons from the network: one on the device loads so
 * fast that a fade would just keep its placeholder up longer.
 */
@Composable
private fun rememberIconFadeIn(key: Any): IconFadeIn {
    val fadeIn = remember(key) { IconFadeIn() }
    LaunchedEffect(fadeIn) { fadeIn.run() }
    return fadeIn
}

@Stable
private class IconFadeIn {
    /** Set by the painter as it changes what it draws, so no frame shows an icon ahead of its fade. */
    var state: AsyncImagePainter.State by mutableStateOf(AsyncImagePainter.State.Empty)

    // Stays at 1 once reached, so later icons in the slot swap rather than fade
    private val progress = Animatable(0f)

    /**
     * Opacity to draw the icon at. Read while drawing, where an icon Coil had in memory is already
     * loaded, so it never misses a frame.
     */
    val alpha: Float
        get() {
            val state = state
            val loaded = state is AsyncImagePainter.State.Success &&
                    state.result.dataSource != DataSource.MEMORY_CACHE
            return if (loaded) progress.value else 1f
        }

    /** Whether the icon is still fading in, so what stands in for it stays under it. */
    val isFading: Boolean by derivedStateOf { alpha < 1f }

    suspend fun run() {
        snapshotFlow { state }.collect { state ->
            if (state is AsyncImagePainter.State.Success) {
                if (state.result.dataSource == DataSource.MEMORY_CACHE) progress.snapTo(1f)
                else progress.animateTo(1f, tween(Defaults.ANIMATION_DURATION))
            }
        }
    }
}

/**
 * Draws a Play Store icon the way the app icon loader draws the icon of an installed app: in the
 * system mask, at the size it gives adaptive icons and with the same shadow, in a square of
 * [AppIconPixels].
 */
private class InstalledIconLook(private val context: Context) : Transformation() {
    override val cacheKey: String = "installed_icon_look_$AppIconPixels"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap {
        val resources = context.resources
        // The Play Store icon is the part of an adaptive icon a launcher shows, which is the middle
        // two thirds of the layer, a sixth in from each side
        val layer = InsetDrawable(input.toDrawable(resources), 1f / 6)
        val icon = AdaptiveIconDrawable(layer, AndroidColor.TRANSPARENT.toDrawable())
        return BaseIconFactory(context, resources.configuration.densityDpi, AppIconPixels).use { factory ->
            factory.disableColorExtraction()
            factory.createBadgedIconBitmap(icon, Process.myUserHandle(), false, false, FloatArray(1)).icon
        }
    }
}

/**
 * Fallback Android icon when no package info is available and no gradient colors are given.
 */
@Composable
private fun FallbackIcon(
    contentDescription: String?,
    modifier: Modifier = Modifier
) {
    val image = rememberVectorPainter(MaterialSymbols.RoundedFilled.Android)
    val colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface)

    Image(
        image,
        contentDescription,
        modifier,
        colorFilter = colorFilter
    )
}

/**
 * Glass placeholder icon for apps that have not been patched yet, or for a card standing in for
 * apps, which puts its glyph in [content].
 *
 * Drawn in [AppIconShape] at [AppIconContentFraction] of the slot, so the loaded icon covers it.
 */
@Composable
internal fun GlassPlaceholderIcon(
    gradientColors: List<Color>,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val baseColor = gradientColors.firstOrNull() ?: Color.White
    val midColor = gradientColors.getOrElse(1) { baseColor }
    val endColor = gradientColors.lastOrNull() ?: baseColor
    val rtl = isRtl()

    Box(
        modifier = modifier
            .wrapContentSize()
            .fillMaxSize(AppIconContentFraction)
            // Brushes are rebuilt only when the size or the palette changes, so a list full of
            // placeholders does not reallocate them on every frame
            .drawWithCache {
                val outline = AppIconShape.createOutline(size, layoutDirection, this)
                val w = size.width
                val h = size.height
                val startX = startEdgeX(w, rtl)
                val endX = endEdgeX(w, rtl)

                // One sweep from the frosted top-start highlight into the tinted bottom-end. Every
                // translucent layer is another blend pass, paid once per placeholder on screen
                val glass = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.50f),
                        baseColor.copy(alpha = 0.22f),
                        endColor.copy(alpha = 0.20f)
                    ),
                    start = Offset(startX, 0f),
                    end = Offset(endX, h)
                )

                // Border
                val border = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.55f),
                        midColor.copy(alpha = 0.30f),
                        Color.White.copy(alpha = 0.35f)
                    ),
                    start = Offset(startX, 0f),
                    end = Offset(endX, h)
                )
                val borderStroke = Stroke(width = 1.dp.toPx())

                onDrawBehind {
                    drawOutline(outline, brush = glass)
                    drawOutline(outline, brush = border, style = borderStroke)
                }
            },
        contentAlignment = Alignment.Center,
        content = content
    )
}

/** Side of the square bitmaps app icons are loaded into. */
const val AppIconPixels = 512

/** Side of the square an unbounded [AdaptiveIconDrawable.getIconMask] is declared in. */
private const val ICON_MASK_SIZE = 100f

/** The system mask for app icons (circle, squircle, etc.), declared in a square of [ICON_MASK_SIZE]. */
private val AppIconMask: AndroidPath by lazy { AdaptiveIconDrawable(null, null).iconMask }

/** The system mask for app icons (circle, squircle, etc.), so placeholders match the icons. */
val AppIconShape: Shape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(appIconOutline(Rect(Offset.Zero, size)))
}

/** The [AppIconShape] outline stretched over [bounds], for drawing it rather than clipping to it. */
fun appIconOutline(bounds: Rect): Path {
    val matrix = Matrix().apply {
        setScale(bounds.width / ICON_MASK_SIZE, bounds.height / ICON_MASK_SIZE)
        postTranslate(bounds.left, bounds.top)
    }
    return AndroidPath(AppIconMask).apply { transform(matrix) }.asComposePath()
}

/**
 * Share of its slot a loaded adaptive icon covers. Taken from the loader's own normalizer, since it
 * depends on the system mask.
 */
val AppIconContentFraction: Float by lazy {
    IconNormalizer.normalizeAdaptiveIcon(AdaptiveIconDrawable(null, null), AppIconPixels, null)
}
