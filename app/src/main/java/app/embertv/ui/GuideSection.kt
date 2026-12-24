package app.embertv.ui

import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.background
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.embertv.data.ALL
import app.embertv.data.Category
import app.embertv.data.Channel
import app.embertv.data.ContentType
import app.embertv.data.FAVOURITES
import app.embertv.data.Programme
import app.embertv.data.Repository
import app.embertv.data.catchupAvailable
import app.embertv.data.toChannel
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect

/** How much of the day is on screen at once: two and a half hours, like TiviMate. */
internal const val WINDOW_MINUTES = 150
/** How far the guide goes back and forward, in half-hour steps: a week each way. */
internal const val MAX_STEPS = 7 * 48
internal val CHANNEL_COLUMN = 214.dp
/** The TV guide's channel column, narrower to make room for the groups down the left. */
private val GUIDE_CHANNEL_COLUMN = 178.dp
private val RAIL_WIDTH = 188.dp
private val INFO_HEIGHT = 140.dp
private val ROW_HEIGHT = 48.dp
/** Compact rows fit about ten channels on a TV instead of seven. */
internal val COMPACT_ROW_HEIGHT = 31.dp
internal val ROW_GAP = 3.dp
private val TIME_HEADER_HEIGHT = 34.dp

/** How much of the screen the guide over live TV takes. */
private const val PLAYER_GUIDE_HEIGHT = 0.71f

/**
 * Keeps the row you're on [lead] pixels down its list, a whole number of rows, so none is ever cut
 * in half. (Android TV's own way is a third of the way down, wherever that falls.)
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal class WholeRows(private val lead: Int) : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - lead
}

/** How tall the guide's rows and its list are, so only whole rows ever show. */
private class RowFit(val rowHeight: Dp, val listHeight: Dp, val scrolling: WholeRows)

/**
 * As many whole rows as fit under the times, at least [smallest] tall and stretched to fill [full]
 * exactly (in whole pixels). The list is as many of those as fit in [space], the room there is now.
 */
@Composable
private fun rememberRowFit(full: Dp, space: Dp, smallest: Dp): RowFit {
    val density = androidx.compose.ui.platform.LocalDensity.current
    return remember(full, space, smallest, density) {
        with(density) {
            val gap = ROW_GAP.roundToPx()
            val around = TIME_HEADER_HEIGHT + 14.dp
            val all = (full - around).roundToPx() + gap
            val most = (all / (smallest.roundToPx() + gap)).coerceIn(2, 14)
            val row = (all / most - gap).coerceAtLeast(1)
            val shown = (((space - around).roundToPx() + gap) / (row + gap)).coerceIn(1, most)
            RowFit(row.toDp(), (shown * row + (shown - 1) * gap).toDp(), WholeRows(((shown - 1) / 2) * (row + gap)))
        }
    }
}

internal data class GuideFocus(val channel: Channel, val programme: Programme?)

/**
 * The TV guide, laid out like TiviMate's: full screen, the highlighted programme's details and a
 * live picture across the top, and a tight grid of channels underneath that scrolls through the
 * day as you move left and right.
 */
