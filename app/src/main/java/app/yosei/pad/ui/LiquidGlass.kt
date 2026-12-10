package app.yosei.pad.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * Authentic iOS 26 Liquid Glass Outer Shadow (matching Kyant0/AndroidLiquidGlass ShadowModifier):
 * 1. Draws a soft Gaussian shadow (`BlurMaskFilter`) into an offscreen saveLayer at `(0, radius / 6)`.
 * 2. Punches out the exact shape interior with `PorterDuff.Mode.CLEAR` so ZERO dark shadow bleeds
 *    inside translucent glass buttons or panels — keeping glass crystal-clear and luminous!
 *
 * Performance: Uses `drawWithCache` to cache AndroidPaint, BlurMaskFilter, PorterDuffXfermode,
 * and RectF across frames (zero per-frame Skia/JVM allocations).
 */
fun Modifier.iosSoftShadow(
    cornerRadius: Dp = 26.dp,
    isCircle: Boolean = false,
    elevation: Dp = 24.dp,
    isDark: Boolean = false,
    shadowColor: Color? = null,
    alphaOverride: Float? = null
): Modifier = drawWithCache {
    if (elevation <= 0.dp) {
        return@drawWithCache onDrawBehind {}
    }
    val radiusPx = elevation.toPx().coerceIn(2f, 96f)
    val offsetY = radiusPx / 6f
    val cr = if (isCircle) minOf(size.width, size.height) / 2f else cornerRadius.toPx()

    val effectiveAlpha = alphaOverride ?: when {
        isDark -> 0.34f
        elevation >= 20.dp -> 0.11f  // Floating Liquid Glass sheets & menus (matches iOS Shadow.Default = 0.10f)
        elevation >= 12.dp -> 0.08f  // Home cards
        else -> 0.09f                // Circular glass buttons, "完成" capsule & segmented thumb
    }

    val baseColor = shadowColor ?: Color.Black
    val resolvedArgb = baseColor.copy(alpha = effectiveAlpha).toArgb()

    val pad = radiusPx * 2.4f
    val layerBounds = RectF(
        -pad,
        -pad,
        size.width + pad,
        size.height + pad + offsetY
    )
    val shadowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = resolvedArgb
        maskFilter = BlurMaskFilter(radiusPx, BlurMaskFilter.Blur.NORMAL)
    }
    val clearPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    onDrawBehind {
        drawIntoCanvas { canvas ->
            val fw = canvas.nativeCanvas
            val saveCount = fw.saveLayer(layerBounds, null)
            fw.drawRoundRect(
                0f,
                offsetY,
                size.width,
                size.height + offsetY,
                cr,
                cr,
                shadowPaint
            )
            fw.drawRoundRect(
                0f,
                0f,
                size.width,
                size.height,
                cr,
                cr,
                clearPaint
            )
            fw.restoreToCount(saveCount)
        }
    }
}

/**
 * Snapshot of the live Mac desktop TextureView (or Home view) plus its exact root-window bounds,
 * enabling real optical backdrop blur & AGSL spherical lens refraction inside every glass overlay.
 */
data class LiveBackdropSnapshot(
    val bitmap: ImageBitmap,
    val boundsInRoot: Rect,
    val version: Long = 0L
)

/**
 * Periodically samples a downscaled live frame (~1/4 resolution, ~1ms on GPU) from the active
 * TextureView ONLY while [active] is true (e.g., when a Liquid Glass panel/menu is open).
 *
 * Performance: Double-buffers two reusable ARGB_8888 bitmaps to eliminate ~7MB/s GC bitmap churn.
 */
@Composable
fun rememberLiveVideoBackdrop(
    textureView: TextureView?,
    videoBoundsInRoot: Rect,
    active: Boolean,
    refreshIntervalMs: Long = 140L
): LiveBackdropSnapshot? {
    var snapshot by remember { mutableStateOf<LiveBackdropSnapshot?>(null) }

    LaunchedEffect(textureView, active, videoBoundsInRoot) {
        if (!active || textureView == null || videoBoundsInRoot.width <= 0f || videoBoundsInRoot.height <= 0f) {
            if (!active) snapshot = null
            return@LaunchedEffect
        }
        var bufA: Bitmap? = null
        var bufB: Bitmap? = null
        var imgA: ImageBitmap? = null
        var imgB: ImageBitmap? = null
        var allocW = 0
        var allocH = 0
        var useA = true
        var frameVersion = 0L

        while (isActive) {
            if (textureView.isAvailable && textureView.width > 0 && textureView.height > 0) {
                try {
                    val sampleW = (textureView.width / 4).coerceIn(240, 640)
                    val sampleH = (textureView.height / 4).coerceIn(150, 400)
                    if (sampleW != allocW || sampleH != allocH || bufA == null || bufB == null) {
                        bufA = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                        bufB = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888)
                        imgA = bufA.asImageBitmap()
                        imgB = bufB.asImageBitmap()
                        allocW = sampleW
                        allocH = sampleH
                    }
                    val targetBmp = if (useA) bufA!! else bufB!!
                    val targetImg = if (useA) imgA!! else imgB!!
                    val captured = textureView.getBitmap(targetBmp)
                    if (captured != null) {
                        frameVersion++
                        snapshot = LiveBackdropSnapshot(targetImg, videoBoundsInRoot, frameVersion)
                        useA = !useA
                    }
                } catch (_: Exception) {
                }
            }
            delay(refreshIntervalMs)
        }
    }
    return snapshot
}

