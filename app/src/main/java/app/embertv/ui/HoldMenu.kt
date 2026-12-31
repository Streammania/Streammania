package app.embertv.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.embertv.data.Channel
import app.embertv.data.ContentType
import app.embertv.data.Favourite
import app.embertv.data.HistoryEntry
import app.embertv.data.Movie
import app.embertv.data.Series

/** One line of the menu. [leaves] when choosing it takes the tile out of its row. */
class HoldOption(val title: String, val icon: ImageVector, val leaves: Boolean = false, val run: () -> Unit)

/**
 * What holding OK on a tile offers, like Apple TV's own little menu. [key] is the tile, and
 * [next] the one beside it, where the highlight goes if the tile leaves its row.
 */
class HoldMenu(val title: String, val key: String, val next: String?, val options: List<HoldOption>)

/** The tile after the one at [key] in its row, or the one before it at the end. */
fun beside(keys: List<String>, key: String): String? {
    val at = keys.indexOf(key)
    return if (at < 0) null else keys.getOrNull(at + 1) ?: keys.getOrNull(at - 1)
}

/** Remembers where a tile is, so its menu can open beside it. */
class HoldAnchor {
    var at: LayoutCoordinates? = null
    fun bounds(): Rect? = at?.takeIf { it.isAttached }?.boundsInRoot()
}

fun AppViewModel.holdHistory(e: HistoryEntry, keys: List<String>) {
    val key = "continue:${e.key}"
    val film = e.type == ContentType.MOVIE
    holdMenu = HoldMenu(
        e.title, key, beside(keys, key),
        listOf(
            HoldOption(if (e.positionMs > 0) "Carry on watching" else "Play next episode", EmberIcons.Play) { resume(e) },
            HoldOption(if (film) "Go to movie" else "Go to series", if (film) EmberIcons.Movies else EmberIcons.Series) { openDetails(this, e) },
            HoldOption("Mark as watched", EmberIcons.Check, leaves = true) { markEntryWatched(e) },
            HoldOption("Remove from this row", EmberIcons.Close, leaves = true) { removeHistory(e.key) },
        ),
    )
}

/**
 * [mine] in a list of My Movies, which a movie leaves when it's taken off. [otherwise] is where the
 * highlight goes if it was the only one.
 */
fun AppViewModel.holdMovie(m: Movie, key: String, keys: List<String> = emptyList(), mine: Boolean = false, otherwise: String? = null) {
    val fav = favouriteOf(m)
    val watched = movieWatched(m)
    holdMenu = HoldMenu(
        m.name, key, beside(keys, key) ?: otherwise,
        listOf(
            HoldOption("Go to movie", EmberIcons.Movies) { push(Screen.MovieDetail(m)) },
            myListOption(fav, mine),
            HoldOption(if (watched) "Mark as not watched" else "Mark as watched", if (watched) EmberIcons.Restart else EmberIcons.Check) { setMovieWatched(m, !watched) },
        ),
    )
}

fun AppViewModel.holdSeries(s: Series, key: String, keys: List<String> = emptyList(), mine: Boolean = false, fresh: Boolean = false, otherwise: String? = null) {
    holdMenu = HoldMenu(
        s.name, key, beside(keys, key) ?: otherwise,
        listOfNotNull(
            HoldOption("Go to series", EmberIcons.Series) { push(Screen.SeriesDetail(s)) },
            myListOption(favouriteOf(s), mine),
            if (fresh) HoldOption("Remove from this row", EmberIcons.Close, leaves = true) { noteSeriesSeen(s.seriesId) } else null,
        ),
    )
}

private fun AppViewModel.myListOption(f: Favourite, mine: Boolean): HoldOption {
    val on = isFavourite(f.type, f.id)
    val list = myListName(f.type)
    return HoldOption(if (on) "Remove from $list" else "Add to $list", if (on) EmberIcons.StarFilled else EmberIcons.Star, leaves = on && mine) { toggleFavourite(f) }
}

