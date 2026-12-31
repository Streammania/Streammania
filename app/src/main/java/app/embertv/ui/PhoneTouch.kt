package app.embertv.ui

import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// How the phone app moves and feels to touch, the iPhone way. TVs keep what they had.

// ---------------- Sheets ----------------

/** Whether this is inside a phone's sheet, so its window leaves by sliding down (see DialogBackdropBlur). */
val LocalInSheet = compositionLocalOf { false }

/**
 * A pop-up. On a TV, a card in the middle, as before. On a phone, a sheet that slides up from the
 * bottom with a small handle: swipe it down, tap outside it or press Back to close it. The content
 * draws its own glass card either way.
 */
@Composable
fun SheetDialog(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) {
    if (LocalIsTv.current) {
        Dialog(onDismissRequest, properties) { content() }
        return
    }
    Dialog(
        onDismissRequest,
        DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        CompositionLocalProvider(LocalInSheet provides true) { PhoneSheet(onDismissRequest, content) }
    }
}

/** How far down a sheet has been pulled, and what happens when it's let go. */
private class SheetPull(private val scope: CoroutineScope, private val flick: Float) : NestedScrollConnection {
    var pulled by mutableFloatStateOf(0f)
    var height by mutableIntStateOf(0)
    var close: () -> Unit = {}
    private var moving: Job? = null

    fun by(dy: Float) {
        moving?.cancel()
        pulled = (pulled + dy).coerceAtLeast(0f)
    }

    /** Past a third of the way, or flicked: it closes. Otherwise it springs back up. */
    fun letGo(speed: Float) {
        moving?.cancel()
        moving = scope.launch {
            if (pulled > 0f && speed > -flick && (pulled > height / 3f || speed > flick)) {
                to(height * 1.2f, tween(170))
                close()
                // Still here (an update that's downloading can't be closed): back up it comes.
                delay(120)
            }
            to(0f, spring(0.85f, 420f))
        }
    }

    private suspend fun to(target: Float, spec: AnimationSpec<Float>) = animate(pulled, target, animationSpec = spec) { v, _ -> pulled = v.coerceAtLeast(0f) }

    // A list inside scrolls as usual; pulling down once it's at its top moves the sheet.
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || pulled <= 0f || available.y >= 0f) return Offset.Zero
        val used = maxOf(available.y, -pulled)
        by(used)
        return Offset(0f, used)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
        by(available.y)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (pulled <= 0f) return Velocity.Zero
        letGo(available.y)
        return available
    }
}

@Composable
private fun PhoneSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val view = LocalView.current
    SideEffect { (view.parent as? DialogWindowProvider)?.window?.setGravity(Gravity.BOTTOM) }
    val scope = rememberCoroutineScope()
    val flick = with(LocalDensity.current) { 700.dp.toPx() }
    val pull = remember { SheetPull(scope, flick) }
    val dismiss by rememberUpdatedState(onDismiss)
    pull.close = { dismiss() }
    val risen = remember { Animatable(0f) }
    LaunchedEffect(Unit) { risen.animateTo(1f, spring(dampingRatio = 0.88f, stiffness = 380f)) }
    Box(Modifier.fillMaxSize()) {
        // Everywhere that isn't the sheet closes it.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(8.dp)
                .onSizeChanged { pull.height = it.height }
                .graphicsLayer { translationY = pull.pulled + (1f - risen.value) * (size.height + 80.dp.toPx()) }
                .nestedScroll(pull)
                .draggable(
                    rememberDraggableState { pull.by(it) },
                    Orientation.Vertical,
                    onDragStopped = { speed -> pull.letGo(speed) },
                ),
        ) {
            content()
            // The handle: this can be pulled down.
            Box(Modifier.align(Alignment.TopCenter).padding(top = 7.dp).size(36.dp, 5.dp).clip(CircleShape).background(Color(0x66FFFFFF)))
        }
    }
}

// ---------------- Touch ----------------

/** The small tick a phone gives when a switch flips. */
fun switchTick(view: View) {
    view.performHapticFeedback(if (android.os.Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK)
}

/** Shrinks a touch while pressed. Goes before the button's background, so all of it shrinks. */
fun Modifier.pressShrink(interaction: MutableInteractionSource, to: Float = 0.93f): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) to else 1f, spring(0.7f, 700f), label = "press")
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** An iPhone switch in Streammania's white: on is a white track with a dark knob. */
@Composable
fun GlassSwitch(on: Boolean) {
    val track by animateColorAsState(if (on) Color.White else Color(0x3DFFFFFF), tween(180), label = "track")
    val knob by animateColorAsState(if (on) Color(0xFF1B1B21) else Color.White, tween(180), label = "knob")
    val x by animateDpAsState(if (on) 22.dp else 2.dp, spring(0.75f, 600f), label = "x")
    Box(Modifier.size(51.dp, 31.dp).clip(CircleShape).background(track)) {
        Box(Modifier.offset(x = x, y = 2.dp).size(27.dp).clip(CircleShape).background(knob))
    }
}

/** Rows one under another with a hairline between them, as in iPhone lists. */
@Composable
fun LinedColumn(modifier: Modifier = Modifier, inset: Int = 16, content: @Composable ColumnScope.() -> Unit) {
    var tops by remember { mutableStateOf(emptyList<Int>()) }
    val stack = remember {
        object : Arrangement.Vertical {
            override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
                var y = 0
                for (i in sizes.indices) {
                    outPositions[i] = y
                    y += sizes[i]
                }
                val now = outPositions.toList()
                if (now != tops) tops = now
            }
        }
    }
    Column(
        modifier.drawWithContent {
            drawContent()
            for (i in 1 until tops.size) drawRect(Color(0x1FFFFFFF), Offset(inset.dp.toPx(), tops[i].toFloat()), androidx.compose.ui.geometry.Size(size.width - inset.dp.toPx(), 0.7.dp.toPx()))
        },
        verticalArrangement = stack,
        content = content,
    )
}

// ---------------- Rows ----------------

/** A sideways row of tiles. On a phone it comes to rest with a tile lined up at the edge. */
@Composable
fun Shelf(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    content: LazyListScope.() -> Unit,
) {
    val state = rememberLazyListState()
    LazyRow(
        modifier = modifier,
        state = state,
        contentPadding = contentPadding,
        horizontalArrangement = horizontalArrangement,
        flingBehavior = if (LocalIsTv.current) ScrollableDefaults.flingBehavior() else rememberSnapFlingBehavior(state, SnapPosition.Start),
        content = content,
    )
}

/** Runs [scroll] when the tab you're already on is tapped, to go back to the top. */
@Composable
fun OnTabTappedAgain(vm: AppViewModel, scroll: suspend () -> Unit) {
    val before = remember { vm.tabTappedAgain }
    val latest by rememberUpdatedState(scroll)
    LaunchedEffect(vm.tabTappedAgain) { if (vm.tabTappedAgain != before) latest() }
}

/** Back to the top, smoothly; from a long way down it starts a little below it. */
suspend fun androidx.compose.foundation.lazy.LazyListState.toTop() {
    if (firstVisibleItemIndex > 12) scrollToItem(12)
    animateScrollToItem(0)
}

suspend fun androidx.compose.foundation.lazy.grid.LazyGridState.toTop() {
    if (firstVisibleItemIndex > 24) scrollToItem(24)
    animateScrollToItem(0)
}