/**
 * AGSL Rounded-Rect SDF + Spherical Meniscus Refraction + Spectral Dispersion Shader (API 33+),
 * modeled on Apple iOS 26 Liquid Glass / Kyant0/AndroidLiquidGlass optics:
 * - Spherical quarter-circle edge profile: circleMap(x) = 1.0 - sqrt(1.0 - x^2)
 * - Quadrant-weighted spectral dispersion along curved bezel corners
 * - Apple UIVisualEffectView vibrancy saturation lift
 */
private const val LIQUID_GLASS_LENS_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float cornerRadius;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float chromaticAberration;
uniform float saturation;

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, float2(0.0001)));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

float circleMap(float x) {
    float c = clamp(x, 0.0, 1.0);
    return 1.0 - sqrt(max(0.0, 1.0 - c * c));
}

half3 applyVibrancy(half3 c, float sat) {
    half luma = dot(c, half3(0.2126, 0.7152, 0.0722));
    return clamp(mix(half3(luma), c, half(sat)), half3(0.0), half3(1.0));
}

half4 main(float2 coord) {
    float2 halfSize = resolution * 0.5;
    float2 centered = coord - halfSize;
    float radius = min(cornerRadius, min(halfSize.x, halfSize.y));

    float sd = sdRoundedRect(centered, halfSize, radius);
    if (-sd >= refractionHeight) {
        half4 base = content.eval(coord);
        return half4(applyVibrancy(base.rgb, saturation), base.a);
    }

    float clampedSd = min(sd, 0.0);
    float edgeT = clamp(1.0 - (-clampedSd / max(refractionHeight, 1.0)), 0.0, 1.0);
    float d = circleMap(edgeT) * refractionAmount;

    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 nCenter = length(centered) > 0.001 ? normalize(centered) : float2(0.0);
    float2 grad = normalize(gradSdRoundedRect(centered, halfSize, gradRadius) + 0.15 * nCenter);

    float2 refracted = clamp(coord - d * grad, float2(1.0), resolution - float2(1.0));
    float dispScale = chromaticAberration * ((centered.x * centered.y) / max(halfSize.x * halfSize.y, 1.0));
    float2 disp = d * grad * dispScale;

    half4 cR = content.eval(clamp(refracted + disp, float2(1.0), resolution - float2(1.0)));
    half4 cG = content.eval(refracted);
    half4 cB = content.eval(clamp(refracted - disp, float2(1.0), resolution - float2(1.0)));

    half3 rgb = applyVibrancy(half3(cR.r, cG.g, cB.b), saturation);
    return half4(rgb, cG.a);
}
"""

/**
 * AGSL 45° SDF Specular Rim Highlight Shader (matching Kyant0/AndroidLiquidGlass DefaultHighlightShaderString):
 * Renders a razor-fine directional specular rim glow that peaks naturally on the 45° top-left and
 * bottom-right glass curvature and fades seamlessly along perpendicular edges.
 */
private const val LIQUID_GLASS_HIGHLIGHT_AGSL = """
uniform float2 resolution;
uniform float cornerRadius;
uniform float angle;
uniform float falloff;
uniform float alpha;

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, float2(0.0001)));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