/** [leavesWhenAdded] and [leavesWhenRemoved]: whether the tile goes from the row it's in. */
fun AppViewModel.holdChannel(
    c: Channel,
    key: String,
    keys: List<String>,
    leavesWhenAdded: Boolean = false,
    leavesWhenRemoved: Boolean = false,
    otherwise: String? = null,
    watch: () -> Unit,
) {
    val on = isFavourite(ContentType.LIVE, c.streamId)
    holdMenu = HoldMenu(
        channelParts(c.name).first, key, beside(keys, key) ?: otherwise,
        listOf(
            HoldOption("Watch", EmberIcons.Play, run = watch),
            HoldOption(
                if (on) "Remove from favourites" else "Add to favourites",
                if (on) EmberIcons.StarFilled else EmberIcons.Star,
                leaves = if (on) leavesWhenRemoved else leavesWhenAdded,
            ) { toggleFavourite(favouriteOf(c)) },
        ),
    )
}

/** The menu itself: a small glass card beside the tile on a TV, a sheet on a phone. */
@Composable
fun HoldMenuDialog(vm: AppViewModel) {
    val menu = vm.holdMenu ?: return
    val isTv = LocalIsTv.current
    val close = { vm.holdMenu = null }
    val pick = { o: HoldOption ->
        vm.holdMenu = null
        // Coming back from a page it opens lands on the tile again.
        vm.lastFocusKey = menu.key
        if (o.leaves && isTv) {
            vm.restoreClaimed = false
            vm.restoreFocusKey = menu.next
            if (menu.next == null) vm.homeRowEmptied++
        }
        o.run()
    }
    if (!isTv) {
        SheetDialog(onDismissRequest = close) {
            DialogBackdropBlur()
            Column(Modifier.width(440.dp).liquidGlass(RoundedCornerShape(28.dp)).padding(start = 12.dp, end = 12.dp, top = 20.dp, bottom = 12.dp)) {
                Text(
                    menu.title,
                    style = Txt.Label.copy(fontWeight = FontWeight.SemiBold),
                    color = Ember.Dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                )
                LinedColumn(Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(19.dp), Color(0x14FFFFFF))) {
                    for (o in menu.options) HoldRow(o, first = false) { pick(o) }
                }
            }
        }
        return
    }
    val from = vm.holdFrom
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // Dimmed less than other pop-ups, so the tile it belongs to still shows beside it.
        DialogBackdropBlur(dim = 0.62f)
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                Column(Modifier.width(300.dp).liquidGlass(RoundedCornerShape(28.dp), Color(0xF71B1B21)).padding(9.dp)) {
                    menu.options.forEachIndexed { i, o -> HoldRow(o, first = i == 0) { pick(o) } }
                }
            },
        ) { parts, c ->
            val card = parts.first().measure(Constraints(maxWidth = c.maxWidth, maxHeight = c.maxHeight))
            val edge = 32.dp.roundToPx()
            val gap = 24.dp.roundToPx()
            layout(c.maxWidth, c.maxHeight) {
                val x: Int
                val y: Int
                if (from == null) {
                    x = (c.maxWidth - card.width) / 2
                    y = (c.maxHeight - card.height) / 2
                } else {
                    // To the right of the tile when it fits, or else to its left; for a wide row,
                    // under its end, or over it near the bottom of the screen.
                    val right = from.right.toInt() + gap
                    val left = from.left.toInt() - gap - card.width
                    val under = from.bottom.toInt() + gap / 2
                    when {
                        right + card.width + edge <= c.maxWidth -> { x = right; y = from.top.toInt() }
                        left >= edge -> { x = left; y = from.top.toInt() }
                        else -> {
                            x = from.right.toInt() - card.width
                            y = if (under + card.height + edge <= c.maxHeight) under else from.top.toInt() - gap / 2 - card.height
                        }
                    }
                }
                card.place(
                    x.coerceIn(edge, maxOf(edge, c.maxWidth - card.width - edge)),
                    y.coerceIn(edge, maxOf(edge, c.maxHeight - card.height - edge)),
                )
            }
        }
    }
}

@Composable
private fun HoldRow(o: HoldOption, first: Boolean, onClick: () -> Unit) {
    FocusBox(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(19.dp),
        focusedScale = 1f,
        color = Color.Transparent,
        focusedColor = Color.White,
        autoFocus = first,
        pressScale = 1f,
        onClick = onClick,
    ) { focused ->
        val tint = if (focused) Color.Black else Ember.Text
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                o.title,
                style = Txt.Label.copy(fontSize = 16.tsp, fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium),
                color = tint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Icon(o.icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
    }
}
