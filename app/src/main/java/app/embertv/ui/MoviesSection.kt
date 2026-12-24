package app.embertv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.embertv.data.ALL
import app.embertv.data.Category
import app.embertv.data.ContentType
import app.embertv.data.FAVOURITES
import app.embertv.data.RECENT
import app.embertv.data.Movie
import app.embertv.data.Repository
import app.embertv.data.favouriteKey
import app.embertv.data.toMovie

@Composable
fun MoviesSection(vm: AppViewModel) {
    val repo = vm.repo ?: return
    val section = vm.movies
    val cats by rememberQuietLoad(vm.vodVersion, repo, vm.reloadToken) { repo.movieCategories() }
    when (val c = cats) {
        is LoadResult.Loading -> SkeletonPage(posters = true)
        is LoadResult.Err -> ErrorView(c.message) { vm.reload() }
        is LoadResult.Ok -> {
            val categories = remember(c.value) {
                listOf(Category(FAVOURITES, "Favourites"), Category(RECENT, "Recently added"), Category(ALL, "All movies")) + c.value
            }
            val selectedId = section.categoryId ?: c.value.firstOrNull()?.id ?: ALL
            val select = rememberCategorySelector(section)
            Row(Modifier.fillMaxSize().padding(start = 44.dp, end = 40.dp, top = 6.dp)) {
                CategoryRail(
                    categories = categories,
                    selectedId = selectedId,
                    state = section.rail,
                    keyPrefix = "movies",
                    onFocusCategory = { select(it.id, false) },
                    onSelectCategory = { select(it.id, true) },
                    ready = section.listIn,
                )
                Spacer(Modifier.width(24.dp))
                MovieGrid(vm, repo, selectedId, categories.firstOrNull { it.id == selectedId }?.name?.removePrefix("★  ") ?: "Movies", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MovieGrid(vm: AppViewModel, repo: Repository, categoryId: String, groupName: String, modifier: Modifier) {
    val favSnapshot = if (categoryId == FAVOURITES) vm.favourites.filter { it.type == ContentType.MOVIE } else null
    val load by rememberQuietLoad(vm.vodVersion, repo, categoryId, vm.reloadToken, favSnapshot) {
        favSnapshot?.map { it.toMovie() } ?: repo.movies(categoryId)
    }
    when (val r = load) {
        is LoadResult.Loading -> Box(modifier) {
            SkeletonPosters(Modifier.fillMaxSize())
            // The whole-library pages download every film at once, which can take a while.
            if (categoryId == ALL || categoryId == RECENT) {
                // What it's doing and for how long, so a slow step is easy to spot.
                val status by androidx.compose.runtime.produceState("", categoryId) {
                    val started = System.currentTimeMillis()
                    while (true) {
                        val secs = (System.currentTimeMillis() - started) / 1000
                        value = (repo.loadNote.ifBlank { "Getting all your movies" }) + "… ${secs}s"
                        kotlinx.coroutines.delay(1_000)
                    }
                }
                Text(
                    status,
                    style = Txt.Caption,
                    color = Ember.Dim,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp),
                )
            }
        }
        is LoadResult.Err -> {
            ListIsIn(vm.movies, categoryId)
            ErrorView(r.message, modifier, autoFocus = false) { vm.reload() }
        }
        is LoadResult.Ok -> {
            val movies = r.value
            val sorted = remember(movies, vm.movieSort) { sortMovies(movies, vm.movieSort) }
            if (movies.isEmpty()) {
                EmptyView(
                    if (categoryId == FAVOURITES) "${holdPrompt()} any movie to add it to your favourites."
                    else "No movies in this category.",
                    modifier,
                )
            } else {
                ListIsIn(vm.movies, categoryId)
                val sortedKeys = remember(sorted) { uniqueKeys(sorted) { it.streamId } }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 100.dp),
                    state = vm.movies.grid(categoryId),
                    modifier = modifier.fillMaxHeight(),
                    contentPadding = PaddingValues(top = 14.dp, bottom = 48.dp, start = 10.dp, end = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    // The group's name big and bold, how many there are, and the sort button on the right.
                    item(key = "sort", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
                            Column(Modifier.weight(1f)) {
                                Text(groupName, style = Txt.LargeTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${sorted.size} " + if (sorted.size == 1) "movie" else "movies", style = Txt.Label, color = Ember.Dim)
                            }
                            SortChip(sortName(vm.movieSort), "movie:$categoryId:sort") { vm.cycleMovieSort() }
                        }
                    }
                    itemsIndexed(sorted, key = { i, _ -> sortedKeys[i] }) { _, m ->
                        PosterCard(
                            // The year goes underneath, with the rating, rather than in the title.
                            title = m.name.replace(TRAILING_YEAR, ""),
                            image = m.poster,
                            focusKey = "movie:$categoryId:${m.streamId}",
                            subtitle = listOfNotNull(app.embertv.data.Versions.year(m.name), ratingLabel(m.rating)).joinToString(" · ").ifEmpty { null },
                            badge = badgeText(m.qualities()),
                            favourite = vm.favKeys.contains(favouriteKey(ContentType.MOVIE, m.streamId)),
                            watched = vm.movieWatched(m),
                            opens = Screen.MovieDetail(m),
                            onClick = { vm.push(Screen.MovieDetail(m)) },
                            onLongClick = {
                                val mine = categoryId == FAVOURITES
                                val keys = if (mine) sorted.map { "movie:$categoryId:${it.streamId}" } else emptyList()
                                vm.holdMovie(m, "movie:$categoryId:${m.streamId}", keys, mine, otherwise = "movies:cat:$categoryId")
                            },
                        )
                    }
                }
            }
        }
    }
}

/** "(2024)" at the end of a title (shown underneath instead). */
private val TRAILING_YEAR = Regex("\\s*[(\\[]\\d{4}[)\\]]\\s*$")

/** Full-bleed backdrop with the scrims that keep text readable over any artwork. */
@Composable
fun Backdrop(url: String) {
    // The poster stands in until the wide artwork arrives, then is held until that's in.
    val last = remember { arrayOf(url) }
    val hold = last[0].takeIf { it != url }
    androidx.compose.runtime.SideEffect { last[0] = url }
    Box(Modifier.fillMaxSize()) {
        NetImage(url, Modifier.fillMaxSize().settleIn(), holdFrom = hold)
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0f to Ember.Bg,
                    0.45f to Ember.Bg.copy(alpha = 0.88f),
                    1f to Ember.Bg.copy(alpha = 0.15f),
                )
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0.55f to Color.Transparent, 1f to Ember.Bg)
            )
        )
    }
}

