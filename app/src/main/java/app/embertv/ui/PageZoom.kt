package app.embertv.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Films and series open like the Apple TV app: the page grows out of the poster that was picked,
 * the poster melting into it as it fills the screen, while what was behind steps back and dims.
 * Then the artwork settles and the words rise into place. Back lets the page sink away.
 */

/** Where a poster was on screen when it was picked, so its page can grow out of it. */
class OpenFrom(val bounds: Rect, val image: String, val at: Long = System.currentTimeMillis())

/** How far a page is through opening (0 to 1), for its parts to rise in; null when it isn't opening. */
val LocalPageEntrance = staticCompositionLocalOf<(() -> Float)?> { null }

/** Quick to leave, gentle to land, like Apple's zoom. */
private val ZoomEasing = CubicBezierEasing(0.2f, 0.85f, 0.22f, 1f)
private const val ZOOM_MS = 480
private const val RISE_MS = 700
private const val CLOSE_MS = 320

internal fun isPage(s: Screen) = s is Screen.MovieDetail || s is Screen.SeriesDetail

/** A page opening: it grows out of its poster (or fades up, without one), and what's behind steps back. */
internal fun pageOpening(zoomed: Boolean): ContentTransform =
    if (zoomed) {
        EnterTransition.None togetherWith
            (scaleOut(tween(ZOOM_MS, easing = ZoomEasing), targetScale = 0.94f) + fadeOut(tween(ZOOM_MS), targetAlpha = 0.35f))
    } else {
        fadeIn(tween(280)) togetherWith
            (scaleOut(tween(380, easing = ZoomEasing), targetScale = 0.96f) + fadeOut(tween(320)))
    }

/** Going back from a page: it sinks away on top, and what was behind comes forward again. */
internal fun pageClosing(): ContentTransform =
    ((fadeIn(tween(CLOSE_MS), initialAlpha = 0.4f) + scaleIn(tween(CLOSE_MS + 60, easing = ZoomEasing), initialScale = 0.94f)) togetherWith
        (fadeOut(tween(CLOSE_MS - 40)) + scaleOut(tween(CLOSE_MS, easing = ZoomEasing), targetScale = 0.92f)))
        .apply { targetContentZIndex = -1f }

/**
 * Hosts a film or series page. When it's [opening] from a poster ([from]), it starts as that poster's
 * rounded rectangle and grows to the whole screen, the poster fading into the page as it goes.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun AnimatedVisibilityScope.PageHost(from: OpenFrom?, opening: Boolean, content: @Composable () -> Unit) {
    val zoom = opening && from != null
    val grow by transition.animateFloat(
        transitionSpec = { tween(ZOOM_MS, easing = ZoomEasing) },
        label = "page grow",
    ) { if (it == EnterExitState.PreEnter && zoom) 0f else 1f }
    val rise by transition.animateFloat(
        transitionSpec = { tween(RISE_MS, easing = LinearEasing) },
        label = "page rise",
    ) { if (it == EnterExitState.PreEnter && opening) 0f else 1f }
    val entrance: (() -> Float)? = remember(opening) { if (opening) ({ rise }) else null }

    if (!zoom || from == null) {
        CompositionLocalProvider(LocalPageEntrance provides entrance) { content() }
        return
    }
    val b = from.bounds
    val density = LocalDensity.current
    val corner = with(density) { 16.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val full = Rect(0f, 0f, w, h)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = grow
                    shape = RoundRectShape(lerpRect(b, full, t), corner * (1f - t))
                    clip = t < 1f
                }
        ) {
            // The page, scaled so it always covers the growing window, centred on it.
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = grow
                        if (w > 0f && h > 0f) {
                            val s0 = max(b.width / w, b.height / h).coerceIn(0.05f, 1f)
                            val s = mix(s0, 1f, t)
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = s
                            scaleY = s
                            translationX = mix(b.center.x, w / 2f, t) - s * w / 2f
                            translationY = mix(b.center.y, h / 2f, t) - s * h / 2f
                        }
                    }
            ) {
                CompositionLocalProvider(LocalPageEntrance provides entrance) { content() }
            }
            // The poster itself, filling the window as it grows and melting into the page.
            if (from.image.isNotBlank() && b.width > 0f && b.height > 0f) {
                Box(
                    Modifier
                        .offset { IntOffset(b.left.roundToInt(), b.top.roundToInt()) }
                        .size(with(density) { b.width.toDp() }, with(density) { b.height.toDp() })
                        .graphicsLayer {
                            val r = lerpRect(b, full, grow)
                            val k = max(r.width / b.width, r.height / b.height)
                            scaleX = k
                            scaleY = k
                            translationX = r.center.x - b.center.x
                            translationY = r.center.y - b.center.y
                            alpha = 1f - (rise / 0.32f).coerceIn(0f, 1f)
                        }
                ) {
                    NetImage(from.image, Modifier.fillMaxSize())
                }
            }
        }
    }
}

/** Part of a page that rises into place as the page opens; higher [order]s follow a beat behind. */
@Composable
fun Modifier.riseIn(order: Int = 0): Modifier {
    val entrance = LocalPageEntrance.current ?: return this
    val lift = with(LocalDensity.current) { 26.dp.toPx() }
    return this.graphicsLayer {
        val start = 0.3f + 0.09f * order
        val t = FastOutSlowInEasing.transform(((entrance() - start) / 0.42f).coerceIn(0f, 1f))
        alpha = t
        translationY = (1f - t) * lift
    }
}

/** A page's artwork, settling from a little larger as the page opens. */
@Composable
fun Modifier.settleIn(): Modifier {
    val entrance = LocalPageEntrance.current ?: return this
    return this.graphicsLayer {
        val t = FastOutSlowInEasing.transform(entrance().coerceIn(0f, 1f))
        val k = 1.07f - 0.07f * t
        scaleX = k
        scaleY = k
    }
}

private class RoundRectShape(private val r: Rect, private val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(r, CornerRadius(corner, corner)))
}

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun lerpRect(a: Rect, b: Rect, t: Float) =
    Rect(mix(a.left, b.left, t), mix(a.top, b.top, t), mix(a.right, b.right, t), mix(a.bottom, b.bottom, t))
