/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Shader based on the liquid glass of the patches:
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 */

package app.morphe.manager.ui.screen.shared

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.morphe.manager.domain.manager.GlassStyle
import app.morphe.manager.ui.theme.ThemeTraitsDefaults
import app.morphe.manager.ui.theme.isDarkBackground
import org.intellij.lang.annotations.Language
import kotlin.math.ceil

/** Room around the glass for its softened edge. */
private val EdgeMargin = 1.dp

/** How far the edge bends what is behind it, and how wide the bent band is, at most. */
private val EdgeShift = 19.dp
private val EdgeBand = 31.dp

// Shares of the shorter side, which leave the middle of a small surface flat
private const val EdgeShiftShare = 0.3f
private const val EdgeBandShare = 0.44f

/** How far the glass magnifies toward its middle, and the most of its size that comes to. */
private val Magnification = 2.8.dp
private const val MagnificationShare = 0.088f

/** How far light reaches in from the top and from the bottom, at most and as shares of the height. */
private val TopLight = 28.dp
private val BottomLight = 24.dp
private const val TopLightShare = 0.36f
private const val BottomLightShare = 0.3f

private const val Saturation = 1.24f

/** How much more the glass tints content that the text on it would be lost on. */
private const val ContrastTint = 0.45f

@Language("AGSL")
private const val LIQUID_GLASS_SHADER = """
uniform shader content;
uniform float2 layerSize;
uniform float2 center;
uniform float2 halfSize;
uniform float4 radii;
uniform float density;
uniform float shift;
uniform float band;
uniform float2 pull;
uniform float2 light;
uniform float openSides;
uniform float isDark;
uniform float rim;
uniform float saturation;
uniform float tintAlpha;
uniform float contrastTint;
layout(color) uniform half4 tint;

const half3 LUMA = half3(0.2126, 0.7152, 0.0722);
const float GLOSS = 0.87;

float sdGlass(float2 p) {
    float2 sideRadii = p.x < 0.0 ? radii.xw : radii.yz;
    float r = p.y < 0.0 ? sideRadii.x : sideRadii.y;
    float2 q = abs(p) - halfSize + float2(r);
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

float2 glassNormal(float2 p) {
    float2 g = float2(
        sdGlass(p + float2(1.0, 0.0)) - sdGlass(p - float2(1.0, 0.0)),
        sdGlass(p + float2(0.0, 1.0)) - sdGlass(p - float2(0.0, 1.0))
    );
    float len = length(g);
    return len > 1e-4 ? g / len : float2(0.0, -1.0);
}

// How far Snell's law bends a ray that leaves glass of this refractive index
float snellBend(float sinI, float cosI, float index) {
    float sinT = sinI / index;
    float cosT = sqrt(max(0.01, 1.0 - sinT * sinT));
    return clamp((sinI * cosT - cosI * sinT) / max(cosI * cosT + sinI * sinT, 0.28), 0.0, 2.35);
}

half3 sampleRgb(float2 at) {
    return content.eval(clamp(at, float2(0.5), layerSize - float2(0.5))).rgb;
}

half4 main(float2 coord) {
    float2 p = coord - center;
    float d = sdGlass(p);
    float coverage = 1.0 - smoothstep(-0.85 * density, 0.75 * density, d);
    if (coverage <= 0.0) return half4(0.0);
    float2 n = glassNormal(p);
    // Sides that stand at the edges of the screen have no edge to bend or to light
    float edged = mix(1.0, n.y * n.y, openSides);

    // The glass is flat inside and curves down along its edge
    float edge = (1.0 - clamp(-d / band, 0.0, 1.0)) * edged;
    float slope = edge / max(sqrt(max(0.0, 1.0 - edge * edge)), 0.24);
    float sinI = clamp(slope * inversesqrt(1.0 + slope * slope), 0.0, 0.96);
    float cosI = sqrt(max(0.001, 1.0 - sinI * sinI));
    float grazing = 1.0 - cosI;
    float fresnel = 0.04 + 0.96 * grazing * grazing * grazing * grazing * grazing;

    // Blue bends more than red, which only shows where the glass curves
    float2 base = coord - p * pull;
    float thickness = shift * 1.48 * edge * edge * (0.35 + 0.65 * edge);
    float bendB = thickness * snellBend(sinI, cosI, 1.60);
    float bendG = thickness * snellBend(sinI, cosI, 1.52);
    float bendR = thickness * snellBend(sinI, cosI, 1.44);
    half3 blue = sampleRgb(base - n * bendB);
    half3 cyan = sampleRgb(base - n * (bendG + bendB) * 0.5);
    half3 green = sampleRgb(base - n * bendG);
    half3 orange = sampleRgb(base - n * (bendG + bendR) * 0.5);
    half3 red = sampleRgb(base - n * bendR);
    half3 color = half3(
        red.r * 0.60 + orange.r * 0.40,
        green.g * 0.56 + orange.g * 0.22 + cyan.g * 0.22,
        blue.b * 0.60 + cyan.b * 0.40
    );
    color = clamp(mix(half3(dot(color, LUMA)), color, half(saturation)), half3(0.0), half3(1.0));

    // Content as bright, or as dark, as the text on the glass is tinted more, or the text is lost on it
    float luma = dot(green, LUMA);
    float dark = mix(isDark, clamp(1.0 - luma * 1.12, 0.0, 1.0), 0.38);
    float alike = mix(1.0 - luma, luma, isDark);
    float tinted = mix(tintAlpha, 1.0, contrastTint * smoothstep(0.35, 0.90, alike));
    color = mix(color, tint.rgb, half(tinted));

    // Light from above, and the glow it leaves at the bottom
    float top = 1.0 - smoothstep(0.0, light.x, p.y + halfSize.y);
    color = mix(color, half3(1.0), half(top * top * mix(0.22, 0.13, dark) * GLOSS));
    float bottom = 1.0 - smoothstep(0.0, light.y, halfSize.y - p.y);
    color += mix(half3(1.0, 0.99, 0.98), half3(0.92, 0.94, 0.98), half(dark))
            * half(bottom * bottom * mix(0.17, 0.095, dark) * GLOSS);

    float lit = rim * edged;
    if (lit > 0.0) {
        // A faint dark line keeps the edge clear over bright content
        float line = 1.0 - smoothstep(0.0, 0.95 * density, abs(d + 0.55 * density));
        color = mix(color, half3(0.08, 0.10, 0.14), half(line * mix(0.09, 0.0, dark) * lit));

        float topArc = clamp(dot(n, float2(-0.34, -0.94)), 0.0, 1.0);
        float bottomArc = clamp(dot(n, float2(0.32, 0.95)), 0.0, 1.0);
        float glint = 1.0 - smoothstep(0.0, 1.35 * density, abs(d + 0.95 * density));
        float glintStrength = (0.12 + 0.64 * topArc * topArc + 0.44 * bottomArc * bottomArc
                + 0.16 * n.x * n.x + fresnel * 0.55) * mix(0.80, 0.56, dark) * GLOSS;
        color = mix(color, half3(1.0), half(clamp(glint * glintStrength * lit, 0.0, 0.78)));

        float topSide = clamp(dot(n, float2(-0.28, -0.96)) * 0.5 + 0.5, 0.0, 1.0);
        float bottomSide = clamp(dot(n, float2(0.28, 0.96)), 0.0, 1.0);
        float sheen = (1.0 - smoothstep(0.0, 4.2 * density, -d))
                * (0.10 + 0.34 * topSide + 0.24 * bottomSide + fresnel * 0.45) * mix(0.18, 0.12, dark);
        float caustic = bottomArc * bottomArc * fresnel * mix(0.28, 0.18, dark);
        color = mix(color, half3(0.98, 0.99, 1.0), half(clamp((sheen + caustic) * GLOSS * lit, 0.0, 0.28)));
    }
    return half4(clamp(color, half3(0.0), half3(1.0)), 1.0) * half(coverage);
}
"""