@Composable
fun MovieDetailScreen(vm: AppViewModel, movie: Movie) {
    val repo = vm.repo ?: return
    val load by rememberLoad(repo, movie.streamId) { repo.movieInfo(movie.streamId) }
    val info = (load as? LoadResult.Ok)?.value
    val key = "movie:${movie.streamId}"
    val resume = remember(key, vm.stack.size, vm.versionsOf(movie).size) { vm.moviePosition(movie) }
    LaunchedEffect(movie.streamId) { vm.loadVersions(movie) }
    val isFav = vm.isFavourite(ContentType.MOVIE, movie.streamId)
    val backdrop = info?.backdrop?.takeIf { it.isNotBlank() } ?: info?.poster?.takeIf { it.isNotBlank() } ?: movie.poster
    val poster = info?.poster?.takeIf { it.isNotBlank() } ?: movie.poster
    // Cast photos, trailer and suggestions (TMDB when set up), then more like it from the library.
    val extras by produceState<app.embertv.data.Extras?>(null, movie.streamId, info, vm.tmdbKey) { value = vm.movieExtras(movie, info) }
    val more by produceState<List<Movie>>(emptyList(), movie.streamId, extras) { value = vm.moreLikeThis(movie, extras) }
    val trailer = info?.trailer?.takeIf { it.isNotBlank() } ?: extras?.trailer?.takeIf { it.isNotBlank() }

    Box(Modifier.fillMaxSize().background(Ember.Bg)) {
        Backdrop(backdrop)
        val pageList = androidx.compose.foundation.lazy.rememberLazyListState()
        val pageScope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), state = pageList) {
        item(key = "hero") {
        // At least a full screen, but taller when the words need it (bigger text, long plots), so
        // the title is never pushed off the top.
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp)
                .padding(horizontal = 64.dp, vertical = 36.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).riseIn(0)) {
                Text(movie.name, style = Txt.Hero, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                val meta = listOfNotNull(
                    if (vm.movieWatched(movie)) "Watched" else null,
                    info?.year?.takeIf { it.isNotBlank() },
                    info?.duration?.takeIf { it.isNotBlank() }?.let { prettyDuration(it) },
                    ratingLabel(info?.rating ?: movie.rating),
                    info?.genre?.takeIf { it.isNotBlank() },
                ).joinToString("   ·   ")
                if (meta.isNotEmpty()) Text(meta, style = Txt.Label, color = Ember.Dim)
                val movieQualities = movie.copy(versions = vm.versionsOf(movie)).qualities()
                if (movieQualities.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    QualityChips(movieQualities, plan = vm.qualityPlan)
                }
                Spacer(Modifier.height(18.dp))
                when {
                    load is LoadResult.Loading -> SkeletonLines(Modifier.width(520.dp))
                    info != null && info.plot.isNotBlank() -> Text(
                        info.plot,
                        style = Txt.Body,
                        color = Ember.Text.copy(alpha = 0.9f),
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(560.dp),
                    )
                }
                if (info != null && (info.cast.isNotBlank() || info.director.isNotBlank())) {
                    Spacer(Modifier.height(14.dp))
                    if (info.director.isNotBlank()) {
                        Text("Director  ${info.director}", style = Txt.Caption, color = Ember.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (info.cast.isNotBlank()) {
                        Text(
                            // "A,B,C" from the provider reads better as "A, B, C".
                            "Starring  ${info.cast.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")}",
                            style = Txt.Caption,
                            color = Ember.Dim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(560.dp),
                        )
                    }
                }
                Spacer(Modifier.height(30.dp))
                // Once the page has opened and settled, make sure the title's showing (when it all fits).
                var buttonsFocused by remember { mutableStateOf(false) }
                LaunchedEffect(buttonsFocused) {
                    if (buttonsFocused) {
                        kotlinx.coroutines.delay(1_000)
                        val info0 = pageList.layoutInfo
                        val hero = info0.visibleItemsInfo.firstOrNull { it.index == 0 }
                        val moved = pageList.firstVisibleItemIndex != 0 || pageList.firstVisibleItemScrollOffset != 0
                        if (buttonsFocused && moved && hero != null && hero.size <= info0.viewportEndOffset - info0.viewportStartOffset) {
                            pageList.animateScrollToItem(0)
                        }
                    }
                }
                Row(
                    // Back on the buttons: slide back to the top so the title shows (when it all fits).
                    Modifier.onFocusChanged { state ->
                        buttonsFocused = state.hasFocus
                        if (state.hasFocus) pageScope.launch {
                            val info0 = pageList.layoutInfo
                            val hero = info0.visibleItemsInfo.firstOrNull { it.index == 0 }
                            if (hero != null && hero.size <= info0.viewportEndOffset - info0.viewportStartOffset) pageList.animateScrollToItem(0)
                        }
                    },
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (resume > 0) {
                        TvButton(
                            "Resume from ${formatMs(resume)}",
                            icon = "▶",
                            focusKey = "detail:primary",
                            autoFocus = true,
                            onClick = { vm.playMovie(movie, fromStart = false) },
                        )
                        TvButton(
                            "Start over",
                            icon = "↺",
                            focusKey = "detail:start",
                            onClick = { vm.playMovie(movie, fromStart = true) },
                        )
                    } else {
                        TvButton(
                            "Play",
                            icon = "▶",
                            focusKey = "detail:primary",
                            autoFocus = true,
                            onClick = { vm.playMovie(movie, fromStart = true) },
                        )
                    }
                    // Pick the quality yourself, whatever Settings says.
                    if (movieQualities.size > 1) {
                        TvButton("Quality", focusKey = "detail:quality", onClick = { vm.chooseMovieQuality(movie, fromStart = resume <= 0) })
                    }
                    if (trailer != null) {
                        TvButton("Trailer", icon = "▷", focusKey = "detail:trailer", onClick = { vm.playTrailer(trailer) })
                    }
                    TvButton(
                        if (isFav) "In favourites" else "Favourite",
                        icon = if (isFav) "★" else "☆",
                        focusKey = "detail:fav",
                        onClick = { vm.toggleFavourite(vm.favouriteOf(movie)) },
                    )
                }
                if (extras?.cast?.isNotEmpty() == true || more.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp))
                    RemoteHints(listOf(Hint("▼", "Cast and more like this")))
                }
            }
            Spacer(Modifier.width(48.dp))
            Box(
                Modifier
                    .riseIn(1)
                    .width(230.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(16.dp))
            ) {
                Placeholder(movie.name, Modifier.fillMaxSize(), fontSizeSp = 34)
                NetImage(poster, Modifier.fillMaxSize())
            }
        }
        }
        item(key = "cast") { CastRow(extras?.cast.orEmpty(), 64.dp) }
        item(key = "more") { MoreMoviesRow(vm, more, 64.dp) }
        item(key = "end") { Spacer(Modifier.height(48.dp)) }
        }
    }
}