@Composable
fun GuideSection(vm: AppViewModel) {
    val repo = vm.repo ?: return
    val section = vm.guide
    val cats by rememberLoad(repo, vm.reloadToken) { repo.liveCategories() }
    when (val c = cats) {
        is LoadResult.Loading -> SkeletonPage(posters = false)
        is LoadResult.Err -> ErrorView(c.message) { vm.reload() }
        is LoadResult.Ok -> {
            val categories = rememberLiveCategories(vm, c.value)
            val selectedId = rememberLiveCategory(vm, section, categories, c.value)
            val select = rememberCategorySelector(section)
            // Half-hour steps away from now: negative is earlier (catch-up), positive is later.
            var step by remember { mutableIntStateOf(0) }
            GuideGrid(
                vm = vm,
                repo = repo,
                categories = categories,
                categoryId = selectedId,
                onCategory = { select(it, true) },
                onFocusCategory = { select(it, false) },
                step = step,
                onStep = { step = it.coerceIn(-MAX_STEPS, MAX_STEPS) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GuideGrid(
    vm: AppViewModel,
    repo: Repository,
    categories: List<Category>,
    categoryId: String,
    onCategory: (String) -> Unit,
    onFocusCategory: (String) -> Unit,
    step: Int,
    onStep: (Int) -> Unit,
    modifier: Modifier,
) {
    // Each channel once, whatever qualities the provider lists it in.
    val load = rememberLiveRows(vm, repo, vm.guide, categoryId)
    var focus by remember { mutableStateOf<GuideFocus?>(null) }
    var details by remember { mutableStateOf<GuideFocus?>(null) }
    var pickingGroup by remember { mutableStateOf(false) }
    var pickingDay by remember { mutableStateOf(false) }
    // Down past the last channel carries on into the next group, at its first channel.
    var focusedRow by remember { mutableIntStateOf(-1) }
    var enterAtTop by remember { mutableStateOf(false) }
    // Keeps the highlight while that group loads, so it doesn't jump up to the menu.
    val hold = remember { androidx.compose.ui.focus.FocusRequester() }
    val now = LocalNow.current
    val windowStart = (now / 1800) * 1800 + step * 1800L
    val windowEnd = windowStart + WINDOW_MINUTES * 60
    val groupName = categories.firstOrNull { it.id == categoryId }?.name?.removePrefix("★  ") ?: "Channels"

    // Leaving the guide (or a pop-up opening) brings the tab bar back.
    DisposableEffect(Unit) { onDispose { vm.guideFullScreen = false } }
    // Back from a later or earlier time returns to now before going up to the tabs.
    BackHandler(enabled = step != 0 && vm.guideFullScreen) { onStep(0) }

    Box(
        modifier
            .background(Ember.Bg)
            .background(Brush.verticalGradient(listOf(Ember.Glow, Color.Transparent), endY = 520f))
    ) {
        Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, top = if (vm.guideFullScreen) 18.dp else 4.dp)) {
            // ---- What's highlighted, with the channel playing live beside it ----
            Row(Modifier.fillMaxWidth().height(INFO_HEIGHT), verticalAlignment = Alignment.Top) {
                Box(Modifier.weight(1f).fillMaxHeight()) { GuideInfo(focus, now) }
                Spacer(Modifier.width(24.dp))
                val ch = focus?.channel ?: (load as? LoadResult.Ok)?.value?.firstOrNull()?.channel
                if (vm.livePreview) {
                    LivePreview(vm, ch, Modifier.height(INFO_HEIGHT - 12.dp))
                } else if (ch != null) {
                    Box(
                        Modifier.height(INFO_HEIGHT - 12.dp).aspectRatio(16f / 9f).glassSurface(RoundedCornerShape(14.dp), Color(0x14FFFFFF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChannelLogo(ch.icon, ch.name, Modifier.size(width = 120.dp, height = 72.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))

            // The categories stay put whatever's loading beside them, so the highlight always has a place.
            Box(Modifier.fillMaxWidth().weight(1f)) {
                Row(Modifier.fillMaxSize()) {
                    // Channel groups down the left, like TiviMate, in an Apple TV style frosted sidebar.
                    Column(
                        Modifier
                            .padding(top = 2.dp, bottom = 12.dp)
                            .width(RAIL_WIDTH)
                            .fillMaxHeight()
                            .glassSurface(RoundedCornerShape(20.dp), Color(0x12FFFFFF))
                            .padding(horizontal = 6.dp),
                    ) {
                        Text(
                            "CATEGORIES",
                            style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp),
                            color = Ember.Faint,
                            modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 2.dp),
                        )
                        CategoryRail(
                            categories = categories,
                            selectedId = categoryId,
                            state = vm.guide.rail,
                            keyPrefix = "guide",
                            onFocusCategory = { c ->
                                vm.guideFullScreen = true
                                enterAtTop = false
                                onFocusCategory(c.id)
                            },
                            onSelectCategory = { c -> onCategory(c.id) },
                            width = RAIL_WIDTH - 12.dp,
                            rowHeight = 38.dp,
                            sidebar = true,
                            ready = load !is LoadResult.Loading,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    val rows = (load as? LoadResult.Ok)?.value.orEmpty()
                    val channels = remember(rows) { rows.map { it.channel } }
                    val compact = vm.compactLists
                    // The rows' size is worked out for the full-screen guide, so they stay the same size
                    // while the menu slides away; how many fit follows the space there is.
                    val fullHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - 18.dp - INFO_HEIGHT - 8.dp
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                        Box(
                            Modifier
                                .size(1.dp)
                                .focusRequester(hold)
                                .focusProperties { canFocus = enterAtTop }
                                .focusable()
                        )
                        val fit = rememberRowFit(fullHeight, maxHeight, if (compact) COMPACT_ROW_HEIGHT else ROW_HEIGHT)
                        val rowHeight = fit.rowHeight
                        val gridWidth = maxWidth - GUIDE_CHANNEL_COLUMN
                        val dpPerMinute = gridWidth / WINDOW_MINUTES
                        Column(Modifier.fillMaxSize()) {
                            TimeHeader(
                                windowStart = windowStart,
                                dpPerMinute = dpPerMinute,
                                now = now,
                                groupName = groupName,
                                onGroup = { pickingGroup = true },
                                onDay = { pickingDay = true },
                                onFocusHeader = { vm.guideFullScreen = false },
                                showGroup = false,
                                channelColumn = GUIDE_CHANNEL_COLUMN,
                            )
                            if (load is LoadResult.Loading) {
                                SkeletonGuideRows(Modifier.weight(1f), rowHeight, ROW_GAP, GUIDE_CHANNEL_COLUMN)
                            } else if (load is LoadResult.Err) {
                                ErrorView(load.message, Modifier.weight(1f), autoFocus = false) { vm.reload() }
                            } else if (channels.isEmpty()) {
                                EmptyView(
                                    if (categoryId == FAVOURITES) "${holdPrompt()} any channel to add it to your favourites."
                                    else "No channels in this category.",
                                    Modifier.weight(1f),
                                )
                            } else {
                                val listState = vm.guide.list(categoryId)
                                LaunchedEffect(categoryId, enterAtTop) { if (enterAtTop) runCatching { listState.scrollToItem(0) } }
                                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides fit.scrolling) {
                                LazyColumn(
                                    state = listState,
                                    verticalArrangement = Arrangement.spacedBy(ROW_GAP),
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .fillMaxWidth()
                                        .height(fit.listHeight)
                                        .onPreviewKeyEvent { ev ->
                                            val next = categories.indexOfFirst { it.id == categoryId } + 1
                                            if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN &&
                                                focusedRow == channels.lastIndex && next in 1 until categories.size
                                            ) {
                                                focusedRow = -1
                                                enterAtTop = true
                                                runCatching { hold.requestFocus() }
                                                onCategory(categories[next].id)
                                                true
                                            } else {
                                                guideKey(ev, focus?.programme, windowStart, windowEnd, step, onStep, leftExits = true)
                                            }
                                        },
                                ) {
                                    itemsIndexed(channels, key = { _, c -> c.streamId }) { index, ch ->
                                        GuideRow(
                                            repo = repo,
                                            channel = ch,
                                            tag = rows[index].tag,
                                            rowHeight = rowHeight,
                                            compact = compact,
                                            wantFull = step != 0,
                                            windowStart = windowStart,
                                            windowEnd = windowEnd,
                                            dpPerMinute = dpPerMinute,
                                            gridWidth = gridWidth,
                                            now = now,
                                            channelColumn = GUIDE_CHANNEL_COLUMN,
                                            onFocus = { p ->
                                                focus = GuideFocus(ch, p)
                                                focusedRow = index
                                                enterAtTop = false
                                                vm.guideFullScreen = true
                                            },
                                            autoFocusLive = enterAtTop && index == 0,
                                            onPick = { p ->
                                                if (p == null || p.isLive(now)) {
                                                    vm.push(Screen.PlayLive(channels, index))
                                                } else {
                                                    details = GuideFocus(ch, p)
                                                }
                                            },
                                            onLongPick = { p -> if (p != null) details = GuideFocus(ch, p) },
                                        )
                                    }
                                }
                                }
                            }
                        }
                    }

                    val d = details
                    if (d != null) {
                        ProgrammeDialog(vm, d, channels) { details = null }
                    }
                }
            }
        }
    }

    if (pickingGroup) {
        GroupPicker(categories, categoryId, onDismiss = { pickingGroup = false }) {
            pickingGroup = false
            onCategory(it)
        }
    }
    if (pickingDay) {
        DayPicker(now, windowStart, onDismiss = { pickingDay = false }) { days ->
            pickingDay = false
            onStep(days * 48)
        }
    }
}

/**
 * Left and right at the edge of the screen move the times along instead of the highlight;
 * fast-forward and rewind jump two hours. Shared by the guide and the mini guide in the player.
 */
internal fun guideKey(
    ev: androidx.compose.ui.input.key.KeyEvent,
    p: Programme?,
    windowStart: Long,
    windowEnd: Long,
    step: Int,
    onStep: (Int) -> Unit,
    leftExits: Boolean = false,
): Boolean {
    if (ev.type != KeyEventType.KeyDown) return false
    return when (ev.nativeKeyEvent.keyCode) {
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> if (p != null && p.end >= windowEnd && step < MAX_STEPS) {
            onStep(step + 1)
            true
        } else false
        // At "now", left goes to the channel groups beside the guide (when there are any); further on, back in time.
        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> if (p != null && p.start <= windowStart && step > -MAX_STEPS && !(leftExits && step <= 0)) {
            onStep(step - 1)
            true
        } else false
        AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
            onStep((step + 4).coerceAtMost(MAX_STEPS))
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> {
            onStep((step - 4).coerceAtLeast(-MAX_STEPS))
            true
        }
        else -> false
    }
}

/** The top of the guide: the highlighted programme, big, with its time and how far through it is. */
@Composable
internal fun GuideInfo(focus: GuideFocus?, now: Long, lines: Int = if (Txt.scale > 1.2f) 1 else 2) {
    Column(Modifier.fillMaxSize().padding(top = 3.dp)) {
        if (focus == null) {
            Text("TV GUIDE", style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp), color = Ember.Dim)
            Spacer(Modifier.height(4.dp))
            Text("What's on", style = Txt.LargeTitle)
            Spacer(Modifier.height(6.dp))
            if (LocalIsTv.current) {
                Spacer(Modifier.height(4.dp))
                RemoteHints(listOf(Hint("OK", "Watch, catch up or remind"), Hint("◀▶", "Earlier and later"), Hint("HOLD OK", "Details")))
            } else {
                Text(
                    "Tap anything airing now to watch. Earlier programmes play from catch-up, later ones can remind you.",
                    style = Txt.Body,
                    color = Ember.Dim,
                    maxLines = 2,
                )
            }
            return
        }
        val p = focus.programme
        // As on the live bar: LIVE and the channel small on top, what's on in big letters under them.
        // (No provider number, which is often five digits.)
        val name = channelParts(focus.channel.name).first
        Row(Modifier.height(20.dp * Txt.scale), verticalAlignment = Alignment.CenterVertically) {
            if (p != null && p.isLive(now)) {
                LiveTag()
                Spacer(Modifier.width(10.dp))
            }
            // With nothing in the guide the channel is the title, so it isn't said twice.
            if (p != null) Text(name, style = Txt.Label, color = Ember.Text.copy(alpha = 0.82f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(3.dp))
        Text(p?.title ?: name, style = Txt.LargeTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(5.dp))
        if (p == null) {
            Text("No guide information for this channel", style = Txt.Label, color = Ember.Dim)
            return
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val timing = when {
                p.isLive(now) -> "${formatClock(p.start)} – ${formatClock(p.end)}  ·  ${leftLabel((p.end - now + 59) / 60)}"
                p.end <= now -> "${formatDay(p.start, now)}  ${formatClock(p.start)} – ${formatClock(p.end)}"
                else -> "${formatDay(p.start, now)}  ${formatClock(p.start)} – ${formatClock(p.end)}  ·  ${lengthLabel((p.end - p.start) / 60)}"
            }
            Text(timing, style = Txt.Label, color = Ember.Dim, maxLines = 1)
            if (p.isLive(now)) {
                Spacer(Modifier.width(12.dp))
                ProgressBar(((now - p.start).toFloat() / (p.end - p.start).coerceAtLeast(1)).coerceIn(0f, 1f), Modifier.width(120.dp))
            }
        }
        if (p.description.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                p.description,
                style = Txt.Body.copy(fontSize = 14.sp, lineHeight = 19.sp),
                color = Ember.Dim,
                // Only as many whole lines as there's room for, never half of one.
                maxLines = lines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun LiveTag() {
    Box(
        Modifier.clip(RoundedCornerShape(6.dp)).background(Ember.Live).padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text("LIVE", style = Txt.Caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp), color = Color.White)
    }
}

/** Times along the top, with the group and day you're looking at as two small buttons on the left. */
@Composable
internal fun TimeHeader(
    windowStart: Long,
    dpPerMinute: Dp,
    now: Long,
    groupName: String,
    onGroup: () -> Unit,
    onDay: () -> Unit,
    onFocusHeader: () -> Unit,
    showChips: Boolean = true,
    showGroup: Boolean = true,
    channelColumn: Dp = CHANNEL_COLUMN,
) {
    Box(Modifier.fillMaxWidth().height(TIME_HEADER_HEIGHT)) {
        val today = startOfDay(windowStart) == startOfDay(now)
        if (showChips) Row(
            Modifier.width(channelColumn - 10.dp).fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showGroup) HeaderChip(groupName, "guide:group", Modifier.weight(1f, fill = false), onFocus = onFocusHeader, onClick = onGroup)
            HeaderChip(if (today) "Today" else formatDay(windowStart, now), "guide:day", accent = !today, onFocus = onFocusHeader, onClick = onDay)
        } else {
            Text(
                (if (today) "TODAY" else formatDay(windowStart, now).uppercase()),
                style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp),
                color = if (today) Ember.Dim else Ember.Text,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp),
            )
        }
        val nowOffset = dpPerMinute * ((now - windowStart) / 60f)
        val showNow = now in windowStart until windowStart + WINDOW_MINUTES * 60
        for (slot in 0 until WINDOW_MINUTES / 30) {
            val t = windowStart + slot * 1800L
            val x = dpPerMinute * (slot * 30).toFloat()
            // Leave room for the red "now" time rather than printing over it.
            if (showNow && x > nowOffset - 56.dp && x < nowOffset + 30.dp) continue
            Row(
                Modifier.offset(x = channelColumn + dpPerMinute * (slot * 30).toFloat()).fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(1.dp).height(12.dp).background(Color(0x33FFFFFF)))
                Spacer(Modifier.width(6.dp))
                Text(formatClock(t), style = Txt.Caption.copy(fontSize = 13.tsp), color = Ember.Dim)
            }
        }
        if (showNow) {
            Box(
                Modifier
                    .offset(x = channelColumn + nowOffset - 22.dp, y = 7.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Ember.Live)
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(formatClock(now), style = Txt.Caption.copy(fontSize = 11.tsp, fontWeight = FontWeight.Bold), color = Color.White)
            }
        }
    }
}

@Composable
private fun HeaderChip(
    text: String,
    focusKey: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    FocusBox(
        modifier = modifier.height(28.dp),
        focusKey = focusKey,
        shape = RoundedCornerShape(14.dp),
        focusedScale = 1.06f,
        color = Color(0x1FFFFFFF),
        focusedColor = Color.White,
        onFocusChange = { if (it) onFocus() },
        onClick = onClick,
    ) { focused ->
        Row(Modifier.fillMaxHeight().padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                style = Txt.Caption.copy(fontSize = 12.tsp, fontWeight = FontWeight.SemiBold),
                color = if (focused) Color.Black else Ember.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(4.dp))
            androidx.compose.material3.Icon(EmberIcons.ChevronDown, contentDescription = null, tint = if (focused) Color.Black else Ember.Dim, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
internal fun GuideRow(
    repo: Repository,
    channel: Channel,
    rowHeight: Dp,
    compact: Boolean,
    wantFull: Boolean,
    windowStart: Long,
    windowEnd: Long,
    dpPerMinute: Dp,
    gridWidth: Dp,
    now: Long,
    onFocus: (Programme?) -> Unit,
    onPick: (Programme?) -> Unit,
    onLongPick: (Programme?) -> Unit,
    autoFocusLive: Boolean = false,
    channelColumn: Dp = CHANNEL_COLUMN,
    /** The quality shown beside the name; worked out from the name when not given. */
    tag: String? = channelParts(channel.name).second,
    /** The channel on the screen now: a white dot at the end of its name. */
    playing: Boolean = false,
) {
    // Once a row has needed the whole guide it keeps it, so scrolling back doesn't reload it.
    var full by remember { mutableStateOf(false) }
    if (wantFull) full = true
    val short = rememberProgrammes(repo, channel.streamId)
    val programmes = if (full) rememberFullProgrammes(repo, channel.streamId) ?: short else short
    val vm = LocalAppVm.current
    Row(Modifier.fillMaxWidth().height(rowHeight)) {
        Row(
            Modifier
                .width(channelColumn)
                .fillMaxHeight()
                .padding(end = 6.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0x0FFFFFFF))
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // No provider numbers (often five digits): the room goes to the channel's name instead.
            ChannelLogo(
                channel.icon,
                channel.name,
                if (compact) Modifier.size(width = 38.dp, height = 24.dp) else Modifier.size(width = 50.dp, height = 32.dp),
            )
            Spacer(Modifier.width(8.dp))
            // The name without "FHD :" and the like, with the quality as a small frosted tag.
            Text(
                channelParts(channel.name).first,
                style = Txt.Label.copy(fontSize = if (compact) 13.tsp else 14.tsp, fontWeight = if (playing) FontWeight.Bold else FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = playing),
            )
            if (tag != null) {
                Spacer(Modifier.width(6.dp))
                ChannelQualityTag(tag)
            }
            if (playing) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White))
            }
        }
        Box(Modifier.width(gridWidth).fillMaxHeight()) {
            // The red line for now goes under the blocks, so it never runs through a programme's name.
            if (now in windowStart until windowEnd) {
                Box(Modifier.offset(x = dpPerMinute * ((now - windowStart) / 60f)).width(1.dp).fillMaxHeight().background(Ember.Live.copy(alpha = 0.8f)))
            }
            val visible = programmes.orEmpty().filter { it.end > windowStart && it.start < windowEnd }
            // One place draws every block, and the "Loading…" block shares its key with the programme
            // on now. So when the listings arrive, the block you're on turns into that programme
            // instead of disappearing, and the highlight stays put. (Scrolling fast used to land on
            // a loading row, lose the highlight when it filled in, and jump back to the top.)
            val placeholder = visible.isEmpty()
            val slots: List<Programme?> = if (placeholder) listOf(null) else visible
            for (p in slots) {
                val slotKey: Any = if (p == null || p.isLive(now)) "now" else p.start
                key(slotKey) {
                    // A single call either way, so the same block (and its highlight) carries on.
                    val live = p == null || p.isLive(now)
                    val reminded = p != null && p.start > now && vm.hasReminder(channel.streamId, p.start)
                    val blockModifier = if (p == null) {
                        Modifier.fillMaxSize()
                    } else {
                        val start = maxOf(p.start, windowStart)
                        val end = minOf(p.end, windowEnd)
                        val x = dpPerMinute * ((start - windowStart) / 60f)
                        val w = dpPerMinute * ((end - start) / 60f)
                        Modifier.offset(x = x).width(w.coerceAtLeast(6.dp)).fillMaxHeight()
                    }
                    ProgrammeBlock(
                        title = p?.title ?: if (programmes == null) "Loading…" else "No guide information",
                        time = if (p == null || compact) "" else "${formatClock(p.start)} – ${formatClock(p.end)}",
                        live = live,
                        compact = compact,
                        past = p != null && p.end <= now,
                        catchup = p != null && p.end <= now && catchupAvailable(channel, p, now),
                        reminded = reminded,
                        progress = if (p != null && p.isLive(now)) ((now - p.start).toFloat() / (p.end - p.start).coerceAtLeast(1)) else null,
                        focusKey = if (live) "guide:${channel.streamId}:now" else "guide:${channel.streamId}:${p!!.start}",
                        autoFocus = autoFocusLive && live,
                        modifier = blockModifier,
                        onFocus = { onFocus(p) },
                        onClick = { onPick(p) },
                        onLongClick = if (p != null) ({ onLongPick(p) }) else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProgrammeBlock(
    title: String,
    time: String,
    live: Boolean,
    compact: Boolean,
    focusKey: String,
    modifier: Modifier,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    past: Boolean = false,
    catchup: Boolean = false,
    reminded: Boolean = false,
    progress: Float? = null,
    onLongClick: (() -> Unit)? = null,
    autoFocus: Boolean = false,
) {
    Box(modifier.padding(end = 3.dp)) {
        FocusBox(
            modifier = Modifier.fillMaxSize(),
            focusKey = focusKey,
            shape = RoundedCornerShape(if (compact) 7.dp else 9.dp),
            focusedScale = 1f,
            // Calm, Apple TV style: soft fills without outlines, a little brighter for what's on now,
            // fainter for later and fainter still for what's finished. The one you're on turns white.
            color = when {
                live -> Color(0x21FFFFFF)
                past -> Color(0x08FFFFFF)
                else -> Color(0x10FFFFFF)
            },
            glassEdge = false,
            focusedColor = Color.White,
            autoFocus = autoFocus,
            onFocusChange = { if (it) onFocus() },
            onClick = onClick,
            onLongClick = onLongClick,
        ) { focused ->
            Column(
                Modifier.fillMaxSize().padding(horizontal = if (compact) 8.dp else 10.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (catchup) {
                        androidx.compose.material3.Icon(
                            EmberIcons.Catchup,
                            contentDescription = "On catch-up",
                            tint = if (focused) Color.Black else Ember.Text,
                            modifier = Modifier.size(if (compact) 12.dp else 14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    if (reminded) {
                        androidx.compose.material3.Icon(
                            EmberIcons.Bell,
                            contentDescription = "Reminder set",
                            tint = if (focused) Color.Black else Ember.Text,
                            modifier = Modifier.size(if (compact) 12.dp else 14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        title,
                        style = Txt.Label.copy(fontSize = if (compact) 13.tsp else 15.tsp, fontWeight = if (live) FontWeight.SemiBold else FontWeight.Medium),
                        color = when {
                            focused -> Color.Black
                            past && !catchup -> Ember.Faint
                            live || reminded -> Ember.Text
                            else -> Ember.Dim
                        },
                        maxLines = 1,
                        // Long titles in short slots simply stop at the edge, without "…".
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                    )
                }
                if (time.isNotEmpty()) {
                    Text(
                        time,
                        style = Txt.Caption,
                        color = if (focused) Color(0xFF444448) else Ember.Faint,
                        maxLines = 1,
                    )
                }
            }
            // How far through the programme on now is, along the bottom edge.
            if (progress != null && !focused) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(2.dp)
                        .background(Ember.Text.copy(alpha = 0.85f))
                )
            }
        }
    }
}

/** Choosing which channel group the guide shows. */
@Composable
private fun GroupPicker(categories: List<Category>, selectedId: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        DialogBackdropBlur()
        Column(
            Modifier
                .width(520.dp)
                .heightIn(max = 500.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle("Category", eyebrow = "TV guide")
            Spacer(Modifier.height(16.dp))
            LazyColumn(
                Modifier.width(380.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                items(categories, key = { it.id }) { c ->
                    SheetOption(
                        c.name.removePrefix("★  "),
                        focusKey = "guide:pick:${c.id}",
                        autoFocus = c.id == selectedId,
                        trailing = if (c.id == selectedId) { dark -> CheckMark(dark) } else null,
                    ) { onPick(c.id) }
                }
            }
        }
    }
}

/** Jumping the guide to another day, at the same time of day. */
@Composable
internal fun DayPicker(now: Long, showing: Long, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val today = startOfDay(now)
    val current = ((startOfDay(showing) - today) / 86_400L).toInt()
    Dialog(onDismissRequest = onDismiss) {
        DialogBackdropBlur()
        Column(
            Modifier
                .width(520.dp)
                .heightIn(max = 500.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle("Go to day", eyebrow = "TV guide", subtitle = "Earlier days play from catch-up where your provider keeps it")
            Spacer(Modifier.height(16.dp))
            LazyColumn(
                Modifier.width(380.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                items((-7..7).toList(), key = { it }) { d ->
                    val label = when (d) {
                        0 -> "Today"
                        -1 -> "Yesterday"
                        1 -> "Tomorrow"
                        else -> formatDay(today + d * 86_400L + 43_200L, now)
                    }
                    SheetOption(
                        label,
                        focusKey = "guide:day:$d",
                        autoFocus = d == current,
                        trailing = if (d == current) { dark -> CheckMark(dark) } else null,
                    ) { onPick(d) }
                }
            }
        }
    }
}

/** The guide's full guide data for one channel (past and future), loaded when it scrolls into view. */
@Composable
fun rememberFullProgrammes(repo: Repository, streamId: Int): List<Programme>? {
    val id = EpgAlias.of(streamId)
    // A fresh state for each channel, so one channel's guide is never shown for another.
    return androidx.compose.runtime.key(repo, id) {
        val programmes by produceState(repo.cachedFullEpg(id), repo, id) {
            if (value == null) {
                delay(300)
                value = repo.fullEpg(id)
            }
        }
        programmes
    }
}

private class DialogAction(
    val label: String,
    val tvIcon: String?,
    val icon: androidx.compose.ui.graphics.vector.ImageVector?,
    val run: () -> Unit,
)

/**
 * Details for a programme in the guide, with what you can do with it: watch it live or from the
 * start, play it from catch-up, or set a reminder.
 */
@Composable
internal fun ProgrammeDialog(vm: AppViewModel, focus: GuideFocus, channels: List<Channel>, onDismiss: () -> Unit) {
    val p = focus.programme ?: return
    val repo = vm.repo ?: return
    val isTv = LocalIsTv.current
    val now = LocalNow.current
    val channel by produceState(focus.channel, repo, focus.channel.streamId) { value = repo.resolve(focus.channel) }
    val live = p.isLive(now)
    val past = p.end <= now
    val catchup = catchupAvailable(channel, p, now)
    val reminded = vm.hasReminder(channel.streamId, p.start)

    fun watchChannel() {
        onDismiss()
        // From the mini guide in a player: switch rather than stacking a second player.
        if (vm.stack.last() is Screen.PlayLive) vm.pop()
        val i = channels.indexOfFirst { it.streamId == channel.streamId }
        if (i >= 0) vm.push(Screen.PlayLive(channels, i)) else vm.push(Screen.PlayLive(listOf(channel), 0))
    }

    val actions = buildList {
        when {
            live -> {
                add(DialogAction("Watch live", "▶", EmberIcons.Play) { watchChannel() })
                if (catchup) add(DialogAction("Watch from the start", "⏮", EmberIcons.FromStart) { onDismiss(); vm.playCatchup(channel, p) })
            }
            past -> {
                if (catchup) add(DialogAction("Play from catch-up", "▶", EmberIcons.Play) { onDismiss(); vm.playCatchup(channel, p) })
                add(DialogAction("Watch channel now", null, null) { watchChannel() })
            }
            else -> {
                add(DialogAction(if (reminded) "Cancel reminder" else "Remind me", null, EmberIcons.Bell) { vm.toggleReminder(channel, p); onDismiss() })
                add(DialogAction("Watch channel now", null, null) { watchChannel() })
            }
        }
    }

    val eyebrow = "${channelParts(channel.name).first}  ·  ${formatDay(p.start, now)}  ${formatClock(p.start)} – ${formatClock(p.end)}" + if (live) "  ·  LIVE" else ""
    val note = when {
        past && !catchup -> "This programme isn't available on catch-up."
        !past && !live && reminded -> if (vm.alertsWhenClosed()) "You'll get a reminder when it starts." else "You'll get a reminder when it starts, as long as Streammania is open."
        else -> null
    }
    Dialog(onDismissRequest = onDismiss) {
        DialogBackdropBlur()
        Column(
            Modifier
                .width(if (isTv) 600.dp else 520.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(if (isTv) 24.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle(p.title, eyebrow = eyebrow, subtitle = p.description.takeIf { it.isNotBlank() }, subtitleLines = if (isTv) 4 else 6)
            if (note != null) {
                Spacer(Modifier.height(10.dp))
                Text(note, style = Txt.Caption, color = if (reminded) Ember.Text else Ember.Faint, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
            Column(Modifier.width(if (isTv) 380.dp else 480.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                actions.forEachIndexed { i, a ->
                    SheetOption(a.label, focusKey = "prog:$i", autoFocus = isTv && i == 0, primary = i == 0, onClick = a.run)
                }
                SheetOption("Close", focusKey = "prog:close", onClick = onDismiss)
            }
        }
    }
}

/**
 * The guide over live TV: the channel you're watching keeps playing full screen, and the guide
 * floats over the lower part of it in a frosted panel, with the highlighted programme's details at
 * the top of the panel. OK on something airing switches to it.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun PlayerGuide(
    vm: AppViewModel,
    channels: List<Channel>,
    current: Int,
    onZap: (Int) -> Unit,
    onClose: () -> Unit,
    /** The group shown, and how to change it (the group button at the top left, like the main guide). */
    groupId: String? = null,
    onGroupPicked: ((String) -> Unit)? = null,
    /** Which of [channels] is on the screen, or -1 when it isn't one of these. */
    playing: Int = current,
) {
    val repo = vm.repo ?: return
    var pickingGroup by remember { mutableStateOf(false) }
    var pickingDay by remember { mutableStateOf(false) }
    val provider = (rememberLoad(repo) { repo.liveCategories() }.value as? LoadResult.Ok)?.value
    // Favourites and Recently watched first, as in the main guide (only when there's something in them).
    val categories = if (provider == null) emptyList() else rememberLiveCategories(vm, provider).filter { c ->
        vm.savedChannels(c.id)?.isNotEmpty() ?: true
    }
    val groupName = categories.firstOrNull { it.id == groupId }?.name?.removePrefix("★  ") ?: "Categories"
    val now = LocalNow.current
    var step by remember { mutableIntStateOf(0) }
    var focus by remember { mutableStateOf<GuideFocus?>(null) }
    var details by remember { mutableStateOf<GuideFocus?>(null) }
    val windowStart = (now / 1800) * 1800 + step * 1800L
    val windowEnd = windowStart + WINDOW_MINUTES * 60
    val state = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    BackHandler(enabled = details == null && !pickingGroup) { if (step != 0) step = 0 else onClose() }
    BackHandler(enabled = pickingGroup) { pickingGroup = false }

    Box(Modifier.fillMaxSize()) {
        // A soft shade towards the bottom so the panel stands out; the picture stays clear above it.
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.3f to Color(0x26000000), 1f to Color(0xB3000000)))
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(PLAYER_GUIDE_HEIGHT)
                .padding(start = 28.dp, end = 28.dp, bottom = 22.dp)
                // Liquid Glass, but deep: bright pictures and scores behind it stay out of the names.
                .liquidGlass(RoundedCornerShape(28.dp), Color(0xF4141418))
                .padding(start = 20.dp, end = 20.dp, top = 14.dp)
        ) {
            Box(Modifier.fillMaxWidth().height(114.dp * Txt.scale)) { GuideInfo(focus, now, lines = 1) }
            Spacer(Modifier.height(4.dp))
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val gridWidth = maxWidth - CHANNEL_COLUMN
                val dpPerMinute = gridWidth / WINDOW_MINUTES
                val fit = rememberRowFit(maxHeight, maxHeight, COMPACT_ROW_HEIGHT * Txt.scale)
                Column(Modifier.fillMaxSize()) {
                    TimeHeader(
                        windowStart, dpPerMinute, now, groupName,
                        onGroup = { pickingGroup = true },
                        onDay = { pickingDay = true },
                        onFocusHeader = {},
                        showChips = onGroupPicked != null,
                    )
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides fit.scrolling) {
                    LazyColumn(
                        state = state,
                        verticalArrangement = Arrangement.spacedBy(ROW_GAP),
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .fillMaxWidth()
                            .height(fit.listHeight)
                            .onPreviewKeyEvent { ev -> guideKey(ev, focus?.programme, windowStart, windowEnd, step, onStep = { step = it.coerceIn(-MAX_STEPS, MAX_STEPS) }) },
                    ) {
                        itemsIndexed(channels, key = { i, ch -> "$i-${ch.streamId}" }) { i, ch ->
                            GuideRow(
                                repo = repo,
                                channel = ch,
                                // Only 4K is worth pointing out here; the room goes to the names.
                                tag = channelParts(ch.name).second?.takeIf { it == "4K" },
                                playing = i == playing,
                                rowHeight = fit.rowHeight,
                                compact = true,
                                wantFull = step != 0,
                                windowStart = windowStart,
                                windowEnd = windowEnd,
                                dpPerMinute = dpPerMinute,
                                gridWidth = gridWidth,
                                now = now,
                                onFocus = { prog -> focus = GuideFocus(ch, prog) },
                                onPick = { prog ->
                                    if (prog == null || prog.isLive(now)) onZap(i) else details = GuideFocus(ch, prog)
                                },
                                onLongPick = { prog -> if (prog != null) details = GuideFocus(ch, prog) },
                                autoFocusLive = i == current,
                            )
                        }
                    }
                    }
                }
            }
        }
        // Changing group: a frosted list slides in over the left of the guide, with the picture still
        // playing above, rather than a full-screen pop-up that hides it.
        androidx.compose.animation.AnimatedVisibility(
            visible = pickingGroup && onGroupPicked != null && categories.isNotEmpty(),
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInHorizontally { -it / 10 },
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(170)),
            modifier = Modifier.align(Alignment.BottomStart),
        ) {
            val rail = remember { FocusRequester() }
            val railState = androidx.compose.foundation.lazy.rememberLazyListState(
                initialFirstVisibleItemIndex = (categories.indexOfFirst { it.id == groupId } - 3).coerceAtLeast(0)
            )
            LaunchedEffect(Unit) {
                delay(60)
                runCatching { rail.requestFocus() }
            }
            Column(
                Modifier
                    .fillMaxHeight(PLAYER_GUIDE_HEIGHT)
                    .padding(start = 28.dp, bottom = 22.dp)
                    .width(300.dp)
                    .liquidGlass(RoundedCornerShape(28.dp), Color(0xF51B1B21))
                    .padding(start = 14.dp, end = 14.dp, top = 18.dp)
            ) {
                Text("CATEGORIES", style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp), color = Ember.Dim, modifier = Modifier.padding(start = 12.dp))
                Spacer(Modifier.height(6.dp))
                CategoryRail(
                    categories = categories,
                    selectedId = groupId,
                    state = railState,
                    keyPrefix = "playerguide",
                    onFocusCategory = {},
                    onSelectCategory = { c ->
                        pickingGroup = false
                        onGroupPicked?.invoke(c.id)
                    },
                    modifier = Modifier.weight(1f).focusRequester(rail),
                    width = 272.dp,
                )
                RemoteHints(listOf(Hint("OK", "Show"), Hint("BACK", "Close")), Modifier.padding(start = 10.dp, top = 6.dp, bottom = 14.dp))
            }
        }
    }
    val d = details
    if (d != null) ProgrammeDialog(vm, d, channels) { details = null }
    if (pickingDay) {
        DayPicker(now, windowStart, onDismiss = { pickingDay = false }) { days ->
            pickingDay = false
            step = (days * 48).coerceIn(-MAX_STEPS, MAX_STEPS)
        }
    }
}