// An effect keeps the values the shader had as it was created, so every glass can share the one
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object LiquidGlassShader {
    val shader = RuntimeShader(LIQUID_GLASS_SHADER)
}

/** Whether glass over [backdrop] is drawn as liquid glass. */
@Composable
@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
internal fun isLiquidGlass(backdrop: GlassBackdrop? = LocalGlassBackdrop.current): Boolean =
    backdrop?.layer != null && ThemeTraitsDefaults.glassStyle() == GlassStyle.LIQUID

/** [border] of a surface filled by [glassFill], or none on liquid glass, whose edge catches light instead. */
@Composable
fun glassBorder(border: BorderStroke?, backdrop: GlassBackdrop? = LocalGlassBackdrop.current): BorderStroke? =
    border.takeUnless { isLiquidGlass(backdrop) }

/** The [glassFill] of clear glass, which bends what [backdrop] holds along the edge of [shape]. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun Modifier.liquidGlassFill(
    tint: Color,
    shape: Shape,
    backdrop: GlassBackdrop,
    density: GlassDensity,
    docked: ScreenEdge?,
    litEdge: Boolean
): Modifier {
    val page = MaterialTheme.colorScheme.background
    val blur = if (density.overControls) 0.dp else ThemeTraitsDefaults.liquidBlur(GlassBlurRadius)
    KeepRecorded(backdrop)
    val bent = rememberGraphicsLayer()
    val drawn = rememberGraphicsLayer()
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }

    return onGloballyPositioned { coordinates = it }
        .drawWithCache {
            val margin = ceil(EdgeMargin.toPx())
            val room = IntSize(ceil(size.width + margin * 2).toInt(), ceil(size.height + margin * 2).toInt())
            val effect = liquidGlassEffect(room, margin, tint, shape, density, blur, docked, litEdge).asComposeRenderEffect()
            onDrawBehind {
                bent.renderEffect = effect
                bent.record(size = room) {
                    drawRect(page)
                    translate(margin, margin) { drawBackdrop(backdrop, coordinates) }
                }
                // Where only a part of the window is redrawn, an effect gets no more than what is behind that part.
                // This layer keeps the glass whole, so its edge has something to bend in from outside of it
                drawn.compositingStrategy = CompositingStrategy.Offscreen
                drawn.record(size = room) { drawLayer(bent) }
                translate(-margin, -margin) { drawLayer(drawn) }
            }
        }
        .clip(shape)
}

/** The effect that turns a layer of [room], the glass with [margin] on every side, into the glass. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun CacheDrawScope.liquidGlassEffect(
    room: IntSize,
    margin: Float,
    tint: Color,
    shape: Shape,
    density: GlassDensity,
    blur: Dp,
    docked: ScreenEdge?,
    litEdge: Boolean
): RenderEffect {
    // Glass docked to an edge of the screen runs on past it, so that side is neither bent nor lit
    val height = if (docked != null) size.height * 2 else size.height
    val top = if (docked == ScreenEdge.TOP) margin - size.height else margin
    val corners = (shape.createOutline(size, layoutDirection, this) as? Outline.Rounded)?.roundRect
    val shorterSide = size.minDimension
    val pull = minOf(MagnificationShare, Magnification.toPx() / (shorterSide / 2))
    // The same distance both ways, however much longer one side is
    fun pullAlong(side: Float) = pull * minOf(1f, shorterSide * 1.45f / side)

    val shader = LiquidGlassShader.shader.apply {
        setFloatUniform("layerSize", room.width.toFloat(), room.height.toFloat())
        setFloatUniform("center", margin + size.width / 2, top + height / 2)
        setFloatUniform("halfSize", size.width / 2, height / 2)
        setFloatUniform(
            "radii",
            corners?.topLeftCornerRadius?.x ?: 0f,
            corners?.topRightCornerRadius?.x ?: 0f,
            corners?.bottomRightCornerRadius?.x ?: 0f,
            corners?.bottomLeftCornerRadius?.x ?: 0f
        )
        setFloatUniform("density", this@liquidGlassEffect.density)
        setFloatUniform("shift", minOf(EdgeShift.toPx(), shorterSide * EdgeShiftShare))
        setFloatUniform("band", minOf(EdgeBand.toPx(), shorterSide * EdgeBandShare))
        setFloatUniform("pull", pullAlong(size.width), pullAlong(height))
        setFloatUniform(
            "light",
            minOf(TopLight.toPx(), size.height * TopLightShare),
            minOf(BottomLight.toPx(), size.height * BottomLightShare)
        )
        setFloatUniform("openSides", if (docked != null) 1f else 0f)
        setFloatUniform("isDark", if (tint.isDarkBackground()) 1f else 0f)
        setFloatUniform("rim", if (litEdge) 1f else 0f)
        setFloatUniform("saturation", if (density.overControls) 1f else Saturation)
        setFloatUniform("tintAlpha", density.liquidTint)
        setFloatUniform("contrastTint", if (density.overControls) 0f else ContrastTint)
        setColorUniform("tint", tint.toArgb())
    }
    val glass = RenderEffect.createRuntimeShaderEffect(shader, "content")
    val radius = blur.toPx()
    if (radius <= 0f) return glass
    return RenderEffect.createChainEffect(glass, RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
}
