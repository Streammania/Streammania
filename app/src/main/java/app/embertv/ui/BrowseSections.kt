package app.embertv.ui

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.Icon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.embertv.data.Channel
import app.embertv.data.ContentType
import app.embertv.data.Movie
import app.embertv.data.Repository
import app.embertv.data.Series
import app.embertv.data.favouriteKey
import app.embertv.data.toChannel
import app.embertv.data.toMovie
import app.embertv.data.toSeries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// ---------------- Favourites ----------------

@Composable
fun FavouritesSection(vm: AppViewModel) {
    val channels = vm.favourites.filter { it.type == ContentType.LIVE }.map { it.toChannel() }
    val movies = vm.favourites.filter { it.type == ContentType.MOVIE }.map { it.toMovie() }
    val series = vm.favourites.filter { it.type == ContentType.SERIES }.map { it.toSeries() }

    if (channels.isEmpty() && movies.isEmpty() && series.isEmpty()) {
        EmptyView("Nothing here yet.\n${holdPrompt()} any channel, movie or series to add it to your favourites.")
        return
    }
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    OnTabTappedAgain(vm) { state.toTop() }
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = LocalContentPadding.current.calculateTopPadding() + 12.dp, bottom = LocalContentPadding.current.calculateBottomPadding() + 48.dp),
        verticalArrangement = Arrangement.spacedBy(30.dp),
    ) {
        if (channels.isNotEmpty()) {
            item(key = "fav-channels") {
                ChannelShelf(vm, "Channels", channels, keyPrefix = "fav")
            }
        }
        if (movies.isNotEmpty()) {
            item(key = "fav-movies") {
                MovieShelf(vm, "Movies", movies, keyPrefix = "fav")
            }
        }
        if (series.isNotEmpty()) {
            item(key = "fav-series") {
                SeriesShelf(vm, "Series", series, keyPrefix = "fav")
            }
        }
    }
}

