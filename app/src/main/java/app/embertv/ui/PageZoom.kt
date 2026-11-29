package app.embertv.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Films and series open like the Apple TV app on phones: the page grows out of the poster that was
 * picked, the poster melting into it as it fills the screen, while what was behind dims. Then the
 * artwork settles and the words rise into place. Back lets the page sink away. (The TV opens pages
 * straight away: a Fire Stick can't build a page and animate it at once without feeling slow.)
 *
 * Kept quick on a Fire Stick: it starts the moment the new page has been drawn once, runs about a
 * third of a second, the poster comes from memory rather than loading again, and what's behind is
 * dimmed with a plain shade rather than faded (fading a whole screen is costly).
 */

/** Where a poster was on screen when it was picked, so its page can grow out of it. */
class OpenFrom(val bounds: Rect, val image: String, val title: String, val at: Long = System.currentTimeMillis())

/** How far a page is through opening (0 to 1), for its parts to rise in; null when it isn't opening. */
val LocalPageEntrance = staticCompositionLocalOf<(() -> Float)?> { null }

/** Quick to leave, gentle to land, like Apple's zoom. */
private val ZoomEasing = CubicBezierEasing(0.2f, 0.85f, 0.22f, 1f)

/** The page growing to fill the screen. */
private const val ZOOM_MS = 360

/** The whole opening, words rising in included. */
private const val OPEN_MS = 520

/** Without a poster to grow from, the page fades up over this. */
private const val FADE_MS = 220

/** What's behind stays put (dimmed) until the page has surely covered it. */
private const val HOLD_MS = 650

/** Behind a fade, it only needs to stay as long as the fade. */
private const val FADE_HOLD_MS = 380

internal fun isPage(s: Screen) = s is Screen.MovieDetail || s is Screen.SeriesDetail

/**
 * A page opening: it animates itself (see [PageHost]); what's behind just stays until it's covered,
 * for the whole zoom with [hold], or just the quick fade without.
 */
internal fun pageOpening(hold: Boolean): ContentTransform =
    EnterTransition.None togetherWith scaleOut(tween(1, delayMillis = if (hold) HOLD_MS else FADE_HOLD_MS), targetScale = 0.999f)

/**
 * Going back from a page: what was behind is there at once, and the page sinks away on top of it,
 * after a beat for what's behind to be built and drawn.
 */
internal fun pageClosing(): ContentTransform =
    (EnterTransition.None togetherWith
        (fadeOut(tween(200, delayMillis = 60)) + scaleOut(tween(240, delayMillis = 60, easing = ZoomEasing), targetScale = 0.95f)))
        .apply { targetContentZIndex = -1f }

/**
 * Hosts a film or series page. When it's [opening] from a poster ([from]), it starts as that
 * poster's rounded rectangle and grows to the whole screen, the poster fading into the page as it
 * goes. Without one, with [fadeUp], it fades up over what's behind.
 */
@Composable
internal fun PageHost(from: OpenFrom?, opening: Boolean, fadeUp: Boolean, content: @Composable () -> Unit) {
    val clock = remember { Animatable(if (opening) 0f else 1f) }
    LaunchedEffect(Unit) {
        // Starts from the frame after the page is first drawn, so building it doesn't make it jump.
        if (clock.value < 1f) clock.animateTo(1f, tween(OPEN_MS, easing = LinearEasing))
    }
    val entrance: (() -> Float)? = remember(opening) { if (opening) ({ clock.value }) else null }
    val grow = { ZoomEasing.transform(min(1f, clock.value * OPEN_MS / ZOOM_MS)) }

    if (!opening || from == null) {
        Box(
            if (opening && fadeUp) {
                Modifier.fillMaxSize().graphicsLayer {
                    alpha = FastOutSlowInEasing.transform(min(1f, clock.value * OPEN_MS / FADE_MS))
                    // Fades each thing drawn rather than the whole screen at once: far lighter.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
            } else {
                Modifier.fillMaxSize()
            }
        ) {
            CompositionLocalProvider(LocalPageEntrance provides entrance) { content() }
        }
        return
    }
    val b = from.bounds
    val density = LocalDensity.current
    val corner = with(density) { 16.dp.toPx() }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            // What's behind dims as the page grows over it.
            .drawBehind { drawRect(Color.Black.copy(alpha = 0.6f * grow())) }
    ) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val full = Rect(0f, 0f, w, h)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = grow()
                    shape = RoundRectShape(lerpRect(b, full, t), corner * (1f - t))
                    clip = t < 1f
                }
        ) {
            // The page, scaled so it always covers the growing window, centred on it.
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = grow()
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
            if (b.width > 0f && b.height > 0f) {
                Box(
                    Modifier
                        .offset { IntOffset(b.left.roundToInt(), b.top.roundToInt()) }
                        .size(with(density) { b.width.toDp() }, with(density) { b.height.toDp() })
                        .graphicsLayer {
                            val r = lerpRect(b, full, grow())
                            val k = max(r.width / b.width, r.height / b.height)
                            scaleX = k
                            scaleY = k
                            translationX = r.center.x - b.center.x
                            translationY = r.center.y - b.center.y
                            alpha = 1f - (clock.value * OPEN_MS / 160f).coerceIn(0f, 1f)
                        }
                ) {
                    Placeholder(from.title, Modifier.fillMaxSize(), fontSizeSp = 34)
                    NetImage(from.image, Modifier.fillMaxSize())
                }
            }
        }
    }
}

/**
 * Part of a page that rises into place as the page opens; higher [order]s follow a beat behind.
 * It's only drawn moving: its place on the page stays put, so the TV's focus scrolling isn't thrown.
 */
@Composable
fun Modifier.riseIn(order: Int = 0): Modifier {
    val entrance = LocalPageEntrance.current ?: return this
    val lift = with(LocalDensity.current) { 24.dp.toPx() }
    val start = 0.22f + 0.08f * order
    val progress = { FastOutSlowInEasing.transform(((entrance() - start) / 0.45f).coerceIn(0f, 1f)) }
    return this
        .drawWithContent { translate(top = (1f - progress()) * lift) { this@drawWithContent.drawContent() } }
        .graphicsLayer {
            alpha = progress()
            compositingStrategy = CompositingStrategy.ModulateAlpha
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