half4 main(float2 coord) {
    float2 halfSize = resolution * 0.5;
    float2 centered = coord - halfSize;
    float radius = min(cornerRadius, min(halfSize.x, halfSize.y));
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = gradSdRoundedRect(centered, halfSize, gradRadius);
    float2 lightDir = float2(cos(angle), sin(angle));
    float d = dot(grad, lightDir);
    float intensity = pow(abs(d), falloff);
    return half4(1.0, 1.0, 1.0, 1.0) * half(intensity * alpha);
}
"""

private const val HIGHLIGHT_ANGLE_RAD = (45.0 * PI / 180.0).toFloat()

/**
 * True iOS 26 Liquid Glass container combining:
 * 1. Knockout outer Gaussian shadow (`iosSoftShadow` with `BlendMode.Clear` interior punch-out)
 * 2. Real GPU-blurred & AGSL spherical-meniscus refracted live background (when [backdrop] is provided)
 * 3. Translucent milky glass veil
 * 4. Razor-fine 45° SDF additive specular rim highlight (`BlendMode.Plus`)
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 30.dp,
    isCircle: Boolean = false,
    backdrop: LiveBackdropSnapshot? = null,
    blurRadius: Dp = 26.dp,
    tintAlpha: Float = 0.52f,
    refractionPx: Float = 18f,
    dispersionPx: Float = 0.25f,
    shadowElevation: Dp = 24.dp,
    highlightAlpha: Float = 0.58f,
    tintOverride: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalYoseiPalette.current
    val density = LocalDensity.current
    val shape = remember(isCircle, cornerRadius) {
        if (isCircle) CircleShape else RoundedCornerShape(cornerRadius)
    }
    var myBounds by remember { mutableStateOf(Rect.Zero) }

    val baseTint = tintOverride ?: if (palette.isDark) Color(0xFF1E1E24) else Color.White
    val cornerPx = with(density) { cornerRadius.toPx() }
    val blurPx = with(density) { blurRadius.toPx() }

    val satColorFilter = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.42f) })
    }

    val clickableMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                val next = coords.boundsInRoot()
                if (next != myBounds) myBounds = next
            }
            .iosSoftShadow(
                cornerRadius = cornerRadius,
                isCircle = isCircle,
                elevation = shadowElevation,
                isDark = palette.isDark
            )
            .clip(shape)
            .then(clickableMod)
    ) {
        // LAYER 1: Real GPU-blurred + spherical meniscus AGSL refracted live backdrop
        if (backdrop != null && myBounds.width > 1f && myBounds.height > 1f &&
            backdrop.boundsInRoot.width > 1f && backdrop.boundsInRoot.height > 1f
        ) {
            val renderEffectModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val wPx = myBounds.width
                val hPx = myBounds.height
                val effCorner = if (isCircle) minOf(wPx, hPx) * 0.5f else cornerPx
                val refHeight = (minOf(wPx, hPx) * 0.16f).coerceIn(14f, 44f)
                val effect = remember(wPx, hPx, effCorner, blurPx, refHeight, refractionPx, dispersionPx) {
                    try {
                        val blur = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                        val shader = RuntimeShader(LIQUID_GLASS_LENS_AGSL).apply {
                            setFloatUniform("resolution", wPx, hPx)
                            setFloatUniform("cornerRadius", effCorner)
                            setFloatUniform("refractionHeight", refHeight)
                            setFloatUniform("refractionAmount", refractionPx)
                            setFloatUniform("chromaticAberration", dispersionPx)
                            setFloatUniform("saturation", 1.48f)
                        }
                        val lens = RenderEffect.createRuntimeShaderEffect(shader, "content")
                        RenderEffect.createChainEffect(lens, blur).asComposeRenderEffect()
                    } catch (_: Exception) {
                        RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP).asComposeRenderEffect()
                    }
                }
                Modifier.graphicsLayer {
                    renderEffect = effect
                    clip = true
                }
            } else {
                Modifier.blur(blurRadius)
            }

            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .then(renderEffectModifier)
            ) {
                val bg = backdrop.boundsInRoot
                val bmp = backdrop.bitmap
                val scaleX = bmp.width / bg.width
                val scaleY = bmp.height / bg.height

                val pad = 32f
                val srcLeft = ((myBounds.left - bg.left - pad) * scaleX).roundToInt().coerceIn(0, bmp.width - 1)
                val srcTop = ((myBounds.top - bg.top - pad) * scaleY).roundToInt().coerceIn(0, bmp.height - 1)
                val srcRight = ((myBounds.right - bg.left + pad) * scaleX).roundToInt().coerceIn(srcLeft + 1, bmp.width)
                val srcBottom = ((myBounds.bottom - bg.top + pad) * scaleY).roundToInt().coerceIn(srcTop + 1, bmp.height)

                drawImage(
                    image = bmp,
                    srcOffset = IntOffset(srcLeft, srcTop),
                    srcSize = IntSize(srcRight - srcLeft, srcBottom - srcTop),
                    dstOffset = IntOffset((-pad).roundToInt(), (-pad).roundToInt()),
                    dstSize = IntSize((size.width + pad * 2f).roundToInt(), (size.height + pad * 2f).roundToInt()),
                    colorFilter = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) satColorFilter else null
                )
            }
        }

        // LAYER 2: Translucent glass surface veil (cached Brush)
        val effectiveAlpha = if (backdrop != null) tintAlpha else (tintAlpha + 0.24f).coerceAtMost(0.94f)
        val veilBrush = remember(baseTint, effectiveAlpha) {
            Brush.verticalGradient(
                colors = listOf(
                    baseTint.copy(alpha = (effectiveAlpha - 0.10f).coerceAtLeast(0.16f)),
                    baseTint.copy(alpha = (effectiveAlpha + 0.05f).coerceAtMost(0.95f)),
                    baseTint.copy(alpha = effectiveAlpha)
                )
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(veilBrush)
        )

        // LAYER 3: Razor-fine 45° SDF additive specular rim highlight (cached shader, paint & sheen brush)
        val cachedHighlightShader = remember {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { RuntimeShader(LIQUID_GLASS_HIGHLIGHT_AGSL) }.getOrNull()
            } else null
        }
        val rimStrokePx = with(density) { 1.0.dp.toPx() }
        val cachedHighlightPaint = remember(cachedHighlightShader, rimStrokePx) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && cachedHighlightShader != null) {
                AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.STROKE
                    strokeWidth = rimStrokePx * 1.4f
                    shader = cachedHighlightShader
                    maskFilter = BlurMaskFilter(rimStrokePx * 0.55f, BlurMaskFilter.Blur.NORMAL)
                }
            } else null
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val cr = if (isCircle) minOf(size.width, size.height) / 2f else cornerRadius.toPx()
                    val crObj = CornerRadius(cr, cr)
                    val sheenBrush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (palette.isDark) 0.12f else 0.30f),
                            Color.Transparent
                        ),
                        startY = 0f,
                        endY = minOf(size.height * 0.34f, 84.dp.toPx())
                    )
                    val fallbackRimBrush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (palette.isDark) highlightAlpha * 0.55f else highlightAlpha),
                            Color.White.copy(alpha = 0.06f),
                            Color.White.copy(alpha = if (palette.isDark) highlightAlpha * 0.35f else highlightAlpha * 0.72f)
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    )
                    val fallbackStroke = Stroke(width = rimStrokePx)
                    val fallbackTopLeft = Offset(rimStrokePx * 0.5f, rimStrokePx * 0.5f)
                    val fallbackSize = Size(size.width - rimStrokePx, size.height - rimStrokePx)
                    val fallbackCr = CornerRadius((cr - rimStrokePx * 0.5f).coerceAtLeast(0f))

                    onDrawBehind {
                        drawRoundRect(brush = sheenBrush, cornerRadius = crObj)

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && cachedHighlightShader != null && cachedHighlightPaint != null) {
                            try {
                                cachedHighlightShader.setFloatUniform("resolution", size.width, size.height)
                                cachedHighlightShader.setFloatUniform("cornerRadius", cr)
                                cachedHighlightShader.setFloatUniform("angle", HIGHLIGHT_ANGLE_RAD)
                                cachedHighlightShader.setFloatUniform("falloff", 1.1f)
                                cachedHighlightShader.setFloatUniform("alpha", if (palette.isDark) highlightAlpha * 0.65f else highlightAlpha)
                                drawIntoCanvas { canvas ->
                                    canvas.nativeCanvas.drawRoundRect(
                                        rimStrokePx * 0.5f,
                                        rimStrokePx * 0.5f,
                                        size.width - rimStrokePx * 0.5f,
                                        size.height - rimStrokePx * 0.5f,
                                        cr,
                                        cr,
                                        cachedHighlightPaint
                                    )
                                }
                            } catch (_: Exception) {
                                drawRoundRect(
                                    brush = fallbackRimBrush,
                                    topLeft = fallbackTopLeft,
                                    size = fallbackSize,
                                    cornerRadius = fallbackCr,
                                    style = fallbackStroke,
                                    blendMode = BlendMode.Plus
                                )
                            }
                        } else {
                            drawRoundRect(
                                brush = fallbackRimBrush,
                                topLeft = fallbackTopLeft,
                                size = fallbackSize,
                                cornerRadius = fallbackCr,
                                style = fallbackStroke,
                                blendMode = BlendMode.Plus
                            )
                        }
                    }
                }
        )

        // LAYER 4: Foreground content
        content()
    }
}

/**
 * Nested translucent Liquid Glass control placed INSIDE a LiquidGlassSurface
 * (e.g., "完成" capsule, 4 circular session actions, "菜单栏"/"程序坞", "将窗口移到这里").
 * Uses `iosSoftShadow` with `BlendMode.Clear` interior knockout so ZERO dark gray bleeds through the button!
 */
@Composable
fun NestedLiquidGlass(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    isCircle: Boolean = false,
    fillColor: Color? = null,
    highlighted: Boolean = false,
    showSpecularRim: Boolean = true,
    softShadowDp: Dp = 0.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalYoseiPalette.current
    val shape = remember(isCircle, cornerRadius) {
        if (isCircle) CircleShape else RoundedCornerShape(cornerRadius)
    }
    val bg = fillColor ?: when {
        highlighted -> palette.accent.copy(alpha = 0.90f)
        palette.isDark -> Color.White.copy(alpha = 0.11f)
        else -> Color.White.copy(alpha = 0.34f)
    }

    val clickableMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    Box(
        modifier = modifier
            .then(
                if (softShadowDp > 0.dp) {
                    Modifier.iosSoftShadow(
                        cornerRadius = cornerRadius,
                        isCircle = isCircle,
                        elevation = softShadowDp,
                        isDark = palette.isDark
                    )
                } else Modifier
            )
            .clip(shape)
            .background(bg)
            .then(clickableMod)
    ) {
        if (showSpecularRim) {
            val density = LocalDensity.current
            val nestedShader = remember {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching { RuntimeShader(LIQUID_GLASS_HIGHLIGHT_AGSL) }.getOrNull()
                } else null
            }
            val nestedRimStrokePx = with(density) { 0.75.dp.toPx() }
            val nestedPaint = remember(nestedShader, nestedRimStrokePx) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && nestedShader != null) {
                    AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                        style = AndroidPaint.Style.STROKE
                        strokeWidth = nestedRimStrokePx * 1.4f
                        shader = nestedShader
                        maskFilter = BlurMaskFilter(nestedRimStrokePx * 0.45f, BlurMaskFilter.Blur.NORMAL)
                    }
                } else null
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val cr = if (isCircle) minOf(size.width, size.height) / 2f else cornerRadius.toPx()
                        val fallbackRimBrush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (palette.isDark) 0.55f * 0.55f else 0.55f),
                                Color.White.copy(alpha = 0.06f),
                                Color.White.copy(alpha = if (palette.isDark) 0.55f * 0.35f else 0.55f * 0.72f)
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height)
                        )
                        val fallbackStroke = Stroke(width = nestedRimStrokePx)
                        val fallbackTopLeft = Offset(nestedRimStrokePx * 0.5f, nestedRimStrokePx * 0.5f)
                        val fallbackSize = Size(size.width - nestedRimStrokePx, size.height - nestedRimStrokePx)
                        val fallbackCr = CornerRadius((cr - nestedRimStrokePx * 0.5f).coerceAtLeast(0f))

                        onDrawBehind {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && nestedShader != null && nestedPaint != null) {
                                try {
                                    nestedShader.setFloatUniform("resolution", size.width, size.height)
                                    nestedShader.setFloatUniform("cornerRadius", cr)
                                    nestedShader.setFloatUniform("angle", HIGHLIGHT_ANGLE_RAD)
                                    nestedShader.setFloatUniform("falloff", 1.1f)
                                    nestedShader.setFloatUniform("alpha", if (palette.isDark) 0.34f else 0.72f)
                                    drawIntoCanvas { canvas ->
                                        canvas.nativeCanvas.drawRoundRect(
                                            nestedRimStrokePx * 0.5f,
                                            nestedRimStrokePx * 0.5f,
                                            size.width - nestedRimStrokePx * 0.5f,
                                            size.height - nestedRimStrokePx * 0.5f,
                                            cr,
                                            cr,
                                            nestedPaint
                                        )
                                    }
                                } catch (_: Exception) {
                                    drawRoundRect(
                                        brush = fallbackRimBrush,
                                        topLeft = fallbackTopLeft,
                                        size = fallbackSize,
                                        cornerRadius = fallbackCr,
                                        style = fallbackStroke,
                                        blendMode = BlendMode.Plus
                                    )
                                }
                            } else {
                                drawRoundRect(
                                    brush = fallbackRimBrush,
                                    topLeft = fallbackTopLeft,
                                    size = fallbackSize,
                                    cornerRadius = fallbackCr,
                                    style = fallbackStroke,
                                    blendMode = BlendMode.Plus
                                )
                            }
                        }
                    }
            )
        }
        content()
    }
}