@Composable
private fun ChannelShelf(vm: AppViewModel, title: String, found: List<Channel>, keyPrefix: String) {
    // Each channel once in the results, not once per quality.
    val channels = remember(found, vm.qualityChoice, vm.channelsOnce) { channelsOnce(found, vm.qualityChoice, vm.channelsOnce) }
    val channelKeys = remember(channels) { uniqueKeys(channels) { it.streamId } }
    Column {
        SectionHeader(title, Modifier.padding(start = edgePadding()))
        Shelf(
            contentPadding = PaddingValues(horizontal = edgePadding(), vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            itemsIndexed(channels, key = { i, _ -> channelKeys[i] }) { index, c ->
                ChannelCard(
                    name = c.name,
                    logo = c.icon,
                    // On the Favourites tab, what's on now too, as on Home. (Not in search results:
                    // the search is already busy asking the provider for listings.)
                    repo = if (keyPrefix == "fav") vm.repo else null,
                    streamId = c.streamId,
                    focusKey = "$keyPrefix:ch:${c.streamId}",
                    onClick = { vm.push(Screen.PlayLive(channels, index)) },
                    onLongClick = {
                        val keys = channels.map { "$keyPrefix:ch:${it.streamId}" }
                        vm.holdChannel(c, "$keyPrefix:ch:${c.streamId}", keys, leavesWhenRemoved = keyPrefix == "fav") { vm.push(Screen.PlayLive(channels, index)) }
                    },
                )
            }
        }
    }
}

/** Programmes found in the guide: on now first, then coming up, then on catch-up. */
@Composable
private fun ProgrammeShelf(
    vm: AppViewModel,
    hits: List<app.embertv.data.ProgrammeHit>,
    progress: Pair<Int, Int>?,
    now: Long,
    onDetails: (app.embertv.data.ProgrammeHit) -> Unit,
) {
    val isTv = LocalIsTv.current
    Column {
        Row(Modifier.padding(start = edgePadding(), end = edgePadding()), verticalAlignment = Alignment.CenterVertically) {
            SectionHeader("On TV")
            if (progress != null) {
                Spacer(Modifier.width(12.dp))
                Text(
                    "Searching the guide… ${progress.first} of ${progress.second} channels",
                    style = Txt.Caption,
                    color = Ember.Faint,
                )
            }
        }
        if (hits.isEmpty()) {
            Text(
                if (progress == null) "Nothing on TV this week matches." else " ",
                style = Txt.Body,
                color = Ember.Faint,
                modifier = Modifier.padding(start = edgePadding(), top = 10.dp),
            )
            return
        }
        Shelf(
            contentPadding = PaddingValues(horizontal = edgePadding(), vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(if (isTv) 18.dp else 10.dp),
        ) {
            items(hits, key = { "${it.channel.streamId}:${it.programme.start}" }) { h ->
                val p = h.programme
                val live = p.isLive(now)
                val catchup = p.end <= now && app.embertv.data.catchupAvailable(h.channel, p, now)
                FocusBox(
                    modifier = Modifier.width(if (isTv) 300.dp else 260.dp).height(if (isTv) 96.dp else 92.dp),
                    focusKey = "search:tv:${h.channel.streamId}:${p.start}",
                    shape = RoundedCornerShape(16.dp),
                    focusedScale = 1.05f,
                    color = Color(0x17FFFFFF),
                    focusedColor = Color.White,
                    onClick = { if (live) vm.playChannel(h.channel) else onDetails(h) },
                    onLongClick = { onDetails(h) },
                ) { focused ->
                    Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChannelLogo(h.channel.icon, h.channel.name, Modifier.size(width = 52.dp, height = 34.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                p.title,
                                style = Txt.Label.copy(fontWeight = FontWeight.SemiBold),
                                color = if (focused) Color.Black else Ember.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                when {
                                    live -> LiveTag()
                                    catchup -> Icon(EmberIcons.Catchup, "On catch-up", tint = if (focused) Color.Black else Ember.Text, modifier = Modifier.size(14.dp))
                                    else -> {}
                                }
                                if (live || catchup) Spacer(Modifier.width(6.dp))
                                Text(
                                    if (live) leftLabel((p.end - now + 59) / 60) else "${formatDay(p.start, now)} ${formatClock(p.start)}",
                                    style = Txt.Caption,
                                    color = if (focused) Color(0xFF444448) else Ember.Dim,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                h.channel.name,
                                style = Txt.Caption,
                                color = if (focused) Color(0xFF555559) else Ember.Faint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MovieShelf(vm: AppViewModel, title: String, movies: List<Movie>, keyPrefix: String) {
    Column {
        SectionHeader(title, Modifier.padding(start = edgePadding()))
        Shelf(
            contentPadding = PaddingValues(horizontal = edgePadding(), vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            items(movies, key = { it.streamId }) { m ->
                PosterCard(
                    title = m.name,
                    image = m.poster,
                    focusKey = "$keyPrefix:mv:${m.streamId}",
                    modifier = Modifier.width(if (LocalIsTv.current) 140.dp else 118.dp),
                    badge = badgeText(m.qualities()),
                    favourite = vm.favKeys.contains(favouriteKey(ContentType.MOVIE, m.streamId)),
                    opens = Screen.MovieDetail(m),
                    onClick = { vm.push(Screen.MovieDetail(m)) },
                    onLongClick = { vm.holdMovie(m, "$keyPrefix:mv:${m.streamId}", movies.map { "$keyPrefix:mv:${it.streamId}" }, mine = keyPrefix == "fav") },
                )
            }
        }
    }
}

@Composable
private fun SeriesShelf(vm: AppViewModel, title: String, series: List<Series>, keyPrefix: String) {
    Column {
        SectionHeader(title, Modifier.padding(start = edgePadding()))
        Shelf(
            contentPadding = PaddingValues(horizontal = edgePadding(), vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            items(series, key = { it.seriesId }) { s ->
                PosterCard(
                    title = s.name,
                    image = s.cover,
                    focusKey = "$keyPrefix:sr:${s.seriesId}",
                    modifier = Modifier.width(if (LocalIsTv.current) 140.dp else 118.dp),
                    badge = badgeText(s.qualities()),
                    favourite = vm.favKeys.contains(favouriteKey(ContentType.SERIES, s.seriesId)),
                    opens = Screen.SeriesDetail(s),
                    onClick = { vm.push(Screen.SeriesDetail(s)) },
                    onLongClick = { vm.holdSeries(s, "$keyPrefix:sr:${s.seriesId}", series.map { "$keyPrefix:sr:${it.seriesId}" }, mine = keyPrefix == "fav") },
                )
            }
        }
    }
}

// ---------------- Search ----------------

/** Under an empty search box: the last few searches, one press to run again. */
@Composable
private fun RecentSearches(vm: AppViewModel) {
    Column(Modifier.padding(horizontal = edgePadding()).widthIn(max = 680.dp)) {
        Spacer(Modifier.height(6.dp))
        SheetSection("Recent searches")
        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (q in vm.recentSearches) {
                FocusBox(
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    focusKey = "search:recent:$q",
                    shape = RoundedCornerShape(14.dp),
                    focusedScale = 1.02f,
                    color = Color(0x12FFFFFF),
                    focusedColor = Color.White,
                    onClick = { vm.searchQuery = q },
                ) { focused ->
                    Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(EmberIcons.Search, contentDescription = null, tint = if (focused) Color.Black else Ember.Dim, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(q, style = Txt.Body, color = if (focused) Color.Black else Ember.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            GlassButton("Clear recent searches", EmberIcons.Close) { vm.clearRecentSearches() }
        }
    }
}

@Composable
fun SearchSection(vm: AppViewModel) {
    val repo = vm.repo ?: return
    val query = vm.searchQuery.trim()
    var editing by remember { mutableStateOf(false) }

    // Download the full lists as soon as Search opens (channels first: the smallest), so results are
    // quick by the time anything's typed. Each kind is ready (true) independently.
    var ready by remember(repo, vm.reloadToken) { mutableStateOf(emptySet<ContentType>()) }
    LaunchedEffect(repo, vm.reloadToken) {
        for (kind in listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES)) {
            launch {
                try {
                    repo.prepareSearch(kind)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Searching will try again (and say if it can't).
                }
                ready = ready + kind
            }
        }
    }

    // Results per kind, shown as each arrives. null = still working on it.
    var channels by remember { mutableStateOf<List<Channel>?>(null) }
    var movies by remember { mutableStateOf<List<Movie>?>(null) }
    var series by remember { mutableStateOf<List<Series>?>(null) }
    LaunchedEffect(query, vm.reloadToken) {
        channels = null
        movies = null
        series = null
        if (query.length < 2) return@LaunchedEffect
        delay(250)
        suspend fun <T> safely(block: suspend () -> List<T>): List<T> = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        coroutineScope {
            launch { channels = safely { repo.searchChannels(query) } }
            launch { movies = safely { repo.searchMovies(query) } }
            launch { series = safely { repo.searchSeries(query) } }
        }
    }

    // What's on TV: programme titles in the guide, found a channel at a time. Starts once films and
    // series are in, so it doesn't hold them up.
    var onTv by remember { mutableStateOf<List<app.embertv.data.ProgrammeHit>>(emptyList()) }
    var onTvProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var programmeDetails by remember { mutableStateOf<app.embertv.data.ProgrammeHit?>(null) }
    val now = LocalNow.current
    val listsReady = movies != null && series != null
    LaunchedEffect(query, listsReady) {
        onTv = emptyList()
        onTvProgress = null
        if (query.length < 3 || !listsReady) return@LaunchedEffect
        delay(400)
        val first = (vm.favourites.filter { it.type == ContentType.LIVE }.map { it.id } + vm.recentChannels.map { it.id }).distinct()
        app.embertv.data.ProgrammeSearch.search(repo, query, now, first) { checked, total, hits ->
            onTv = hits
            onTvProgress = checked to total
        }
        onTvProgress = null
    }

    Column(Modifier.fillMaxSize()) {
        val voice = rememberVoiceInput("Say a channel, movie or series") { vm.searchQuery = it }
        Row(
            Modifier.padding(start = edgePadding(), end = edgePadding(), top = LocalContentPadding.current.calculateTopPadding() + 10.dp).fillMaxWidth().widthIn(max = 680.dp),
        ) {
            EntryRow(
                label = "",
                value = vm.searchQuery,
                placeholder = "Search channels, movies, series and what's on TV",
                focusKey = "search:box",
                modifier = Modifier.weight(1f),
                onClick = { editing = true },
            )
            if (voice != null) {
                Spacer(Modifier.width(10.dp))
                FocusBox(
                    modifier = Modifier.size(56.dp),
                    focusKey = "search:mic",
                    shape = CircleShape,
                    color = Color(0x17FFFFFF),
                    focusedColor = Color.White,
                    onClick = voice,
                ) { focused ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(EmberIcons.Mic, "Search by voice", tint = if (focused) Color.Black else Ember.Text, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
        val ch = channels
        val mv = movies
        val sr = series
        val stillLooking = ch == null || mv == null || sr == null
        val anything = !ch.isNullOrEmpty() || !mv.isNullOrEmpty() || !sr.isNullOrEmpty() || onTv.isNotEmpty() || onTvProgress != null
        // A search that found something is remembered, once it's been on screen a moment.
        LaunchedEffect(query, anything && !stillLooking) {
            if (query.length >= 2 && anything && !stillLooking) {
                delay(2_000)
                vm.noteSearch(query)
            }
        }
        when {
            query.length < 2 && vm.recentSearches.isNotEmpty() -> RecentSearches(vm)
            query.length < 2 -> EmptyView(
                if (ready.size < 3) "Getting your channels, movies and series ready to search… You can start typing."
                else "Press OK on the search box and type at least two letters to search everything your provider offers, including what's on TV this week."
            )
            !anything && stillLooking -> LoadingView(
                text = when {
                    ContentType.MOVIE !in ready || ContentType.SERIES !in ready -> "Loading your movies and series to search (only the first time)…"
                    else -> "Searching…"
                }
            )
            anything -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = LocalContentPadding.current.calculateBottomPadding() + 48.dp),
                verticalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                if (!ch.isNullOrEmpty()) item(key = "s-ch") { ChannelShelf(vm, "Channels", ch, "search") }
                if (onTv.isNotEmpty() || onTvProgress != null) item(key = "s-tv") {
                    ProgrammeShelf(vm, onTv, onTvProgress, now) { programmeDetails = it }
                }
                if (!mv.isNullOrEmpty()) item(key = "s-mv") { MovieShelf(vm, "Movies", mv, "search") }
                if (!sr.isNullOrEmpty()) item(key = "s-sr") { SeriesShelf(vm, "Series", sr, "search") }
                if (stillLooking) item(key = "s-more") {
                    Text(
                        "Still searching " + listOfNotNull(if (mv == null) "movies" else null, if (sr == null) "series" else null, if (ch == null) "channels" else null).joinToString(" and ") + "…",
                        style = Txt.Caption,
                        color = Ember.Faint,
                        modifier = Modifier.padding(start = edgePadding()),
                    )
                }
            }
            else -> EmptyView("Nothing matches \"$query\".")
        }
    }

    programmeDetails?.let { h ->
        ProgrammeDialog(vm, GuideFocus(h.channel, h.programme), listOf(h.channel)) { programmeDetails = null }
    }

    if (editing) {
        TextEntryDialog(
            title = "Search",
            value = vm.searchQuery,
            onValueChange = { vm.searchQuery = it },
            placeholder = "Channel, movie or series name",
            imeAction = ImeAction.Search,
            onDone = { editing = false },
        )
    }
}

// ---------------- Pop-ups for Settings ----------------

/** Settings → My leagues: tick the competitions Live Sport Now shows first. */
@Composable
internal fun LeaguePicker(vm: AppViewModel, onDone: () -> Unit) {
    val isTv = LocalIsTv.current
    SheetDialog(onDismissRequest = onDone) {
        DialogBackdropBlur()
        Column(
            Modifier
                .width(if (isTv) 560.dp else 440.dp)
                .heightIn(max = if (isTv) 520.dp else 640.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(if (isTv) 24.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle("My leagues", eyebrow = "Live Sport Now", subtitle = "Ticked competitions come first on Home")
            Spacer(Modifier.height(16.dp))
            androidx.compose.foundation.lazy.LazyColumn(
                Modifier.width(if (isTv) 400.dp else 400.dp).weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                item(key = "english") {
                    SheetOption(
                        "Just English football",
                        focusKey = "leagues:english",
                        subtitle = "Premier League, the EFL and the cups",
                        autoFocus = isTv,
                    ) {
                        vm.chooseSportLeagues(app.embertv.data.DEFAULT_SPORT_LEAGUES)
                    }
                }
                items(app.embertv.data.LEAGUES, key = { it.code }) { l ->
                    val on = l.code in vm.sportLeagues
                    SheetOption(
                        l.name,
                        focusKey = "leagues:${l.code}",
                        trailing = { dark -> if (on) CheckMark(dark) },
                    ) { vm.setSportLeague(l.code, !on) }
                }
                item(key = "others") {
                    SheetOption(
                        "Other leagues too",
                        focusKey = "leagues:others",
                        subtitle = if (vm.sportOthers) "Shown after yours" else "Hidden: only your leagues",
                        trailing = { dark ->
                            Text(if (vm.sportOthers) "On" else "Off", style = Txt.Label, color = if (dark) Color.Black else Ember.Dim)
                        },
                    ) { vm.toggleSportOthers() }
                }
                item(key = "done") {
                    SheetOption("Done", focusKey = "leagues:done", primary = true, onClick = onDone)
                }
            }
        }
    }
}

/** Settings → Audio & subtitles: two choices in one Apple-style sheet. */
@Composable
internal fun AudioSubtitlesSheet(vm: AppViewModel, onDone: () -> Unit) {
    val isTv = LocalIsTv.current
    SheetDialog(onDismissRequest = onDone) {
        DialogBackdropBlur()
        Column(
            Modifier
                .width(if (isTv) 520.dp else 440.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(if (isTv) 24.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle("Audio & subtitles", eyebrow = "Watching", subtitle = "Used when a channel or video offers a choice. Changes apply from the next one you play.")
            Spacer(Modifier.height(20.dp))
            Column(Modifier.width(if (isTv) 380.dp else 400.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetOption(
                    "Audio",
                    focusKey = "audiosubs:audio",
                    subtitle = if (vm.audioLanguage.isEmpty()) "The stream's own choice" else "English when there's a choice",
                    autoFocus = isTv,
                    trailing = { dark -> Text(if (vm.audioLanguage.isEmpty()) "Default" else "English", style = Txt.Label, color = if (dark) Color.Black else Ember.Dim) },
                ) { vm.cycleAudioLanguage() }
                SheetOption(
                    "Subtitles",
                    focusKey = "audiosubs:subs",
                    subtitle = if (vm.subtitleMode == "off") "Off unless you turn them on" else "On automatically when there are English ones",
                    trailing = { dark -> Text(if (vm.subtitleMode == "off") "Off" else "English", style = Txt.Label, color = if (dark) Color.Black else Ember.Dim) },
                ) { vm.cycleSubtitles() }
                SheetOption("Done", focusKey = "audiosubs:done", primary = true, onClick = onDone)
            }
        }
    }
}

/** Settings → Background: a swatch for each look. Choosing one changes the app straight away. */
@Composable
internal fun BackdropPicker(vm: AppViewModel, onDone: () -> Unit) {
    val isTv = LocalIsTv.current
    SheetDialog(onDismissRequest = onDone) {
        DialogBackdropBlur()
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .heightIn(max = if (isTv) 520.dp else 640.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle("Background", eyebrow = vm.profile?.name, subtitle = "Pick a colour. You'll see it change behind this")
            Spacer(Modifier.height(16.dp))
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (b in BACKDROPS) {
                    val chosen = Ember.backdrop.id == b.id
                    SheetOption(
                        b.name,
                        focusKey = "backdrop:${b.id}",
                        autoFocus = chosen,
                        leading = { _ -> BackdropSwatch(b) },
                        trailing = { dark -> if (chosen) CheckMark(dark) },
                    ) { vm.chooseBackdrop(b) }
                }
            }
            Spacer(Modifier.height(16.dp))
            GlassButton("Done", EmberIcons.Check, onClick = onDone)
        }
    }
}

/** A little round preview of a background: its glow fading into its base colour. */
@Composable
private fun BackdropSwatch(b: AppBackground) {
    Box(
        Modifier
            .size(34.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(b.swatch, b.bg)))
            .border(0.8.dp, Color(0x40FFFFFF), androidx.compose.foundation.shape.CircleShape)
    )
}
