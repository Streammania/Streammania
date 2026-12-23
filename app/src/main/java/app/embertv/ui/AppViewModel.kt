package app.embertv.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.embertv.data.Account
import app.embertv.data.AccountInfo
import app.embertv.data.Category
import app.embertv.data.CategoryRules
import app.embertv.data.Channel
import app.embertv.data.categoryRuleKey
import app.embertv.data.looksKidsFriendly
import app.embertv.data.pinHash
import app.embertv.data.ContentType
import app.embertv.data.DEFAULT_USER_AGENT
import app.embertv.data.Episode
import app.embertv.data.Quality
import app.embertv.data.Versions
import app.embertv.data.Favourite
import app.embertv.data.HistoryEntry
import app.embertv.data.MAIN_PROFILE
import app.embertv.data.Profile
import app.embertv.data.Programme
import app.embertv.data.Reminder
import app.embertv.data.Match
import app.embertv.data.MatchHit
import app.embertv.data.MatchState
import app.embertv.data.ScoresClient
import app.embertv.data.Team
import app.embertv.data.Tmdb
import app.embertv.CrashNote
import app.embertv.data.toChannel
import app.embertv.data.FoundTv
import app.embertv.data.TvFinder
import app.embertv.data.TvLinkClient
import app.embertv.data.TvLinkServer
import app.embertv.data.cupsFor
import app.embertv.data.nowSeconds
import app.embertv.data.UpdateInfo
import app.embertv.data.Updates
import app.embertv.data.Movie
import app.embertv.data.Prefs
import app.embertv.data.Repository
import app.embertv.data.Series
import app.embertv.data.XtreamClient
import app.embertv.data.favouriteKey
import app.embertv.data.normalizeServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.embertv.data.DetailCache
import app.embertv.Alert
import app.embertv.Alerts
import app.embertv.data.WeatherNow
import app.embertv.data.WeatherPlace
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withPermit

sealed interface Screen {
    data object Home : Screen
    data class MovieDetail(val movie: Movie) : Screen
    data class SeriesDetail(val series: Series) : Screen
    data class PlayLive(val channels: List<Channel>, val index: Int) : Screen
    data class PlayVod(val items: List<VodItem>, val index: Int, val startMs: Long) : Screen
    data class Catchup(val channel: Channel) : Screen
    /** Two or four channels at once; [pool] is what the empty pictures can be filled from. */
    data class MultiView(val channels: List<Channel>, val pool: List<Channel>) : Screen
}

const val CATCHUP_PREFIX = "catchup:"

/** A title with several qualities, waiting for one to be picked. */
sealed interface VersionChoice {
    val title: String
    val qualities: List<app.embertv.data.Quality>
    val names: List<String>

    data class ForMovie(override val title: String, val versions: List<Movie>, val startAt: Long) : VersionChoice {
        override val qualities get() = versions.map { it.quality }
        override val names get() = versions.map { it.name }
    }

    data class ForEpisode(
        override val title: String,
        val versions: List<Series>,
        val from: Series,
        val episodes: List<Episode>,
        val index: Int,
        val fromStart: Boolean,
    ) : VersionChoice {
        override val qualities get() = versions.map { it.quality }
        override val names get() = versions.map { it.name }
    }

    /** Which copy of a channel to watch (FHD, HD, SD), asked before it opens. */
    data class ForChannel(
        override val title: String,
        val copies: List<Channel>,
        val channels: List<Channel>,
        val index: Int,
    ) : VersionChoice {
        override val qualities get() = copies.map { c ->
            when (channelParts(c.name).second) {
                "4K" -> app.embertv.data.Quality.UHD
                "FHD" -> app.embertv.data.Quality.FHD
                "HD" -> app.embertv.data.Quality.HD
                "SD" -> app.embertv.data.Quality.SD
                else -> app.embertv.data.Quality.UNKNOWN
            }
        }
        override val names get() = copies.map { it.name }
    }
}

/** Something happening in a followed team's match. [good] is true when it's our team who scored. */
data class TeamAlert(val kind: Kind, val match: app.embertv.data.Match, val good: Boolean?, val id: Long = System.nanoTime()) {
    enum class Kind { KICK_OFF, GOAL, FULL_TIME }
}

data class VodItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val url: String,
    val seriesId: Int? = null,
    val episodeId: Int? = null,
    // For Continue Watching
    val contentId: Int = 0,
    val image: String = "",
    val seriesCover: String = "",
    val ext: String = "",
)

/** Tab numbers, shared by the TV and phone layouts. Home is first, so the app opens on it. */
object Tabs {
    const val HOME = 0
    const val LIVE = 1
    const val GUIDE = 2
    const val MOVIES = 3
    const val SERIES = 4
    const val FAVOURITES = 5
    const val SEARCH = 6
    const val SETTINGS = 7
}

data class Notice(val text: String, val id: Long = System.nanoTime())

/** UI state for one browsable section, kept here so it survives opening a player or detail page. */
class SectionState {
    var categoryId by mutableStateOf<String?>(null)
    /** Whether the chosen category's list is in (see ListIsIn). */
    var listIn by mutableStateOf(false)
    val rail = LazyListState()
    private val lists = HashMap<String, LazyListState>()
    private val grids = HashMap<String, LazyGridState>()

    fun list(category: String): LazyListState = lists.getOrPut(category) { LazyListState() }
    fun grid(category: String): LazyGridState = grids.getOrPut(category) { LazyGridState() }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)

    var account by mutableStateOf<Account?>(null)
        private set
    var repo by mutableStateOf<Repository?>(null)
        private set
    var accountInfo by mutableStateOf<AccountInfo?>(null)
        private set
    var loggingIn by mutableStateOf(false)
        private set
    var loginError by mutableStateOf<String?>(null)
        private set

    // Navigation: a simple stack, plus the item to re-focus when we come back.
    val stack = mutableStateListOf<Screen>(Screen.Home)
    private val returnKeys = ArrayList<String?>()
    var lastFocusKey: String? = null
    var restoreFocusKey by mutableStateOf<String?>(null)
    var restoreClaimed = false

    var tab by mutableIntStateOf(Tabs.HOME)
    var home = SectionState()
        private set
    var live = SectionState()
        private set
    var guide = SectionState()
        private set
    /** True while the TV guide's grid has the highlight, so the tab bar tucks away. */
    var guideFullScreen by mutableStateOf(false)
    var movies = SectionState()
        private set
    var series = SectionState()
        private set
    var searchQuery by mutableStateOf("")

    var reloadToken by mutableIntStateOf(0)
        private set
    var notice by mutableStateOf<Notice?>(null)
        private set

    var streamFormat by mutableStateOf(prefs.streamFormat)
        private set
    var userAgent by mutableStateOf(prefs.userAgent)
        private set
    var invertZap by mutableStateOf(prefs.invertZap)
        private set

    var matchFrameRate by mutableStateOf(prefs.matchFrameRate)
        private set

    // ---- Browsing on a TV ----

    var compactLists by mutableStateOf(prefs.compactLists)
        private set
    var livePreview by mutableStateOf(prefs.livePreview)
        private set

    fun toggleCompactLists() {
        compactLists = !compactLists
        prefs.compactLists = compactLists
    }

    fun toggleLivePreview() {
        livePreview = !livePreview
        prefs.livePreview = livePreview
    }

    // ---- Watched ----

    /** Films and episodes this profile has finished. */
    var watchedKeys by mutableStateOf<Set<String>>(emptySet())
        private set

    fun isWatched(key: String): Boolean = key in watchedKeys

    /** Watched in any of its qualities. */
    fun movieWatched(m: Movie): Boolean = (versionsOf(m).map { it.streamId } + m.streamId).any { "movie:$it" in watchedKeys }

    private fun markWatched(key: String) {
        if (key in watchedKeys || key.startsWith(CATCHUP_PREFIX)) return
        var next = LinkedHashSet(watchedKeys).apply { add(key) }.toSet()
        if (next.size > 3000) next = next.drop(next.size - 3000).toSet()
        watchedKeys = next
        prefs.watched = next
    }

    /** Continue Watching's menu: finished with it, so the next episode takes its place. */
    fun markEntryWatched(e: HistoryEntry) {
        val series = e.type == ContentType.SERIES
        prefs.savePosition(e.key, 0L, e.durationMs)
        if (series) prefs.setLastEpisode(e.seriesId, e.id)
        markFinished(
            VodItem(
                key = e.key,
                title = e.title,
                subtitle = e.subtitle,
                url = "",
                seriesId = if (series) e.seriesId else null,
                episodeId = if (series) e.id else null,
                contentId = e.id,
                image = e.image,
                seriesCover = e.seriesCover,
                ext = e.ext,
            )
        )
        notify("Marked as watched")
    }

    /** Marks a movie watched or not, in all its qualities. */
    fun setMovieWatched(m: Movie, on: Boolean) {
        val keys = (versionsOf(m).map { it.streamId } + m.streamId).distinct().map { "movie:$it" }
        if (on) {
            markWatched("movie:${m.streamId}")
            for (k in keys) {
                prefs.savePosition(k, 0L, 0L)
                if (history.any { it.key == k }) prefs.noteFinished(k)
                removeHistory(k, notifyUser = false)
            }
        } else {
            watchedKeys = watchedKeys - keys.toSet()
            prefs.watched = watchedKeys
        }
        notify(if (on) "Marked as watched" else "Marked as not watched")
    }

    /** The menu open over Home after holding OK on a tile, and where that tile is. */
    var holdMenu by mutableStateOf<HoldMenu?>(null)
    var holdFrom: androidx.compose.ui.geometry.Rect? = null
    /** Goes up when a Home row's last tile is taken away, so the highlight can be put somewhere. */
    var homeRowEmptied by mutableStateOf(0)

    /** Series in My Series with an episode added since you last opened them. */
    var freshSeries by mutableStateOf<Set<Int>>(emptySet())
        private set

    private fun openedSeries(ids: Collection<Int>) {
        if (ids.none { it in freshSeries }) return
        freshSeries = freshSeries - ids.toSet()
        prefs.freshSeries = freshSeries
    }

    /** Called when a film or episode plays to its end. */
    fun markFinished(item: VodItem) {
        if (item.key.startsWith(CATCHUP_PREFIX)) return
        markWatched(item.key)
        prefs.noteFinished(item.key)
        removeHistory(item.key, notifyUser = false)
        if (item.seriesId != null) queueNextEpisode(item)
    }

    /** Puts the episode after [item] at the front of Continue Watching on Home, like Apple TV. */
    private fun queueNextEpisode(item: VodItem) {
        val sid = item.seriesId ?: return
        val eid = item.episodeId ?: return
        val r = repo ?: return
        viewModelScope.launch {
            val info = r.peekSeriesInfo(sid) ?: try {
                r.seriesInfo(sid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch
            }
            val all = info.episodes.values.flatten()
            val current = all.firstOrNull { it.id == eid } ?: return@launch
            val next = info.episodes[current.season].orEmpty().sortedBy { it.number }.firstOrNull { it.number > current.number }
                ?: info.seasons.filter { it > current.season }.sorted()
                    .firstNotNullOfOrNull { s -> info.episodes[s]?.minByOrNull { it.number } }
                ?: return@launch
            val key = "ep:${next.id}"
            if (key in watchedKeys) return@launch
            // Already further along in that one? Leave Continue Watching as it is.
            if (history.any { it.key == key && it.positionMs > 0 }) return@launch
            val entry = HistoryEntry(
                key = key,
                type = ContentType.SERIES,
                id = next.id,
                seriesId = sid,
                title = item.title,
                subtitle = "Season ${next.season} · Episode ${next.number}  ${next.title}",
                image = next.image.ifBlank { info.backdrop.ifBlank { item.seriesCover } },
                seriesCover = item.seriesCover,
                ext = next.ext,
                positionMs = 0L,
                durationMs = 0L,
                updatedAt = System.currentTimeMillis(),
            )
            history.removeAll { it.type == ContentType.SERIES && it.seriesId == sid }
            history.add(0, entry)
            while (history.size > 30) history.removeAt(history.lastIndex)
            prefs.history = history.toList()
        }
    }

    // ---- HD / FHD / 4K versions ----

    var mergeVersions by mutableStateOf(prefs.mergeVersions)
        private set
    /** "ask", "best", "FHD" or "HD". */
    var qualityChoice by mutableStateOf(prefs.qualityChoice)
        private set
    /** Waiting for someone to pick a quality. */
    var choosingVersion by mutableStateOf<VersionChoice?>(null)
    // Every version found for a title, by "m:<id>" or "s:<id>" of the one shown.
    private val foundVersions = androidx.compose.runtime.mutableStateMapOf<String, List<Any>>()

    fun toggleMergeVersions() {
        mergeVersions = !mergeVersions
        prefs.mergeVersions = mergeVersions
        repo?.mergeVersions = mergeVersions
        foundVersions.clear()
        resetSections()
        reloadToken++
    }

    fun cycleQualityChoice() {
        val steps = listOf("ask", "best", "FHD", "HD")
        qualityChoice = steps[(steps.indexOf(qualityChoice) + 1) % steps.size]
        prefs.qualityChoice = qualityChoice
    }

    @Suppress("UNCHECKED_CAST")
    fun versionsOf(m: Movie): List<Movie> =
        (foundVersions["m:${m.streamId}"] as? List<Movie>)?.takeIf { it.size >= m.versions.size } ?: m.versions

    @Suppress("UNCHECKED_CAST")
    fun versionsOf(s: Series): List<Series> =
        (foundVersions["s:${s.seriesId}"] as? List<Series>)?.takeIf { it.size >= s.versions.size } ?: s.versions

    /** Looks for other qualities of a title (detail screens call this when they open). */
    /** Films whose other qualities have been looked for already. */
    private val checkedMovies = HashSet<Int>()

    suspend fun loadVersions(m: Movie) {
        val r = repo ?: return
        if (!mergeVersions) return
        val found = try {
            r.movieVersions(m)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        } catch (e: OutOfMemoryError) {
            return
        }
        checkedMovies += m.streamId
        if (found.size > 1) foundVersions["m:${m.streamId}"] = found
    }

    suspend fun loadVersions(s: Series) {
        val r = repo ?: return
        if (!mergeVersions) return
        val found = try {
            r.seriesVersions(s)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        } catch (e: OutOfMemoryError) {
            return
        }
        if (found.size > 1) foundVersions["s:${s.seriesId}"] = found
    }

    // ---- Changing quality while watching ----

    /** A quality the film or show playing also comes in. [versionId] is the film's or show's id. */
    class QualityChoice(val quality: Quality, val label: String, val versionId: Int, val ext: String)

    @Suppress("UNCHECKED_CAST")
    private fun knownMovieVersions(id: Int): List<Movie> {
        foundVersions.values.firstOrNull { l -> l.any { (it as? Movie)?.streamId == id } }?.let { return it.filterIsInstance<Movie>() }
        // The grouped lists know a film's other qualities; the raw ones list each copy on its own.
        val r = repo ?: return emptyList()
        val m = r.loadedMovieGroups().firstOrNull { it.versions.size > 1 && (it.streamId == id || it.versions.any { v -> v.streamId == id }) }
            ?: r.loadedMovies().firstOrNull { it.streamId == id }
            ?: return emptyList()
        return versionsOf(m).ifEmpty { listOf(m) }
    }

    private fun knownSeriesVersions(id: Int): List<Series> {
        foundVersions.values.firstOrNull { l -> l.any { (it as? Series)?.seriesId == id } }?.let { return it.filterIsInstance<Series>() }
        val r = repo ?: return emptyList()
        val s = r.loadedSeriesGroups().firstOrNull { it.versions.size > 1 && (it.seriesId == id || it.versions.any { v -> v.seriesId == id }) }
            ?: r.loadedSeries().firstOrNull { it.seriesId == id }
            ?: return emptyList()
        return versionsOf(s).ifEmpty { listOf(s) }
    }

    /** The other qualities of what's playing, best first; empty when there's only one. */
    suspend fun qualityChoicesFor(item: VodItem): List<QualityChoice> {
        if (!mergeVersions || item.key.startsWith(CATCHUP_PREFIX)) return emptyList()
        val sid = item.seriesId
        if (sid == null) {
            val id = item.contentId.takeIf { it > 0 } ?: return emptyList()
            var list = knownMovieVersions(id)
            if (list.size <= 1) {
                val m = repo?.loadedMovies()?.firstOrNull { it.streamId == id } ?: return emptyList()
                kotlinx.coroutines.withTimeoutOrNull(VERSION_CHECK_MS) { loadVersions(m) }
                list = knownMovieVersions(id)
            }
            if (list.size <= 1) return emptyList()
            return list.map { QualityChoice(it.quality, (listOf(it.quality.title) + Versions.extras(it.name)).joinToString(" · "), it.streamId, it.ext) }
        }
        var list = knownSeriesVersions(sid)
        if (list.size <= 1) {
            val s = repo?.loadedSeries()?.firstOrNull { it.seriesId == sid } ?: return emptyList()
            kotlinx.coroutines.withTimeoutOrNull(VERSION_CHECK_MS) { loadVersions(s) }
            list = knownSeriesVersions(sid)
        }
        if (list.size <= 1) return emptyList()
        return list.map { QualityChoice(it.quality, (listOf(it.quality.title) + Versions.extras(it.name)).joinToString(" · "), it.seriesId, "") }
    }

    /**
     * Where each item from [from] onwards plays in quality [c]: the film's other copy, or for a show
     * the same season and episode in the other copy. Null if it can't be worked out.
     */
    suspend fun urlsFor(c: QualityChoice, items: List<VodItem>, from: Int): Map<Int, String>? {
        val r = repo ?: return null
        val item = items.getOrNull(from) ?: return null
        val sid = item.seriesId ?: return mapOf(from to r.client.movieUrl(c.versionId, c.ext.ifBlank { item.ext }))
        return try {
            val here = r.peekSeriesInfo(sid) ?: r.seriesInfo(sid)
            val there = r.peekSeriesInfo(c.versionId) ?: r.seriesInfo(c.versionId)
            val herePlaces = here.episodes.values.flatten().associate { it.id to (it.season to it.number) }
            val thereEps = there.episodes.values.flatten().associateBy { it.season to it.number }
            val out = HashMap<Int, String>()
            for (i in from until items.size) {
                val place = herePlaces[items[i].episodeId ?: continue] ?: continue
                val ep = thereEps[place] ?: continue
                out[i] = r.client.episodeUrl(ep.id, ep.ext)
            }
            out.takeIf { from in it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Where to resume a film: the furthest point reached in any of its versions. */
    fun moviePosition(m: Movie): Long =
        (versionsOf(m).map { it.streamId } + m.streamId).distinct().maxOf { prefs.position("movie:$it") }

    /** The version to play without asking, or null to ask. [versions] are best first. */
    private fun autoVersion(qualities: List<Quality>): Int? = when (qualityChoice) {
        "best" -> 0
        "FHD", "HD" -> {
            val want = if (qualityChoice == "FHD") Quality.FHD.rank else Quality.HD.rank
            qualities.indexOfFirst { it.rank == want }.takeIf { it >= 0 }
                ?: qualities.indexOfFirst { it.rank in 1 until want }.takeIf { it >= 0 }
                ?: 0
        }
        else -> null
    }

    // ---- Other video players (VLC, MX Player…) ----

    /** Package of the app that plays everything, or "" for Streammania's own player. */
    var externalPlayer by mutableStateOf(prefs.externalPlayer)
        private set
    /** Something to open in another player once one is picked. */
    var pickingOtherPlayer by mutableStateOf<Screen?>(null)

    fun chooseExternalPlayer(pkg: String) {
        externalPlayer = pkg
        prefs.externalPlayer = pkg
        notify(if (pkg.isEmpty()) "Playing in Streammania" else "Playing in ${externalPlayerName()}")
    }

    fun externalPlayerName(): String {
        if (externalPlayer.isEmpty()) return "Streammania"
        return app.embertv.OtherPlayers.installed(getApplication()).firstOrNull { it.packageName == externalPlayer }?.label
            ?: "Streammania (other player not found)"
    }

    /** From inside a player: plays [screen] in the chosen app, or asks which one. */
    fun openElsewhere(screen: Screen) {
        val pkg = externalPlayer
        if (pkg.isNotEmpty() && app.embertv.OtherPlayers.isInstalled(getApplication(), pkg)) launchElsewhere(screen, pkg) else pickingOtherPlayer = screen
    }

    fun launchElsewhere(screen: Screen, pkg: String) {
        pickingOtherPlayer = null
        // Close Streammania's player first so the provider connection is free for the other app.
        val top = stack.last()
        val closing = top is Screen.PlayLive || top is Screen.PlayVod
        if (closing) pop()
        viewModelScope.launch {
            if (closing) kotlinx.coroutines.delay(500)
            if (!openExternally(screen, pkg)) notify("Couldn't open that player")
        }
    }

    /** Hands a channel or video to another app. Returns false if it couldn't be opened. */
    private fun openExternally(screen: Screen, pkg: String): Boolean {
        val ctx = getApplication<Application>()
        return when (screen) {
            is Screen.PlayLive -> {
                val c = screen.channels.getOrNull(screen.index) ?: return false
                val ok = app.embertv.OtherPlayers.open(ctx, pkg, liveUrl(c, false), c.name, 0L)
                if (ok) recordChannel(c)
                ok
            }
            is Screen.PlayVod -> {
                val item = screen.items.getOrNull(screen.index) ?: return false
                val title = listOf(item.title, item.subtitle.substringBefore("  ")).filter { it.isNotBlank() }.joinToString(" · ")
                app.embertv.OtherPlayers.open(ctx, pkg, item.url, title, screen.startMs)
            }
            else -> false
        }
    }

    /** 4K streams that don't say they're HDR (Settings → Playing → 4K picture). */
    var hdrHint by mutableStateOf(prefs.hdrHint)
        private set

    val hdrHintLabel: String
        get() = when (hdrHint) {
            "hlg" -> "HLG"
            "hdr10" -> "HDR10"
            "off" -> "Off"
            else -> "Automatic"
        }

    fun cycleHdrHint() {
        hdrHint = when (hdrHint) {
            "auto" -> "hlg"
            "hlg" -> "hdr10"
            "hdr10" -> "off"
            else -> "auto"
        }
        prefs.hdrHint = hdrHint
    }

    fun toggleMatchFrameRate() {
        matchFrameRate = !matchFrameRate
        prefs.matchFrameRate = matchFrameRate
    }

    // Picture-in-picture (phones) and screensaver (TVs)
    var inPip by mutableStateOf(false)
    var screensaverMinutes by mutableIntStateOf(prefs.screensaverMinutes)
        private set
    var screensaver by mutableStateOf(false)
        private set
    private var lastActivity = android.os.SystemClock.uptimeMillis()

    /** True while a video or channel is playing. */
    val playerOpen: Boolean get() = stack.last().let { it is Screen.PlayLive || it is Screen.PlayVod || it is Screen.MultiView }

    val favourites = mutableStateListOf<Favourite>()
    val favKeys: Set<String> by derivedStateOf<Set<String>> { favourites.mapTo(HashSet()) { it.key } }

    /** Part-watched movies and episodes, most recent first. */
    val history = mutableStateListOf<HistoryEntry>()

    /** Channels watched recently on this profile, newest first. */
    val recentChannels = mutableStateListOf<Favourite>()

    /** Football clubs this profile follows. */
    val followedTeams = mutableStateListOf<Team>()
    /** Live, today's and upcoming matches for [followedTeams], most urgent first. */
    var teamMatches by mutableStateOf<List<Match>>(emptyList())
        private set
    /** A goal, kick-off or full time to announce. */
    var teamAlert by mutableStateOf<TeamAlert?>(null)
        private set
    /** The match "Where's it on?" is searching for. */
    var findingMatch by mutableStateOf<Match?>(null)
    /** A followed team's game about to kick off, asking whether to watch. */
    var dueKickoff by mutableStateOf<Match?>(null)
        private set
    private val kickoffsShown = HashSet<String>()
    var kickoffReminders by mutableStateOf(prefs.kickoffReminders)
        private set

    fun toggleKickoffReminders() {
        kickoffReminders = !kickoffReminders
        prefs.kickoffReminders = kickoffReminders
        if (!kickoffReminders) dueKickoff = null
    }

    /** Games with a kick-off reminder, by id; [remindedMatches] keeps this session's copies. */
    var matchReminders by mutableStateOf(prefs.matchReminders)
        private set
    private val remindedMatches = HashMap<String, Match>()

    fun hasMatchReminder(m: Match): Boolean = m.id in matchReminders

    fun toggleMatchReminder(m: Match) {
        if (m.state != MatchState.UPCOMING) return
        if (m.id in matchReminders) {
            matchReminders = matchReminders - m.id
            remindedMatches.remove(m.id)
            notify("Reminder removed")
        } else {
            // Old ones (games long gone) drop off as new ones are added.
            matchReminders = (matchReminders.toList().takeLast(40) + m.id).toSet()
            remindedMatches[m.id] = m
            notify("We'll ask you before ${m.home.shortName} v ${m.away.shortName} kicks off")
            askForAlertsOnce()
        }
        prefs.matchReminders = matchReminders
    }

    /** The upcoming games you asked to be reminded about, as far as we have their details. */
    fun remindedGames(): List<Match> {
        if (matchReminders.isEmpty()) return emptyList()
        return (remindedMatches.values + teamMatches + leagueFixtures + liveSport.map { it.match })
            .filter { it.id in matchReminders && it.state == MatchState.UPCOMING && it.kickoff > System.currentTimeMillis() }
            .distinctBy { it.id }
    }

    /** Whether the kick-off card is for a game you asked about, rather than one of your teams. */
    fun isFollowedMatch(m: Match): Boolean {
        val ids = followedTeams.map { it.id }.toSet()
        return m.home.id in ids || m.away.id in ids
    }

    fun dismissKickoff() {
        dueKickoff = null
    }

    /** Goes straight to a channel showing the game if one's already been found, else looks for it. */
    fun watchKickoff(m: Match) {
        dueKickoff = null
        val hits = liveSport.firstOrNull { it.match.id == m.id }?.hits.orEmpty()
        if (hits.isNotEmpty()) playFound(hits, 0) else findingMatch = m
    }
    private var teamWatcher: kotlinx.coroutines.Job? = null

    /** Programmes this profile wants a nudge about, soonest first. */
    val reminders = mutableStateListOf<Reminder>()
    /** A reminder whose programme is starting, shown as a pop-up. */
    var dueReminder by mutableStateOf<Reminder?>(null)
        private set

    var audioLanguage by mutableStateOf("")
        private set
    var subtitleMode by mutableStateOf("off")
        private set

    /** When the sleep timer stops playback (epoch ms), or null when it's off. */
    var sleepAt by mutableStateOf<Long?>(null)
        private set

    // Updates
    /** The update card on screen (null when it isn't). */
    var update by mutableStateOf<UpdateInfo?>(null)
        private set
    /** A newer version, found but not being offered right now (snoozed): Settings shows it. */
    var updateAvailable by mutableStateOf<UpdateInfo?>(null)
        private set
    var updateProgress by mutableStateOf<Float?>(null)
        private set
    private var checkedForUpdates = false
    private var updateCheckedAt = 0L

    // ---- Profiles ----

    val profiles = mutableStateListOf<Profile>()
    var profile by mutableStateOf<Profile?>(null)
        private set
    /** True while the "Who's watching?" screen is showing. */
    var pickingProfile by mutableStateOf(false)
        private set
    /** False on the screen shown at start-up, where Back leaves the app. */
    var pickerCancelable by mutableStateOf(false)
        private set

    // ---- Session ----

    private fun startSession(acc: Account, info: AccountInfo?) {
        account = acc
        repo = Repository(XtreamClient(acc, userAgent)).also { it.mergeVersions = mergeVersions }
        vodCheckedAt = System.currentTimeMillis()
        applyCategoryFilter()
        // Start on Home's rows straight away, whichever page is shown first.
        ensureHome()
        accountInfo = info
        if (info == null) refreshAccountInfo()
        if (!checkedForUpdates) {
            checkedForUpdates = true
            checkForUpdates(manual = false)
        }
    }

    fun refreshAccountInfo() {
        val r = repo ?: return
        viewModelScope.launch {
            try {
                accountInfo = r.client.authenticate()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep using the saved login; Settings shows the account as unknown.
            }
        }
    }

    fun login(server: String, username: String, password: String) {
        if (loggingIn) return
        if (server.isBlank() || username.isBlank()) {
            loginError = "Enter the server address and username."
            return
        }
        loginError = null
        loggingIn = true
        viewModelScope.launch {
            try {
                val acc = Account(normalizeServer(server), username.trim(), password.trim())
                val info = XtreamClient(acc, userAgent).authenticate()
                prefs.account = acc
                prefs.lastServer = acc.server
                prefs.lastUser = acc.username
                welcoming = true
                startSession(acc, info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loginError = e.message ?: "Sign-in failed."
            } finally {
                loggingIn = false
            }
        }
    }

    // ---- Sign in from a phone ----

    /** The address a phone can open to type the login, while the TV sign-in screen is up. */
    var phoneLoginUrl by mutableStateOf<String?>(null)
        private set
    /** The server and username a phone last sent, so the TV's boxes can show them. */
    var phoneLoginFill by mutableStateOf<Triple<String, String, String>?>(null)
        private set
    private var phoneLogin: app.embertv.data.PhoneLoginServer? = null

    fun startPhoneLogin() {
        if (phoneLogin != null) return
        val server = app.embertv.data.PhoneLoginServer { srv, user, pass -> signInFromPhone(srv, user, pass) }
        phoneLogin = server
        viewModelScope.launch {
            server.run { url -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { if (phoneLogin === server) phoneLoginUrl = url } }
        }
    }

    fun stopPhoneLogin() {
        phoneLogin?.stop()
        phoneLogin = null
        phoneLoginUrl = null
    }

    /** Runs the sign-in on the TV and waits for the answer, so the phone can say how it went. */
    private suspend fun signInFromPhone(server: String, user: String, pass: String): String? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            if (repo != null) return@withContext null
            phoneLoginFill = Triple(server, user, pass)
            login(server, user, pass)
            var waited = 0
            while ((loggingIn || loginError == null && repo == null) && waited < 30_000) {
                kotlinx.coroutines.delay(200)
                waited += 200
            }
            when {
                repo != null -> null
                else -> loginError ?: "The TV couldn't sign in. Check the details and try again."
            }
        }

    /** Server and username from the last sign-in on this device, for the sign-in boxes. */
    fun lastSignIn(): Pair<String, String> = prefs.lastServer to prefs.lastUser

    /** True for a moment after signing in: a "getting your channels ready" card fades into Home. */
    var welcoming by mutableStateOf(false)

    fun signOut() {
        account?.let {
            prefs.lastServer = it.server
            prefs.lastUser = it.username
        }
        prefs.account = null
        account = null
        repo = null
        accountInfo = null
        HomeCache.clear(getApplication())
        DetailCache.clear()
        Alerts.clear(getApplication())
        resetBrowsing()
    }

    private fun resetBrowsing() {
        stack.clear()
        stack.add(Screen.Home)
        returnKeys.clear()
        restoreFocusKey = null
        resetSections()
        searchQuery = ""
        tab = Tabs.HOME
    }

    private fun resetSections() {
        home = SectionState()
        live = SectionState()
        guide = SectionState()
        movies = SectionState()
        series = SectionState()
    }

    // ---- Profiles ----

    private fun activate(p: Profile) {
        prefs.profileId = p.id
        prefs.lastProfile = p.id
        profile = p
        favourites.clear()
        favourites.addAll(prefs.favourites)
        history.clear()
        history.addAll(prefs.history)
        recentChannels.clear()
        recentChannels.addAll(prefs.recentChannels)
        reminders.clear()
        reminders.addAll(prefs.reminders.filter { it.end > nowSeconds() }.sortedBy { it.start })
        dueReminder = null
        watchedKeys = prefs.watched
        followedTeams.clear()
        followedTeams.addAll(prefs.followedTeams)
        sportLeagues = prefs.sportLeagues
        sportOthers = prefs.sportOthers
        startTeamWatcher()
        audioLanguage = prefs.audioLanguage
        subtitleMode = prefs.subtitleMode
        seriesSeen = prefs.seriesSeen
        freshSeries = prefs.freshSeries
        holdMenu = null
        lastWatched = prefs.lastWatched
        // My List was one row before films and series had a row each.
        homeOrder = splitMyList(prefs.homeOrder)
        homeHidden = splitMyList(prefs.homeHidden.toList()).toSet()
        // Before there was a choice, the banner could only be on or off.
        bannerMode = prefs.bannerMode.ifBlank { if (FEATURED in homeHidden) BannerModes.OFF else BannerModes.AUTO }
        autoBanners = prefs.autoBanners
        clockTheme = ClockTheme.of(prefs.clockTheme)
        Ember.backdrop = BACKDROPS.firstOrNull { it.id == prefs.backdrop } ?: BACKDROPS[0]
        Txt.scale = prefs.textScale.coerceIn(1f, 1.25f)
        HintsSetting.show = prefs.showHints
        autoplayNext = prefs.autoplayNext
        kickoffReminders = prefs.kickoffReminders
        matchReminders = prefs.matchReminders
        homeArtwork = prefs.homeArtwork
        homeArt = null
        recentSearches = prefs.recentSearches
        dueKickoff = null
        homeExtras = null
        applyCategoryFilter()
        reloadToken++
    }

    fun chooseProfile(p: Profile) {
        if (profile?.id != p.id) {
            activate(p)
            resetBrowsing()
        }
        pickingProfile = false
    }

    fun switchProfile() {
        pickerCancelable = true
        pickingProfile = true
    }

    fun closeProfilePicker() {
        if (pickerCancelable) pickingProfile = false
    }

    /** [pin]: four digits to lock the profile, or null for no PIN. */
    fun addProfile(name: String, color: Int, kids: Boolean = false, pin: String? = null): Profile {
        val id = "p" + java.lang.Long.toString(System.currentTimeMillis(), 36)
        val p = Profile(
            id = id,
            name = name.trim().ifEmpty { "Profile ${profiles.size + 1}" },
            color = color,
            kids = kids,
            pinHash = if (pin.isNullOrEmpty()) "" else pinHash(id, pin),
        )
        profiles.add(p)
        prefs.profiles = profiles.toList()
        if (kids) seedKidsCategories(p) else notify("Added ${p.name}")
        return p
    }

    /** [pin]: null keeps the current PIN, "" removes it, four digits sets a new one. */
    fun updateProfile(p: Profile, pin: String? = null) {
        val i = profiles.indexOfFirst { it.id == p.id }
        if (i < 0) return
        val old = profiles[i]
        var fixed = p.copy(name = p.name.trim().ifEmpty { old.name })
        if (pin != null) fixed = fixed.copy(pinHash = if (pin.isEmpty()) "" else pinHash(fixed.id, pin))
        profiles[i] = fixed
        prefs.profiles = profiles.toList()
        if (profile?.id == fixed.id) profile = fixed
        if (old.kids != fixed.kids) {
            if (fixed.kids) seedKidsCategories(fixed) else setCategoryRules(fixed, CategoryRules(false, emptySet()))
        }
    }

    // ---- PINs ----

    fun checkPin(p: Profile, pin: String): Boolean = p.locked && p.pinHash == pinHash(p.id, pin)

    /** True when at least one grown-up profile is locked, so kids can't get into it or edit profiles. */
    val parentPinSet: Boolean get() = profiles.any { !it.kids && it.locked }

    /** The grown-up profile whose PIN this is, if any. */
    fun parentForPin(pin: String): Profile? = profiles.firstOrNull { !it.kids && checkPin(it, pin) }

    // ---- Categories ----

    /** The categories [p] sees. Rules saved for the other kind of profile don't apply. */
    fun categoryRules(p: Profile): CategoryRules {
        val saved = prefs.categoryRules(p.id)
        return if (saved.allowMode == p.kids) saved else CategoryRules(p.kids, emptySet())
    }

    fun setCategoryRules(p: Profile, rules: CategoryRules) {
        prefs.setCategoryRules(p.id, rules)
        if (profile?.id == p.id) {
            applyCategoryFilter()
            resetSections()
            reloadToken++
        }
    }

    private fun applyCategoryFilter() {
        val r = repo ?: return
        val p = profile ?: return
        hiddenChannels = prefs.hiddenChannels
        r.hiddenChannels = hiddenChannels
        val rules = categoryRules(p)
        r.filter = if (!rules.allowMode && rules.keys.isEmpty()) {
            { _, _ -> true }
        } else {
            { type, id -> rules.visible(type, id) }
        }
    }

    /** Starts a kids profile off with the categories whose names sound child-friendly. */
    private fun seedKidsCategories(p: Profile) {
        val r = repo
        if (r == null) {
            setCategoryRules(p, CategoryRules(true, emptySet()))
            return
        }
        viewModelScope.launch {
            val keys = HashSet<String>()
            suspend fun add(type: ContentType, load: suspend () -> List<Category>) {
                try {
                    for (c in load()) if (looksKidsFriendly(c.name)) keys.add(categoryRuleKey(type, c.id))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Leave that type empty; it can be filled in by hand.
                }
            }
            add(ContentType.LIVE) { r.rawLiveCategories() }
            add(ContentType.MOVIE) { r.rawMovieCategories() }
            add(ContentType.SERIES) { r.rawSeriesCategories() }
            setCategoryRules(p, CategoryRules(true, keys))
            notify(
                if (keys.isEmpty()) "${p.name} is a kids profile. Choose their categories in Edit profiles."
                else "${p.name} can see ${keys.size} kids categories. Change them in Edit profiles."
            )
        }
    }

    /** Removes a profile and everything saved for it. The last profile can't be deleted. */
    fun deleteProfile(p: Profile) {
        if (profiles.size <= 1) return
        prefs.deleteProfileData(p.id)
        Alerts.sync(getApplication(), p.id, emptyList()) { false }
        profiles.removeAll { it.id == p.id }
        prefs.profiles = profiles.toList()
        if (profile?.id == p.id) {
            activate(profiles.first())
            resetBrowsing()
        }
        notify("Deleted ${p.name}")
    }

    fun reload() {
        repo?.clearCaches()
        // Refresh everything means fresh rows and details, not last time's.
        HomeCache.clear(getApplication())
        DetailCache.clear()
        vodCheckedAt = System.currentTimeMillis()
        reloadToken++
    }

    // ---- Play on TV (the TV side) ----

    /** A phone asking to pair, with the code shown on the TV. */
    var tvPairing by mutableStateOf<Pair<String, String>?>(null)
        private set
    /** Remote buttons from a phone are pressed through this (set by the activity). */
    var remoteKeys: ((String) -> Unit)? = null
    private var tvLink: TvLinkServer? = null
    private var tvLinkJob: kotlinx.coroutines.Job? = null

    fun startTvLink(name: String) {
        if (tvLink != null) return
        ownTvName = name
        // Keeps linked TVs' addresses fresh, and lists other TVs to link with.
        startFindingTvs()
        val server = TvLinkServer(name, object : TvLinkServer.Handler {
            override suspend fun hello(): org.json.JSONObject = org.json.JSONObject().put("name", name).put("app", "Streammania")

            override suspend fun pairRequested(phone: String, fromTv: Boolean) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                val code = (1000 + java.security.SecureRandom().nextInt(9000)).toString()
                tvPairingFromTv = fromTv
                tvPairing = phone to code
                userActivity(wake = true)
                Unit
            }

            override suspend fun pairConfirmed(code: String, extras: org.json.JSONObject): String? =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    val p = tvPairing ?: return@withContext null
                    if (code != p.second) return@withContext null
                    tvPairing = null
                    val bytes = ByteArray(18).also { java.security.SecureRandom().nextBytes(it) }
                    val token = android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
                    prefs.tvTokens = (prefs.tvTokens + token).toList().takeLast(12).toSet()
                    pairedPhoneCount = prefs.tvTokens.size
                    // A phone with film details turned on shares its key so the TV gets them too.
                    val key = extras.optString("tmdbKey")
                    if (key.isNotBlank() && tmdbKey.isBlank()) saveTmdbKey(key)
                    // Another TV linking up: it sends a key of its own, so either TV can start a sync.
                    val back = extras.optString("linkToken")
                    val at = extras.optString("linkAddress")
                    if (back.isNotBlank() && at.contains(':')) {
                        val other = FoundTv(extras.optString("linkName").ifBlank { p.first }, at.substringBeforeLast(':'), at.substringAfterLast(':').toIntOrNull() ?: 8771)
                        pairedTvs.removeAll { it.tv.name == other.name }
                        pairedTvs.add(PairedTv(other, back))
                        savePairedTvs()
                        notify("Linked with ${other.name}. Continue Watching is now shared")
                    } else {
                        notify("${p.first} can now control this TV")
                    }
                    token
                }

            override fun authorised(token: String): Boolean = token.isNotEmpty() && token in prefs.tvTokens

            override suspend fun play(spec: org.json.JSONObject): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (repo == null) return@withContext "The TV isn't signed in yet"
                if (pickingProfile) return@withContext "Pick a profile on the TV first"
                val screen = screenFromSpec(spec) ?: return@withContext "The TV couldn't read that"
                userActivity(wake = true)
                while (playerOpen) pop()
                push(screen)
                null
            }

            override suspend fun key(key: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                // Words said or typed on the phone's remote open Search on the TV.
                if (key.startsWith("search:")) searchFromPhone(key.removePrefix("search:")) else remoteKeys?.invoke(key)
                Unit
            }

            override suspend fun exportSettings(): org.json.JSONObject = prefs.exportSettings()

            override suspend fun importSettings(o: org.json.JSONObject) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (prefs.importSettings(o)) {
                    reloadSettings()
                    notify("Settings copied from your phone")
                }
                Unit
            }

            override suspend fun syncProgress(o: org.json.JSONObject): org.json.JSONObject {
                val out = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    prefs.mergeProgress(o)
                    prefs.exportProgress()
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { reloadProgress() }
                return out
            }
        })
        tvLink = server
        tvLinkJob = viewModelScope.launch {
            runCatching {
                server.run(getApplication()) { address ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { if (tvLink === server) tvLinkAddress = address }
                }
            }
        }
    }

    fun stopTvLink() {
        stopFindingTvs()
        tvLink?.stop()
        tvLink = null
        tvLinkJob?.cancel()
        tvLinkJob = null
        tvPairing = null
        tvLinkAddress = null
    }

    /** This TV's name on the network, when it's a TV. */
    private var ownTvName: String? = null
    /** True while the code on screen is for another TV linking up, not a phone. */
    var tvPairingFromTv by mutableStateOf(false)
        private set

    /** On a TV: links with another TV in the house, so Continue Watching is shared between them. */
    fun linkTv(tv: FoundTv) {
        val me = ownTvName ?: return
        viewModelScope.launch {
            val error = TvLinkClient.requestPairing(tv, me, fromTv = true)
            if (error != null) notify(error) else pairingWith = tv
        }
    }

    fun syncTvsNow() {
        if (pairedTvs.isEmpty()) return
        val tvs = pairedTvs.toList()
        viewModelScope.launch {
            var ok = 0
            for (p in tvs) if (syncProgressNow(p)) ok++
            notify(if (ok > 0) "Continue Watching is up to date" else "Couldn't reach ${tvs.first().tv.name}. Is Streammania open on it?")
        }
    }

    /** Where phones can reach this TV, for typing in by hand. */
    var tvLinkAddress by mutableStateOf<String?>(null)
        private set
    var pairedPhoneCount by mutableIntStateOf(prefs.tvTokens.size)
        private set

    fun forgetPairedPhones() {
        if (prefs.tvTokens.isEmpty()) return
        prefs.tvTokens = emptySet()
        pairedPhoneCount = 0
        notify("Phones unpaired. They'll need a new code")
    }

    fun cancelTvPairing() {
        tvPairing = null
    }

    // ---- Play on TV (the phone side) ----

    /** TVs this phone has paired with; the token proves it to the TV. */
    data class PairedTv(val tv: FoundTv, val token: String)

    val pairedTvs = mutableStateListOf<PairedTv>().also { list ->
        runCatching {
            val arr = org.json.JSONArray(prefs.pairedTvs)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(PairedTv(FoundTv(o.getString("name"), o.getString("host"), o.getInt("port")), o.getString("token")))
            }
        }
    }
    val foundTvs = mutableStateListOf<FoundTv>()
    /** Where videos play: null means this phone. */
    var castTarget by mutableStateOf<PairedTv?>(null)
        private set
    var showCastSheet by mutableStateOf(false)
    var showRemote by mutableStateOf(false)
    /** A TV waiting for its code to be typed in. */
    var pairingWith by mutableStateOf<FoundTv?>(null)
        private set
    private var finder: TvFinder? = null

    private fun savePairedTvs() {
        val arr = org.json.JSONArray()
        for (p in pairedTvs) {
            arr.put(org.json.JSONObject().put("name", p.tv.name).put("host", p.tv.host).put("port", p.tv.port).put("token", p.token))
        }
        prefs.pairedTvs = arr.toString()
    }

    fun startFindingTvs() {
        if (finder != null) return
        finder = TvFinder(getApplication()) { all ->
            // A TV sees itself on the network too.
            val me = tvLinkAddress
            val list = if (me == null) all else all.filter { it.address != me && !(me.startsWith("?") && it.name == ownTvName) }
            foundTvs.clear()
            foundTvs.addAll(list)
            // A TV that moved to a new address on the network keeps its pairing.
            var changed = false
            for (tv in list) {
                val i = pairedTvs.indexOfFirst { it.tv.name == tv.name }
                if (i >= 0 && pairedTvs[i].tv != tv) {
                    pairedTvs[i] = pairedTvs[i].copy(tv = tv)
                    if (castTarget?.tv?.name == tv.name) castTarget = pairedTvs[i]
                    changed = true
                }
            }
            if (changed) savePairedTvs()
        }.also { it.start() }
    }

    fun stopFindingTvs() {
        finder?.stop()
        finder = null
    }

    fun isPaired(tv: FoundTv): Boolean = pairedTvs.any { it.tv.name == tv.name }

    fun chooseTv(tv: FoundTv?) {
        if (tv == null) {
            castTarget = null
            notify("Playing on this phone")
            return
        }
        val paired = pairedTvs.firstOrNull { it.tv.name == tv.name }
        if (paired != null) {
            castTarget = paired
            notify("Playing on ${tv.name}")
            return
        }
        viewModelScope.launch {
            val error = TvLinkClient.requestPairing(tv, phoneName())
            if (error != null) notify(error) else pairingWith = tv
        }
    }

    fun addTvByAddress(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val host = t.substringBefore(':')
        val port = t.substringAfter(':', "8771").toIntOrNull() ?: 8771
        viewModelScope.launch {
            val probe = FoundTv(host, host, port)
            val hello = TvLinkClient.hello(probe)
            if (hello == null) {
                notify("No Streammania TV at $t")
                return@launch
            }
            chooseTv(FoundTv(hello.optString("name").ifBlank { host }, host, port))
        }
    }

    fun cancelPairing() {
        pairingWith = null
    }

    fun enterPairingCode(code: String) {
        val tv = pairingWith ?: return
        pairingWith = null
        viewModelScope.launch {
            val extras = org.json.JSONObject()
            if (tmdbKey.isNotBlank()) extras.put("tmdbKey", tmdbKey)
            val asTv = tvLink != null
            var back: String? = null
            if (asTv) {
                // A key for the other TV to use back, so either one can start a sync.
                val bytes = ByteArray(18).also { java.security.SecureRandom().nextBytes(it) }
                back = android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
                prefs.tvTokens = (prefs.tvTokens + back).toList().takeLast(12).toSet()
                pairedPhoneCount = prefs.tvTokens.size
                extras.put("linkToken", back).put("linkAddress", tvLinkAddress ?: "").put("linkName", ownTvName ?: "")
            }
            val token = TvLinkClient.confirmPairing(tv, code, extras)
            if (token == null) {
                if (back != null) prefs.tvTokens = prefs.tvTokens - back
                notify(if (asTv) "That code didn't match. Try again from Settings." else "That code didn't match. Try again from Play on TV.")
                return@launch
            }
            pairedTvs.removeAll { it.tv.name == tv.name }
            val p = PairedTv(tv, token)
            pairedTvs.add(p)
            savePairedTvs()
            if (asTv) {
                notify("Linked with ${tv.name}. Continue Watching is now shared")
                syncProgressNow(p)
                return@launch
            }
            castTarget = p
            notify("Paired. Playing on ${tv.name}")
        }
    }

    private fun searchFromPhone(text: String) {
        val q = text.trim().take(80)
        if (q.isEmpty() || repo == null || pickingProfile) return
        userActivity(wake = true)
        while (stack.size > 1) pop()
        tab = Tabs.SEARCH
        searchQuery = q
    }

    /** On the phone: searches on the paired TV. */
    fun searchOnTv(text: String) {
        val target = castTarget ?: return
        val q = text.trim()
        if (q.isEmpty()) return
        viewModelScope.launch {
            if (!TvLinkClient.key(target.tv, target.token, "search:$q")) notify("Couldn't reach ${target.tv.name}")
            else notify("Searching for \"$q\" on ${target.tv.name}")
        }
    }

    // ---- Settings and progress between phone and TV ----

    /** Busy copying settings, so the buttons can say so. */
    var copyingSettings by mutableStateOf(false)
        private set

    fun copySettingsFromTv(p: PairedTv) {
        if (copyingSettings) return
        copyingSettings = true
        viewModelScope.launch {
            val o = TvLinkClient.getSettings(p.tv, p.token)
            copyingSettings = false
            if (o == null) {
                notify("Couldn't reach ${p.tv.name}. Update Streammania on the TV if it's open")
                return@launch
            }
            prefs.importSettings(o)
            reloadSettings()
            syncProgressNow(p)
            notify("Settings copied from ${p.tv.name}")
        }
    }

    fun sendSettingsToTv(p: PairedTv) {
        if (copyingSettings) return
        copyingSettings = true
        viewModelScope.launch {
            val ok = TvLinkClient.putSettings(p.tv, p.token, prefs.exportSettings())
            copyingSettings = false
            if (ok) syncProgressNow(p)
            notify(if (ok) "Settings sent to ${p.tv.name}" else "Couldn't reach ${p.tv.name}. Update Streammania on the TV if it's open")
        }
    }

    private suspend fun syncProgressNow(p: PairedTv): Boolean {
        // Reading and writing the saved progress happens off the main thread, so a sync in the
        // background never makes the picture or the remote stutter.
        val io = kotlinx.coroutines.Dispatchers.IO
        val mine = kotlinx.coroutines.withContext(io) { prefs.exportProgress() }
        val merged = TvLinkClient.syncProgress(p.tv, p.token, mine) ?: return false
        kotlinx.coroutines.withContext(io) { prefs.mergeProgress(merged) }
        reloadProgress()
        return true
    }

    private var progressSyncedAt = 0L

    /**
     * Swaps Continue Watching with paired TVs, quietly, so a film paused on the TV carries on here
     * and the other way round. Runs when the app opens and when a video is closed.
     */
    fun syncProgressWithTvs(force: Boolean = false) {
        if (pairedTvs.isEmpty()) return
        val nowMs = android.os.SystemClock.elapsedRealtime()
        if (!force && nowMs - progressSyncedAt < 20_000L) return
        progressSyncedAt = nowMs
        val tvs = pairedTvs.toList()
        viewModelScope.launch { for (p in tvs) syncProgressNow(p) }
    }

    /** Re-reads Continue Watching after another device's progress was merged in. */
    private fun reloadProgress() {
        history.clear()
        history.addAll(prefs.history)
        watchedKeys = prefs.watched
    }

    /** Re-reads every setting after another device's were copied in. */
    private fun reloadSettings() {
        streamFormat = prefs.streamFormat
        userAgent = prefs.userAgent
        invertZap = prefs.invertZap
        compactLists = prefs.compactLists
        livePreview = prefs.livePreview
        mergeVersions = prefs.mergeVersions
        repo?.mergeVersions = mergeVersions
        qualityChoice = prefs.qualityChoice
        externalPlayer = prefs.externalPlayer
        screensaverMinutes = prefs.screensaverMinutes
        channelsOnce = prefs.channelsOnce
        movieSort = prefs.movieSort
        seriesSort = prefs.seriesSort
        rememberChannelQuality = prefs.rememberChannelQuality
        autoRescue = prefs.autoRescue
        timeshiftOn = prefs.timeshiftMinutes > 0
        startOn = prefs.startOn
        sportOnHome = prefs.sportOnHome
        if (prefs.tmdbKey != tmdbKey) {
            tmdbKey = prefs.tmdbKey
            tmdb = tmdbKey.takeIf { it.isNotBlank() }?.let { app.embertv.data.Tmdb(it) }
        }
        profiles.clear()
        profiles.addAll(prefs.profiles)
        if (profiles.isEmpty()) profiles.add(Profile(MAIN_PROFILE, "Me", 0))
        val keep = profiles.firstOrNull { it.id == profile?.id } ?: profiles.first()
        activate(keep)
        if (!sportOnHome) liveSport = emptyList()
    }

    fun forgetTv(p: PairedTv) {
        pairedTvs.removeAll { it.tv.name == p.tv.name }
        savePairedTvs()
        if (castTarget?.tv?.name == p.tv.name) castTarget = null
    }

    fun pressRemote(key: String) {
        val target = castTarget ?: return
        viewModelScope.launch {
            if (!TvLinkClient.key(target.tv, target.token, key)) notify("Couldn't reach ${target.tv.name}")
        }
    }

    private fun phoneName(): String = listOf(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL)
        .distinct().joinToString(" ").take(40)

    private fun sendToTv(screen: Screen, target: PairedTv) {
        val spec = specFor(screen) ?: return
        notify("Sending to ${target.tv.name}…")
        viewModelScope.launch {
            val error = TvLinkClient.play(target.tv, target.token, spec)
            when {
                error == null -> {
                    notify("Playing on ${target.tv.name}")
                    showRemote = true
                }
                // TV off or out of range: play it here, and stop sending to it until it's picked again.
                error.startsWith("Couldn't reach") -> {
                    notify("Couldn't reach ${target.tv.name}, so playing on this phone")
                    castTarget = null
                    pushHere(screen)
                }
                else -> notify(error)
            }
        }
    }

    private fun specFor(screen: Screen): org.json.JSONObject? {
        val o = org.json.JSONObject()
        when (screen) {
            is Screen.PlayLive -> {
                // Only the channels near the one chosen, so channel up/down still works on the TV.
                val from = (screen.index - 50).coerceAtLeast(0)
                val to = (screen.index + 50).coerceAtMost(screen.channels.size)
                val arr = org.json.JSONArray()
                for (c in screen.channels.subList(from, to)) {
                    arr.put(
                        org.json.JSONObject().put("id", c.streamId).put("num", c.num).put("name", c.name).put("icon", c.icon)
                            .put("cat", c.categoryId).put("epg", c.epgId).put("archive", c.hasArchive).put("days", c.archiveDays)
                    )
                }
                o.put("kind", "live").put("index", screen.index - from).put("channels", arr)
            }
            is Screen.PlayVod -> {
                val arr = org.json.JSONArray()
                for (v in screen.items) {
                    arr.put(
                        org.json.JSONObject().put("key", v.key).put("title", v.title).put("subtitle", v.subtitle).put("url", v.url)
                            .put("seriesId", v.seriesId ?: -1).put("episodeId", v.episodeId ?: -1).put("contentId", v.contentId)
                            .put("image", v.image).put("cover", v.seriesCover).put("ext", v.ext)
                    )
                }
                o.put("kind", "vod").put("index", screen.index).put("startMs", screen.startMs).put("items", arr)
            }
            else -> return null
        }
        return o
    }

    private fun screenFromSpec(o: org.json.JSONObject): Screen? = runCatching {
        when (o.getString("kind")) {
            "live" -> {
                val arr = o.getJSONArray("channels")
                val chans = (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    Channel(
                        c.getInt("id"), c.optInt("num"), c.optString("name"), c.optString("icon"), c.optString("cat"),
                        c.optString("epg"), c.optBoolean("archive"), c.optInt("days"),
                    )
                }
                if (chans.isEmpty()) null else Screen.PlayLive(chans, o.optInt("index").coerceIn(0, chans.lastIndex))
            }
            "vod" -> {
                val arr = o.getJSONArray("items")
                val items = (0 until arr.length()).map { i ->
                    val v = arr.getJSONObject(i)
                    VodItem(
                        v.getString("key"), v.optString("title"), v.optString("subtitle"), v.getString("url"),
                        v.optInt("seriesId", -1).takeIf { it >= 0 }, v.optInt("episodeId", -1).takeIf { it >= 0 },
                        v.optInt("contentId"), v.optString("image"), v.optString("cover"), v.optString("ext"),
                    )
                }
                if (items.isEmpty()) null else Screen.PlayVod(items, o.optInt("index").coerceIn(0, items.lastIndex), o.optLong("startMs"))
            }
            else -> null
        }
    }.getOrNull()

    /** Plays a channel with the rest of its group, so channel up/down works as usual. */
    /** Plays [c] in its group's list. [ask] = false opens that exact copy without the quality card. */
    fun playChannel(c: Channel, ask: Boolean = true) {
        val r = repo ?: return
        viewModelScope.launch {
            val list = try {
                r.channels(c.categoryId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            val i = list.indexOfFirst { it.streamId == c.streamId }
            val screen = if (i >= 0) Screen.PlayLive(list, i) else Screen.PlayLive(listOf(c), 0)
            if (ask) push(screen) else pushNow(screen)
        }
    }

    // ---- Home ----

    /** Home's rows: loaded in the background and kept, so other pages don't interrupt it. */
    var homeFeed by mutableStateOf<LoadResult<HomeFeed>>(LoadResult.Loading)
        private set
    private var homeJob: kotlinx.coroutines.Job? = null
    private var homeFor: Pair<Repository, Int>? = null

    /** Loads Home if it hasn't been for this sign-in and refresh yet (or the last try failed). */
    // ---- Home: New Episodes, Because You Watched, and the row order ----

    /** When each series was last watched (epoch ms). */
    private var seriesSeen: Map<Int, Long> = emptyMap()

    /** The last film ("m:<id>") or series ("s:<id>") watched. */
    var lastWatched by mutableStateOf("")
        private set

    /** Home's extra rows, worked out in the background. */
    class HomeExtras(val newEpisodes: List<Series>, val becauseOf: String?, val because: List<Any>)

    var homeExtras by mutableStateOf<HomeExtras?>(null)
        private set
    private var homeExtrasFor: Any? = null
    private var homeExtrasJob: kotlinx.coroutines.Job? = null

    /** Marks a series as just watched, so it leaves New Episodes until something newer arrives. */
    fun noteSeriesSeen(sid: Int) {
        val now = System.currentTimeMillis()
        val was = seriesSeen[sid]
        val extras = homeExtras
        if (extras != null && extras.newEpisodes.any { it.seriesId == sid || it.versions.any { v -> v.seriesId == sid } }) {
            homeExtras = HomeExtras(
                extras.newEpisodes.filterNot { it.seriesId == sid || it.versions.any { v -> v.seriesId == sid } },
                extras.becauseOf,
                extras.because,
            )
        }
        // Saved at most once a minute while watching.
        if (was != null && now - was < 60_000L) return
        var next = seriesSeen + (sid to now)
        if (next.size > 400) next = next.entries.sortedByDescending { it.value }.take(400).associate { it.key to it.value }
        seriesSeen = next
        prefs.seriesSeen = next
    }

    // ---- The banner at the top of Home: your choice ----

    /** What the banner at the top of Home shows, one of [BannerModes]. Each profile chooses its own. */
    var bannerMode by mutableStateOf(BannerModes.AUTO)
        private set

    fun chooseBanner(mode: String) {
        bannerMode = mode
        prefs.bannerMode = mode
    }

    /** The background behind the clock: Automatic (weather, time and season) or a fixed one. */
    var clockTheme by mutableStateOf(ClockTheme.AUTO)
        private set

    fun chooseClockTheme(theme: ClockTheme) {
        clockTheme = theme
        prefs.clockTheme = theme.id
    }

    /** What Automatic and Take turns may show besides the clock ("teams", "resume", "holiday"). */
    var autoBanners by mutableStateOf(setOf("teams", "resume", "holiday"))
        private set

    fun toggleAutoBanner(id: String) {
        autoBanners = if (id in autoBanners) autoBanners - id else autoBanners + id
        prefs.autoBanners = autoBanners
    }

    /** The town for the weather on Home: this TV's, not a profile's. Null until one is chosen. */
    var weatherPlace by mutableStateOf(WeatherPlace.fromJson(prefs.weatherPlace))
        private set

    /** The latest weather for [weatherPlace], or null while it loads (or couldn't be fetched). */
    var weather by mutableStateOf<WeatherNow?>(null)
        private set
    private var weatherJob: kotlinx.coroutines.Job? = null

    fun chooseWeatherPlace(place: WeatherPlace?) {
        weatherPlace = place
        prefs.weatherPlace = place?.toJson().orEmpty()
        weather = null
        weatherJob?.cancel()
        refreshWeather()
    }

    /** Fetches the weather if it's more than 20 minutes old. Quietly keeps the last one if it fails. */
    fun refreshWeather() {
        val place = weatherPlace ?: return
        val last = weather
        if (last != null && System.currentTimeMillis() - last.fetchedAt < 20 * 60_000L) return
        if (weatherJob?.isActive == true) return
        weatherJob = viewModelScope.launch {
            // By where the town is (a place saved before that was known goes by the TV's region).
            val fahrenheit = if (place.country.isNotBlank()) place.fahrenheit else java.util.Locale.getDefault().country == "US"
            val now = app.embertv.data.Weather.forecast(place, fahrenheit)
            if (now != null && weatherPlace == place) weather = now
        }
    }

    /** Films for the holiday banner: Christmas, or Halloween in October. */
    class HolidayPicks(val holiday: Holiday, val films: List<Movie>, val categoryId: String?)

    var holidayPicks by mutableStateOf<HolidayPicks?>(null)
        private set
    private var holidayKey: Any? = null

    /**
     * Gathers the holiday's films: the provider's own group for it if there is one (Christmas
     * Movies, Xmas, Festive...), otherwise films with the holiday in their names from the lists
     * already loaded. Gently, in the background, and never while something plays.
     */
    fun ensureHoliday() {
        val r = repo ?: return
        val holiday = Holiday.now() ?: run {
            holidayPicks = null
            return
        }
        val key = listOf(r, profile?.id, reloadToken, holiday)
        if (holidayKey == key) return
        holidayKey = key
        if (holidayPicks?.holiday != holiday) holidayPicks = null
        viewModelScope.launch {
            delay(1_000)
            waitForHomeRows()
            waitForQuiet()
            val picks = try {
                val cats = r.movieCategories().filter { holiday.groupWords.containsMatchIn(it.name) }.take(2)
                val fromGroups = cats.flatMap { c ->
                    try {
                        r.movies(c.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emptyList()
                    }
                }
                kotlinx.coroutines.withContext(quietWork) {
                    val pool = fromGroups.ifEmpty { r.loadedMovies().filter { holiday.titleWords.containsMatchIn(it.name) } }
                    val keys = HashSet<String>()
                    pool.filter { it.poster.isNotBlank() && keys.add(app.embertv.data.Versions.key(it.name)) }
                }.let { HolidayPicks(holiday, it, cats.singleOrNull()?.id ?: cats.firstOrNull()?.id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
            if (repo === r && holidayKey == key) holidayPicks = picks ?: HolidayPicks(holiday, emptyList(), null)
        }
    }

    /** Searches everything for the holiday (when the provider has no group for it). */
    fun searchHoliday(holiday: Holiday) {
        tab = Tabs.SEARCH
        searchQuery = holiday.search
    }

    // ---- League tables, for the teams banner ----

    /** League tables by league code (some leagues have several groups). */
    val leagueTables = androidx.compose.runtime.mutableStateMapOf<String, List<List<app.embertv.data.TableRow>>>()
    private val leagueTableAt = HashMap<String, Long>()

    /** Fetches [code]'s table if it's more than half an hour old. */
    fun ensureLeagueTable(code: String) {
        if (code.isBlank()) return
        val now = System.currentTimeMillis()
        if (now - (leagueTableAt[code] ?: 0L) < 30 * 60_000L) return
        leagueTableAt[code] = now
        viewModelScope.launch {
            val tables = try {
                app.embertv.data.ScoresClient.tables(code)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            // If it didn't come, try again in five minutes rather than half an hour.
            if (tables.isNotEmpty()) leagueTables[code] = tables else leagueTableAt[code] = now - 25 * 60_000L
        }
    }

    // ---- Kids profiles: bedtime and a daily limit ----

    var kidsRules by mutableStateOf(prefs.kidsRules)
        private set

    fun setKidsRule(profileId: String, rule: app.embertv.data.KidsRule) {
        kidsRules = if (rule.bedtime == null && rule.limitMinutes == null) kidsRules - profileId else kidsRules + (profileId to rule)
        prefs.kidsRules = kidsRules
        checkBedtime()
    }

    enum class Bedtime { BEDTIME, LIMIT }

    /** Why the kids profile has to stop for now, or null while it's fine to watch. */
    var bedtimeLock by mutableStateOf<Bedtime?>(null)
        private set
    private var grownUpUntil = 0L
    private var grownUpFor: String? = null

    private fun today(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.UK).format(java.util.Date())

    /** Minutes this profile has spent watching today. */
    fun watchedMinutesToday(): Int {
        val saved = prefs.watchToday
        return if (saved.substringBefore(':') == today()) saved.substringAfter(':').toIntOrNull() ?: 0 else 0
    }

    /** Checks the kids profile's bedtime and daily limit; at either, playing stops and the bedtime card shows. */
    fun checkBedtime() {
        val p = profile
        if (p == null || !p.kids || pickingProfile || repo == null) {
            bedtimeLock = null
            return
        }
        if (grownUpFor == p.id && System.currentTimeMillis() < grownUpUntil) {
            bedtimeLock = null
            return
        }
        val rule = kidsRules[p.id]
        if (rule == null) {
            bedtimeLock = null
            return
        }
        val c = java.util.Calendar.getInstance()
        val minutes = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        val bed = rule.bedtime
        // From bedtime until six in the morning.
        val asleep = bed != null && (minutes >= bed || minutes < 6 * 60)
        val limit = rule.limitMinutes
        val over = limit != null && watchedMinutesToday() >= limit
        val reason = when {
            asleep -> Bedtime.BEDTIME
            over -> Bedtime.LIMIT
            else -> null
        }
        if (reason != null && bedtimeLock == null) {
            while (playerOpen) pop()
        }
        bedtimeLock = reason
    }

    /** A grown-up allows [minutes] more, or (null) the rest of the night, or of the day for the limit. */
    fun allowMoreTime(minutes: Int?) {
        val p = profile ?: return
        val now = System.currentTimeMillis()
        grownUpFor = p.id
        grownUpUntil = if (minutes != null) {
            now + minutes * 60_000L
        } else {
            val c = java.util.Calendar.getInstance()
            if (bedtimeLock == Bedtime.BEDTIME) {
                // Until six tomorrow morning (or this morning, after midnight).
                if (c.get(java.util.Calendar.HOUR_OF_DAY) >= 6) c.add(java.util.Calendar.DAY_OF_MONTH, 1)
                c.set(java.util.Calendar.HOUR_OF_DAY, 6)
            } else {
                c.add(java.util.Calendar.DAY_OF_MONTH, 1)
                c.set(java.util.Calendar.HOUR_OF_DAY, 0)
            }
            c.set(java.util.Calendar.MINUTE, 0)
            c.set(java.util.Calendar.SECOND, 0)
            c.timeInMillis
        }
        bedtimeLock = null
    }

    /** Counts a minute of watching on a kids profile, then checks the limits. Runs every minute. */
    private fun tickKidsClock() {
        val p = profile
        if (p != null && p.kids && appVisible && playerOpen && bedtimeLock == null) {
            prefs.watchToday = "${today()}:${watchedMinutesToday() + 1}"
        }
        checkBedtime()
    }

    // ---- The banner at the top of Home: trending and new films ----

    /**
     * Films for Home's banner. [trending] are this week's most popular films (from TMDB) that your
     * provider has; [fresh] are its new releases. Each set holds stream ids, for the banner's label.
     */
    class Featured(val movies: List<Movie>, val trending: Set<Int>, val fresh: Set<Int>)

    var featured by mutableStateOf<Featured?>(null)
        private set
    private var featuredKey: Any? = null
    private var featuredScope: Any? = null
    private var featuredJob: kotlinx.coroutines.Job? = null

    /**
     * One low-priority thread for Home's picking work (matching titles across big film lists), so
     * it can never take time from the player: the Fire TV always runs the picture and sound first.
     */
    private val quietWork: kotlinx.coroutines.CoroutineDispatcher by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { task ->
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                task.run()
            }, "home-picks").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }

    /**
     * Waits (up to ten seconds) for Home's own rows to come in, so the extras worked out
     * alongside (New Episodes, the holiday's films, TMDB's trending) don't slow Home's opening.
     */
    private suspend fun waitForHomeRows() {
        var waited = 0
        while (waited < 10_000 && (homeFeed as? LoadResult.Ok)?.value?.loading?.isNotEmpty() == true) {
            delay(300)
            waited += 300
        }
    }

    /** Waits while something is playing or the app is in the background. Background jobs call it first. */
    private suspend fun waitForQuiet() {
        while (playerOpen || !appVisible) delay(3_000)
    }

    /**
     * Picks the banner's films in the background: first what's trending this week that you can
     * watch, then the provider's newest releases. The last picks show straight away from the cache
     * while new ones are worked out, so the banner doesn't change under you as Home opens.
     */
    fun ensureFeatured() {
        val r = repo ?: return
        val scope = listOf(r, profile?.id)
        // Refreshed every few hours, as the trending list moves.
        val key = listOf(scope, reloadToken, tmdbKey, System.currentTimeMillis() / (6 * 3_600_000L))
        if (featuredKey == key) return
        featuredKey = key
        if (featuredScope != scope) {
            featuredScope = scope
            featured = readFeaturedCache()
        }
        featuredJob?.cancel()
        featuredJob = viewModelScope.launch {
            // Home's own rows first, and never while something's playing.
            delay(1_500)
            waitForHomeRows()
            waitForQuiet()
            val picks = try {
                pickFeatured(r)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
            if (repo !== r || picks == null || picks.movies.isEmpty()) return@launch
            // Only swapped in if it's actually different, so the banner doesn't jump for nothing.
            if (featured?.movies?.map { it.streamId } != picks.movies.map { it.streamId }) featured = picks
            writeFeaturedCache(picks)
        }
    }

    private suspend fun pickFeatured(r: Repository): Featured = kotlinx.coroutines.coroutineScope {
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val cats = try {
            r.movieCategories()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        // The provider's own "new" groups: New Releases, Cinema, Top 10, Trending, this year...
        val freshWords = Regex("(?i)\\bnew\\b|release|latest|trending|popular|top ?\\d+|\\btop\\b|cinema|box ?office|just added|in theat|\\b($year|${year - 1})\\b")
        val freshCats = cats.filter { freshWords.containsMatchIn(it.name) }.take(6)
        // Streaming services' groups, where this week's trending films often sit.
        val serviceWords = Regex("(?i)netflix|prime|amazon|disney|apple|hbo|\\bmax\\b|paramount|peacock|hulu|sky|now ?tv")
        val serviceCats = if (tmdb == null) emptyList() else cats.filter { it !in freshCats && serviceWords.containsMatchIn(it.name) }.take(3)
        val gate = kotlinx.coroutines.sync.Semaphore(3)
        suspend fun load(c: app.embertv.data.Category): List<Movie> = gate.withPermit {
            try {
                r.movies(c.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
        }
        val freshLists = freshCats.map { c -> async { load(c) } }
        val serviceLists = serviceCats.map { c -> async { load(c) } }
        val trendingAsync = async {
            try {
                tmdb?.trendingMovies().orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
        }
        val freshByCat = freshLists.awaitAll()
        val freshMovies = freshByCat.flatten()
        // Films in the provider's own Trending group are labelled as trending too.
        val groupTrending = freshCats.indices.filter { freshCats[it].name.contains("trending", ignoreCase = true) }
            .flatMapTo(HashSet()) { i -> freshByCat[i].map { it.streamId } }
        val serviceMovies = serviceLists.awaitAll().flatten()
        val wanted = trendingAsync.await()
        // Started something while the lists came in? The matching waits until it's finished.
        waitForQuiet()

        kotlinx.coroutines.withContext(quietWork) {
            fun rating(m: Movie) = m.rating.toFloatOrNull() ?: 0f
            fun usable(m: Movie) = m.poster.isNotBlank() && !(rating(m) > 0f && rating(m) < 5f)
            val freshIds = freshMovies.mapTo(HashSet()) { it.streamId }
            val nowSec = System.currentTimeMillis() / 1000

            // 1. Trending this week, in TMDB's order, matched by title (and year when the name has one).
            val trending = ArrayList<Movie>()
            if (wanted.isNotEmpty()) {
                val rank = HashMap<String, Int>()
                val years = HashMap<String, String>()
                wanted.forEachIndexed { i, w ->
                    val k = app.embertv.data.Versions.key(w.title)
                    if (k.isNotBlank() && k !in rank) {
                        rank[k] = i
                        years[k] = w.year
                    }
                }
                // A cheap look for each title's longest word before working out full title keys:
                // the lists can hold tens of thousands of films.
                val words = rank.keys.mapNotNull { k -> k.split(' ').maxByOrNull { it.length }?.takeIf { it.length > 2 } }.toSet()
                val found = HashMap<String, Movie>()
                // Merged lists first, so a film comes with all its qualities.
                for (m in freshMovies.asSequence() + serviceMovies.asSequence() + r.loadedMovies().asSequence()) {
                    if (!usable(m)) continue
                    if (words.none { m.name.contains(it, ignoreCase = true) }) continue
                    val k = app.embertv.data.Versions.key(m.name)
                    if (k in found || k !in rank) continue
                    val y = app.embertv.data.Versions.year(m.name)?.toIntOrNull()
                    val wy = years[k]?.toIntOrNull()
                    val sameFilm = if (y != null && wy != null) kotlin.math.abs(y - wy) <= 1
                    // No year in the name: only if it's new on the provider too, not an old namesake.
                    else m.streamId in freshIds || nowSec - m.added < 120L * 86_400L
                    if (sameFilm) found[k] = m
                }
                found.entries.sortedBy { rank[it.key] ?: Int.MAX_VALUE }.mapTo(trending) { it.value }
            }

            // 2. New releases: this year's and last year's from the provider's new groups first,
            //    then the best rated.
            fun freshness(m: Movie): Int {
                val y = app.embertv.data.Versions.year(m.name)?.toIntOrNull()
                val byYear = when {
                    y == null -> 0
                    y >= year -> 2
                    y == year - 1 -> 1
                    else -> -1
                }
                return byYear + if (m.streamId in freshIds) 1 else 0
            }
            val newPool = if (freshMovies.isNotEmpty()) freshMovies
            else r.loadedMovies().filter { (app.embertv.data.Versions.year(it.name)?.toIntOrNull() ?: 0) >= year - 1 }
            val fresh = newPool.asSequence()
                .filter { usable(it) && freshness(it) > 0 }
                .sortedWith(compareByDescending<Movie> { freshness(it) }.thenByDescending { rating(it) }.thenByDescending { it.added })
                .take(40)
                .toList()

            // Each film once, even when it's in several groups or qualities.
            val keys = HashSet<String>()
            val out = ArrayList<Movie>()
            val trendingIds = HashSet<Int>()
            val freshOut = HashSet<Int>()
            for (m in trending) {
                if (out.size >= 10) break
                if (keys.add(app.embertv.data.Versions.key(m.name))) {
                    out += m
                    trendingIds += m.streamId
                }
            }
            for (m in fresh) {
                if (out.size >= 14) break
                if (keys.add(app.embertv.data.Versions.key(m.name))) {
                    out += m
                    if (m.streamId in groupTrending) trendingIds += m.streamId else freshOut += m.streamId
                }
            }
            Featured(out, trendingIds, freshOut)
        }
    }

    private fun featuredSource(): String = prefs.account?.let { "${it.server}|${it.username}" }.orEmpty().hashCode().toString()

    private fun readFeaturedCache(): Featured? = try {
        val root = org.json.JSONObject(prefs.featuredCache.ifBlank { return null })
        if (root.optString("src") != featuredSource()) null else {
            val arr = root.optJSONArray("films") ?: org.json.JSONArray()
            val movies = ArrayList<Movie>()
            val trending = HashSet<Int>()
            val fresh = HashSet<Int>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val m = Movie(
                    streamId = o.optInt("id"),
                    name = o.optString("name"),
                    poster = o.optString("poster"),
                    categoryId = o.optString("cat"),
                    rating = o.optString("rating"),
                    ext = o.optString("ext"),
                    added = o.optLong("added"),
                )
                if (m.streamId <= 0 || m.poster.isBlank()) continue
                movies += m
                when (o.optString("kind")) {
                    "t" -> trending += m.streamId
                    "n" -> fresh += m.streamId
                }
            }
            if (movies.isEmpty()) null else Featured(movies, trending, fresh)
        }
    } catch (e: Exception) {
        null
    }

    private fun writeFeaturedCache(f: Featured) {
        val arr = org.json.JSONArray()
        for (m in f.movies.take(10)) {
            arr.put(
                org.json.JSONObject()
                    .put("id", m.streamId)
                    .put("name", m.name)
                    .put("poster", m.poster)
                    .put("cat", m.categoryId)
                    .put("rating", m.rating)
                    .put("ext", m.ext)
                    .put("added", m.added)
                    .put("kind", if (m.streamId in f.trending) "t" else if (m.streamId in f.fresh) "n" else "")
            )
        }
        prefs.featuredCache = org.json.JSONObject().put("src", featuredSource()).put("films", arr).toString()
    }

    /** Works out New Episodes and Because You Watched, once per change of lists or of what was watched. */
    fun ensureHomeExtras() {
        val r = repo ?: return
        val key = listOf(r, reloadToken, vodVersion, lastWatched, profile?.id)
        if (homeExtrasFor == key) return
        homeExtrasFor = key
        homeExtrasJob?.cancel()
        homeExtrasJob = viewModelScope.launch {
            waitForHomeRows()
            waitForQuiet()
            val fresh = newEpisodesFor(r)
            if (repo === r) bringNewEpisodesForward(r)
            val (becauseOf, because) = becauseYouWatched(r)
            if (repo === r) homeExtras = HomeExtras(fresh, becauseOf, because)
        }
    }

    /**
     * A series in My Series that's had a new episode since we last looked moves to the front of the
     * row (newest first), and stays there until you move it or another one gets a new episode.
     * The first time, the whole row is put in that order.
     */
    private suspend fun bringNewEpisodesForward(r: Repository) {
        val mine = favourites.filter { it.type == ContentType.SERIES }
        if (mine.isEmpty()) return
        val all = try {
            r.allSeries()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        } catch (e: OutOfMemoryError) {
            return
        }
        val byId = kotlinx.coroutines.withContext(quietWork) {
            val m = HashMap<Int, Series>()
            for (s in all) {
                m[s.seriesId] = s
                for (v in s.versions) m.putIfAbsent(v.seriesId, s)
            }
            m
        }
        val known = prefs.favSeriesUpdated
        val now = HashMap<Int, Long>()
        val newer = ArrayList<Pair<Favourite, Long>>()
        val fresh = HashSet<Int>()
        for (f in mine) {
            val s = byId[f.id] ?: continue
            val updated = (listOf(s) + s.versions).maxOf { it.updated }
            now[f.id] = updated
            val before = known[f.id]
            // The first time, all of them, so the row starts off in order.
            if (before != null && updated > before) fresh += f.id
            if (!prefs.favSeriesSorted || (before != null && updated > before)) newer += f to updated
        }
        prefs.favSeriesUpdated = now
        // Tagged on the row until they're opened. Any that have left My Series are forgotten.
        val tagged = (freshSeries + fresh).intersect(mine.map { it.id }.toSet())
        if (tagged != freshSeries) {
            freshSeries = tagged
            prefs.freshSeries = tagged
        }
        if (now.isNotEmpty()) prefs.favSeriesSorted = true
        if (newer.isEmpty()) return
        val moved = newer.sortedByDescending { it.second }.map { it.first }
        val front = moved.map { it.key }.toSet()
        val rest = favourites.filterNot { it.key in front }
        // Series go before the rest of the list; films and channels keep their own order among themselves.
        favourites.clear()
        favourites.addAll(moved + rest)
        prefs.favourites = favourites.toList()
    }

    private suspend fun newEpisodesFor(r: Repository): List<Series> {
        // Series watched before this was added count from their Continue Watching entry.
        val seen = HashMap(seriesSeen)
        for (h in history) if (h.type == ContentType.SERIES && h.seriesId > 0 && h.seriesId !in seen) seen[h.seriesId] = h.updatedAt
        if (seen.isEmpty()) return emptyList()
        val all = try {
            r.allSeries()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return emptyList()
        } catch (e: OutOfMemoryError) {
            return emptyList()
        }
        return kotlinx.coroutines.withContext(quietWork) {
            all.mapNotNull { s ->
                val copies = listOf(s) + s.versions
                val watchedAt = copies.mapNotNull { seen[it.seriesId] }.maxOrNull() ?: return@mapNotNull null
                val updatedMs = copies.maxOf { it.updated } * 1000L
                // A minute's grace, as the provider's clock and ours never quite agree.
                if (updatedMs > watchedAt + 60_000L) s to updatedMs else null
            }.sortedByDescending { it.second }.map { it.first }.distinctBy { it.seriesId }.take(20)
        }
    }

    private suspend fun becauseYouWatched(r: Repository): Pair<String?, List<Any>> {
        val last = lastWatched
        val id = last.substringAfter(':').toIntOrNull() ?: return null to emptyList()
        return try {
            if (last.startsWith("m:")) {
                // Only from lists already loaded: Home shouldn't download the whole library for this.
                val movie = r.loadedMovies().firstOrNull { m -> m.streamId == id || m.versions.any { it.streamId == id } }
                    ?: return null to emptyList()
                val extras = try { movieExtras(movie, r.peekMovieInfo(movie.streamId)) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                val picks = moreLikeThis(movie, extras).filter { it.streamId != movie.streamId && !movieWatched(it) }.distinctBy { it.streamId }.take(20)
                Versions.cleanTitle(movie.name) to picks
            } else {
                val show = r.loadedSeries().firstOrNull { s -> s.seriesId == id || s.versions.any { it.seriesId == id } }
                    ?: return null to emptyList()
                val extras = try { seriesExtras(show, r.peekSeriesInfo(show.seriesId)) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                val picks = moreLikeThis(show, extras).filter { it.seriesId != show.seriesId }.distinctBy { it.seriesId }.take(20)
                Versions.cleanTitle(show.name) to picks
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null to emptyList()
        } catch (e: OutOfMemoryError) {
            null to emptyList()
        }
    }

    /** Home's rows in this profile's chosen order. */
    var homeOrder by mutableStateOf<List<String>>(emptyList())
        private set

    /** Home rows this profile has turned off. */
    var homeHidden by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Every row, in the profile's order: saved ones first, then any not yet placed, in their usual spot. */
    fun homeRowOrder(): List<String> {
        val known = HOME_ROWS.map { it.first }
        val saved = homeOrder.filter { it in known }
        if (saved.isEmpty()) return known
        val out = saved.toMutableList()
        for ((i, id) in known.withIndex()) if (id !in out) out.add(i.coerceAtMost(out.size), id)
        return out
    }

    fun moveHomeRow(id: String, by: Int) {
        val order = homeRowOrder().toMutableList()
        val from = order.indexOf(id)
        val to = from + by
        if (from < 0 || to !in order.indices) return
        order.removeAt(from)
        order.add(to, id)
        homeOrder = order
        prefs.homeOrder = order
    }

    fun toggleHomeRow(id: String) {
        val next = if (id in homeHidden) homeHidden - id else homeHidden + id
        homeHidden = next
        prefs.homeHidden = next
    }

    /** Steps through Normal, Large and Extra large text. */
    fun cycleTextSize() {
        val i = TEXT_SIZES.indexOfFirst { kotlin.math.abs(it.second - Txt.scale) < 0.01f }
        val next = TEXT_SIZES[(i + 1) % TEXT_SIZES.size].second
        Txt.scale = next
        prefs.textScale = next
    }

    val textSizeLabel: String
        get() = TEXT_SIZES.firstOrNull { kotlin.math.abs(it.second - Txt.scale) < 0.01f }?.first ?: "Normal"

    // ---- Recent searches ----

    var recentSearches by mutableStateOf(prefs.recentSearches)
        private set

    /** Remembers a search that found something, newest first, without repeats. */
    fun noteSearch(query: String) {
        val q = query.trim()
        if (q.length < 2 || recentSearches.firstOrNull().equals(q, ignoreCase = true)) return
        recentSearches = (listOf(q) + recentSearches.filterNot { it.equals(q, ignoreCase = true) }).take(8)
        prefs.recentSearches = recentSearches
    }

    fun clearRecentSearches() {
        recentSearches = emptyList()
        prefs.recentSearches = recentSearches
    }

    // ---- A stalling channel switches to another copy ----

    var autoRescue by mutableStateOf(prefs.autoRescue)
        private set

    fun toggleAutoRescue() {
        autoRescue = !autoRescue
        prefs.autoRescue = autoRescue
    }

    // ---- Artwork behind Home ----

    var homeArtwork by mutableStateOf(prefs.homeArtwork)
        private set

    fun toggleHomeArtwork() {
        homeArtwork = !homeArtwork
        prefs.homeArtwork = homeArtwork
        if (!homeArtwork) homeArt = null
    }

    /** The picture behind Home: the highlighted film's or series' artwork, or null for the plain glow. */
    var homeArt by mutableStateOf<String?>(null)
        private set
    private var homeArtJob: kotlinx.coroutines.Job? = null

    /**
     * Called as posters gain and lose the highlight. It waits a moment before changing, so moving
     * quickly along a row doesn't load a picture for every poster passed.
     */
    fun highlightArt(url: String?) {
        if (!homeArtwork) return
        homeArtJob?.cancel()
        homeArtJob = viewModelScope.launch {
            kotlinx.coroutines.delay(if (url == null) 500 else 380)
            homeArt = url?.takeIf { it.isNotBlank() }
        }
    }

    fun toggleHints() {
        HintsSetting.show = !HintsSetting.show
        prefs.showHints = HintsSetting.show
    }

    /** The same channel in every quality its group has, best first (just itself if there's one). */
    suspend fun channelCopies(c: Channel): List<Channel> {
        val r = repo ?: return listOf(c)
        val key = channelKey(c.name)
        val group = try {
            r.channels(c.categoryId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return listOf(c)
        }
        val found = group.filter { channelKey(it.name) == key }
        return (if (found.any { it.streamId == c.streamId }) found else found + c)
            .sortedByDescending { tagRank(channelParts(it.name).second) }
    }

    /** Show a channel's FHD, HD and SD copies as one (Settings → Show each channel once). */
    var channelsOnce by mutableStateOf(prefs.channelsOnce)
        private set

    fun toggleChannelsOnce() {
        channelsOnce = !channelsOnce
        prefs.channelsOnce = channelsOnce
    }

    // ---- Sorting Movies and Series ----

    var movieSort by mutableStateOf(prefs.movieSort)
        private set
    var seriesSort by mutableStateOf(prefs.seriesSort)
        private set

    fun cycleMovieSort() {
        movieSort = nextSort(movieSort)
        prefs.movieSort = movieSort
    }

    fun cycleSeriesSort() {
        seriesSort = nextSort(seriesSort)
        prefs.seriesSort = seriesSort
    }

    private fun nextSort(s: String): String {
        val ids = SORTS.map { it.first }
        return ids[(ids.indexOf(s) + 1) % ids.size]
    }

    /** Opens a film or series category from Home's "See all": switches tab and picks the category. */
    fun openCategory(tab: Int, categoryId: String) {
        if (tab == Tabs.MOVIES) movies.categoryId = categoryId else series.categoryId = categoryId
        this.tab = tab
        tabJump++
    }

    /** Goes up when something switches tab for you, so the TV can move its highlight to the new tab. */
    var tabJump by mutableIntStateOf(0)

    /** TVs: the top bar tucks away while you browse Home's rows below the banner. */
    var homeBarHidden by mutableStateOf(false)

    /** Whether the next episode starts by itself after a short countdown. */
    var autoplayNext by mutableStateOf(true)
        private set

    /** Phones: which way the app faces. 0 turns with the phone, 1 always upright, 2 always sideways. */
    var screenDirection by mutableStateOf(prefs.screenDirection)
        private set

    val screenDirectionLabel: String
        get() = when (screenDirection) {
            1 -> "Upright"
            2 -> "Sideways"
            else -> "Turn with phone"
        }

    fun cycleScreenDirection() {
        screenDirection = (screenDirection + 1) % 3
        prefs.screenDirection = screenDirection
    }

    fun toggleAutoplayNext() {
        autoplayNext = !autoplayNext
        prefs.autoplayNext = autoplayNext
    }

    /** Changes this profile's background colours. */
    fun chooseBackdrop(b: AppBackground) {
        Ember.backdrop = b
        prefs.backdrop = b.id
    }

    fun resetHomeRows() {
        homeOrder = emptyList()
        homeHidden = app.embertv.data.DEFAULT_HOME_HIDDEN
        prefs.homeOrder = emptyList()
        prefs.homeHidden = app.embertv.data.DEFAULT_HOME_HIDDEN
    }

    // ---- Keeping films and series up to date ----

    /** Goes up each time the film and series lists are updated in the background; screens re-read quietly. */
    var vodVersion by mutableIntStateOf(0)
        private set

    /** Whether the app is on screen. Background updates only run while it is. */
    var appVisible = true

    private var vodCheckedAt = System.currentTimeMillis()
    private var vodUpdating = false

    /**
     * Fetches the latest films and series every few hours while the app is open, and when it comes
     * back after a while (Fire TV keeps it running for days), so new additions turn up by themselves.
     */
    fun updateFilmsAndSeriesIfDue(force: Boolean = false) {
        val r = repo ?: return
        if (vodUpdating) return
        val now = System.currentTimeMillis()
        if (!force && now - vodCheckedAt < VOD_UPDATE_EVERY_MS) return
        vodUpdating = true
        viewModelScope.launch {
            try {
                val fresh = r.refreshFilmsAndSeries()
                if (repo !== r) return@launch
                vodCheckedAt = System.currentTimeMillis()
                vodVersion++
                val films = fresh.newMovies.coerceAtLeast(0)
                val shows = fresh.newSeries.coerceAtLeast(0)
                refreshHomeQuietly()
                if (films + shows > 0) {
                    // Not in the middle of something: a player or a detail page.
                    if (stack.lastOrNull() is Screen.Home) {
                        val parts = listOfNotNull(
                            if (films > 0) "$films new ${if (films == 1) "movie" else "movies"}" else null,
                            if (shows > 0) "$shows new series" else null,
                        )
                        notify(parts.joinToString(" and ") + " added")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Try again in half an hour rather than waiting the full gap.
                vodCheckedAt = System.currentTimeMillis() - VOD_UPDATE_EVERY_MS + 30 * 60_000L
            } catch (e: OutOfMemoryError) {
                vodCheckedAt = System.currentTimeMillis()
            } finally {
                vodUpdating = false
            }
        }
    }

    /** Which saved Home belongs to this account and profile. */
    private fun homeCacheKey(): String {
        val acc = account
        return "${acc?.server}|${acc?.username}|${profile?.id}".hashCode().toUInt().toString(16)
    }

    private fun saveHome(feed: HomeFeed) {
        val key = homeCacheKey()
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { HomeCache.write(ctx, key, feed) }
    }

    /** Re-builds Home in the background and swaps it in, keeping what's on screen meanwhile. */
    private fun refreshHomeQuietly() {
        val r = repo ?: return
        if (homeFeed !is LoadResult.Ok) return
        viewModelScope.launch {
            try {
                val feed = loadHomeFeed(r)
                if (repo === r) {
                    homeFeed = LoadResult.Ok(feed)
                    saveHome(feed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep the Home that's showing.
            } catch (e: OutOfMemoryError) {
            }
        }
    }

    fun ensureHome() {
        val r = repo ?: return
        val key = r to reloadToken
        if (homeFor == key && homeFeed !is LoadResult.Err) return
        homeFor = key
        homeJob?.cancel()
        // Home opens straight away: its own rows (Continue Watching, your channels, the banner) need
        // nothing from the provider, and the provider's rows show a placeholder while they load.
        homeFeed = LoadResult.Ok(HomeFeed.loadingAll())
        val cacheKey = homeCacheKey()
        val ctx = getApplication<Application>()
        homeJob = viewModelScope.launch {
            // Last time's rows, if they were saved: Home is filled in at once, then quietly updated.
            val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { HomeCache.read(ctx, cacheKey) }
            if (saved != null && repo === r) homeFeed = LoadResult.Ok(saved)
            try {
                // Without saved rows, each part shows as soon as it's in; with them, the new rows
                // swap in together once they're all here, so nothing flickers.
                val feed = loadHomeFeed(r, onProgress = if (saved == null) { f -> if (repo === r) homeFeed = LoadResult.Ok(f) } else null)
                if (repo === r) {
                    homeFeed = LoadResult.Ok(feed)
                    saveHome(feed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep last time's rows if there were any; otherwise say so where they'd be.
                if (saved == null) homeFeed = LoadResult.Err(e.message ?: "Something went wrong.")
            } catch (e: OutOfMemoryError) {
                if (saved == null) homeFeed = LoadResult.Err("That list is too big for this device to load all at once.")
            }
        }
    }

    // ---- Navigation ----

    /** The tallest the TV banner has been, in pixels, so it keeps one steady height (see TvTopBanner). */
    var tvBannerTallest = 0

    /** Pages that grew out of a poster when they opened, by their place in the stack, so Back can match. */
    val openedFrom = mutableMapOf<Int, OpenFrom>()

    /** The place in the stack of the page that's just opened (0 after going back), so only a fresh page plays its opening. */
    var justOpened = 0
        private set

    private var pickedFrom: OpenFrom? = null

    /** A poster was picked at [bounds] on screen: the page it opens grows out of it, like the Apple TV app. */
    fun notePickedFrom(bounds: androidx.compose.ui.geometry.Rect, image: String, title: String) {
        pickedFrom = OpenFrom(bounds, image, title)
    }

    fun push(screen: Screen) {
        if (screen is Screen.SeriesDetail) openedSeries(screen.series.versions.map { it.seriesId } + screen.series.seriesId)
        // A channel that comes in several qualities: with Quality to play set to "Ask each time",
        // ask which one before it opens, like films.
        if (screen is Screen.PlayLive && qualityChoice == "ask" && channelsOnce) {
            val ch = screen.channels.getOrNull(screen.index)
            if (ch != null) {
                viewModelScope.launch {
                    val copies = channelCopies(ch)
                    // Remembered from last time (Settings → Remember quality per channel).
                    val remembered = if (rememberChannelQuality) prefs.channelQuality(channelParts(ch.name).first) else null
                    val match = remembered?.let { tag -> copies.firstOrNull { (channelParts(it.name).second ?: "SD") == tag } }
                    if (copies.size > 1 && match != null) {
                        val list = screen.channels.toMutableList()
                        list[screen.index] = match
                        pushNow(Screen.PlayLive(list, screen.index))
                    } else if (copies.size > 1) {
                        choosingVersion = VersionChoice.ForChannel(channelParts(ch.name).first, copies, screen.channels, screen.index)
                    } else {
                        pushNow(screen)
                    }
                }
                return
            }
        }
        pushNow(screen)
    }

    /** Remember the quality picked for each channel (off unless turned on in Settings). */
    var rememberChannelQuality by mutableStateOf(prefs.rememberChannelQuality)
        private set

    fun toggleRememberChannelQuality() {
        rememberChannelQuality = !rememberChannelQuality
        prefs.rememberChannelQuality = rememberChannelQuality
        // Turning it off forgets the choices, so turning it back on starts fresh.
        if (!rememberChannelQuality) prefs.clearChannelQualities()
    }

    /** Notes [copy]'s quality for its channel, when remembering is on. */
    fun noteChannelQuality(copy: Channel) {
        if (!rememberChannelQuality) return
        val (name, tag) = channelParts(copy.name)
        prefs.setChannelQuality(name, tag ?: "SD")
    }

    /** Opens the copy picked from the quality card, in place of the one in the list. */
    fun playChannelCopy(choice: VersionChoice.ForChannel, i: Int) {
        choosingVersion = null
        val copy = choice.copies.getOrNull(i) ?: return
        noteChannelQuality(copy)
        val list = choice.channels.toMutableList()
        if (choice.index in list.indices) list[choice.index] = copy
        pushNow(Screen.PlayLive(list, choice.index))
    }

    /** Swaps the playing channel's list for [channels] (the TV guide picked a channel outside it). */
    fun replacePlayer(channels: List<Channel>, index: Int) {
        if (stack.last() is Screen.PlayLive) pop()
        pushNow(Screen.PlayLive(channels, index))
    }

    private fun pushNow(screen: Screen) {
        // With another player chosen in Settings, channels and videos open there instead.
        // With a TV chosen from the phone, it plays there instead.
        val target = castTarget
        if (target != null && (screen is Screen.PlayLive || screen is Screen.PlayVod)) {
            sendToTv(screen, target)
            return
        }
        pushHere(screen)
    }

    /** Opens [screen] on this device (or in the chosen other player). */
    private fun pushHere(screen: Screen) {
        val pkg = externalPlayer
        if (pkg.isNotEmpty() && (screen is Screen.PlayLive || screen is Screen.PlayVod)) {
            if (openExternally(screen, pkg)) return
            notify("Couldn't open ${externalPlayerName()}, so playing here")
        }
        returnKeys.add(lastFocusKey)
        val depth = stack.size + 1
        val picked = pickedFrom?.takeIf { System.currentTimeMillis() - it.at < 1_500 }
        pickedFrom = null
        if (picked != null && (screen is Screen.MovieDetail || screen is Screen.SeriesDetail)) openedFrom[depth] = picked
        else openedFrom.remove(depth)
        justOpened = depth
        stack.add(screen)
    }

    fun pop() {
        if (stack.size <= 1) return
        val wasVod = stack.last() is Screen.PlayVod
        stack.removeAt(stack.lastIndex)
        justOpened = 0
        // "Stop after this episode" was for the one that was playing.
        if (wasVod) sleepAfterThis = false
        // Give the player a moment to save where it stopped, then share it with the TV.
        if (wasVod) viewModelScope.launch { kotlinx.coroutines.delay(1_500); syncProgressWithTvs(force = true) }
        restoreClaimed = false
        restoreFocusKey = if (returnKeys.isNotEmpty()) returnKeys.removeAt(returnKeys.lastIndex) else null
    }

    fun notify(text: String) {
        notice = Notice(text)
    }

    fun clearNotice(n: Notice) {
        if (notice == n) notice = null
    }

    // ---- Favourites ----

    /** Channels hidden on this profile. */
    var hiddenChannels by mutableStateOf<Set<Int>>(emptySet())
        private set

    /** Hides or shows channels; the lists, guide and channel up/down update straight away. */
    fun setChannelsHidden(ids: Collection<Int>, hidden: Boolean) {
        val next = if (hidden) hiddenChannels + ids else hiddenChannels - ids.toSet()
        if (next == hiddenChannels) return
        hiddenChannels = next
        prefs.hiddenChannels = next
        repo?.hiddenChannels = next
    }

    /** Called when leaving the channel editor, so open lists pick up hidden channels. */
    fun channelsEdited() {
        reloadToken++
    }

    /** Moves a favourite channel up (-1) or down (+1) among the favourite channels. */
    fun moveFavouriteChannel(key: String, by: Int): Boolean {
        val liveIdx = favourites.indices.filter { favourites[it].type == ContentType.LIVE }
        val pos = liveIdx.indexOfFirst { favourites[it].key == key }
        val target = pos + by
        if (pos < 0 || target !in liveIdx.indices) return false
        val a = liveIdx[pos]
        val b = liveIdx[target]
        val item = favourites[a]
        favourites[a] = favourites[b]
        favourites[b] = item
        prefs.favourites = favourites.toList()
        return true
    }

    /** Moves a film up or down My Movies, or a series up or down My Series (the order they show on Home). */
    fun moveMyListItem(key: String, by: Int): Boolean {
        val type = favourites.firstOrNull { it.key == key }?.type ?: return false
        val idx = favourites.indices.filter { favourites[it].type == type }
        val pos = idx.indexOfFirst { favourites[it].key == key }
        val target = pos + by
        if (pos < 0 || target !in idx.indices) return false
        val a = idx[pos]
        val b = idx[target]
        val item = favourites[a]
        favourites[a] = favourites[b]
        favourites[b] = item
        prefs.favourites = favourites.toList()
        return true
    }

    fun removeFavourite(key: String) {
        if (favourites.removeAll { it.key == key }) prefs.favourites = favourites.toList()
    }

    fun isFavourite(type: ContentType, id: Int): Boolean = favKeys.contains(favouriteKey(type, id))

    fun toggleFavourite(f: Favourite) {
        val i = favourites.indexOfFirst { it.key == f.key }
        // Films go to My Movies and series to My Series, each its own row on Home.
        val list = if (f.type == ContentType.LIVE) "favourites" else myListName(f.type)
        if (i >= 0) {
            favourites.removeAt(i)
            notify("Removed from $list")
        } else {
            favourites.add(0, f)
            notify("Added to $list")
        }
        prefs.favourites = favourites.toList()
    }

    /**
     * Held on something in a list of favourites: it leaves the list, so the highlight goes to the
     * one after it (or before, at the end), or back to the category when that was the last.
     */
    fun takeOutOfFavourites(f: Favourite, keys: List<String>, at: Int, category: String) {
        toggleFavourite(f)
        restoreClaimed = false
        restoreFocusKey = keys.getOrNull(at + 1) ?: keys.getOrNull(at - 1) ?: category
    }

    fun favouriteOf(c: Channel) = Favourite(ContentType.LIVE, c.streamId, c.name, c.icon, c.categoryId, "", c.num)
    fun favouriteOf(m: Movie) = Favourite(ContentType.MOVIE, m.streamId, m.name, m.poster, m.categoryId, m.ext)
    fun favouriteOf(s: Series) = Favourite(ContentType.SERIES, s.seriesId, s.name, s.cover, s.categoryId)

    // ---- Settings ----

    fun toggleStreamFormat() {
        val next = if (streamFormat == "m3u8") "ts" else "m3u8"
        streamFormat = next
        prefs.streamFormat = next
    }

    fun toggleUserAgent() {
        val next = if (userAgent == DEFAULT_USER_AGENT) app.embertv.data.VLC_USER_AGENT else DEFAULT_USER_AGENT
        userAgent = next
        prefs.userAgent = next
        val acc = account ?: return
        startSession(acc, accountInfo)
        reloadToken++
    }

    /** Pause and rewind live TV, using the provider's catch-up on channels that have it. */
    var timeshiftOn by mutableStateOf(prefs.timeshiftMinutes > 0)
        private set

    fun toggleTimeshift() {
        timeshiftOn = !timeshiftOn
        prefs.timeshiftMinutes = if (timeshiftOn) 30 else 0
    }

    /** The provider's rewind for [c], from [startSec] for [minutes]; null when not signed in. */
    fun timeshiftUrl(c: Channel, startSec: Long, minutes: Int): String? {
        val r = repo ?: return null
        val hint = (r.cachedEpg(c.streamId).orEmpty() + r.cachedFullEpg(c.streamId).orEmpty()).firstOrNull { it.serverStart.isNotBlank() }
        return r.client.timeshiftUrl(c.streamId, startSec, minutes, accountInfo?.serverTimezone ?: "", hint)
    }

    /** Why the app closed last time, if it crashed; shown once. */
    var crashNote by mutableStateOf<String?>(CrashNote.take(getApplication()))

    /** Picture zoom for live TV and films: 0 fit, 1 zoom, 2 stretch. Remembered. */
    var pictureMode by mutableStateOf(prefs.pictureMode.coerceIn(0, 2))
        private set

    val pictureModeLabel: String
        get() = PICTURE_MODES[pictureMode]

    fun setPicture(mode: Int, announce: Boolean = true) {
        val m = mode.coerceIn(0, 2)
        if (m == pictureMode) return
        pictureMode = m
        prefs.pictureMode = m
        if (announce) notify("Picture: ${PICTURE_MODES[m]}")
    }

    fun cyclePicture(announce: Boolean = true) = setPicture((pictureMode + 1) % 3, announce)

    var startOn by mutableStateOf(prefs.startOn)
        private set
    private var startupApplied = false

    fun cycleStartOn() {
        val steps = listOf("home", "last", "guide")
        val next = steps[(steps.indexOf(startOn) + 1) % steps.size]
        startOn = next
        prefs.startOn = next
    }

    fun startOnLabel(): String = when (startOn) {
        "last" -> "Last channel"
        "guide" -> "TV guide"
        else -> "Home"
    }

    /** Once per launch, after signing in and choosing a profile: go where the app should open. */
    fun applyStartup() {
        if (startupApplied || repo == null || pickingProfile) return
        startupApplied = true
        // Opened from a reminder: that decides where to go.
        if (pendingAlert != null || openingAlert) return
        when (startOn) {
            "last" -> {
                val last = recentChannels.firstOrNull()
                // Straight back to the copy you were watching, without asking about quality.
                if (last != null && stack.size == 1) playChannel(last.toChannel(), ask = false)
            }
            "guide" -> tab = Tabs.GUIDE
        }
    }

    fun cycleScreensaver() {
        val steps = listOf(3, 5, 10, 0)
        val next = steps[(steps.indexOf(screensaverMinutes) + 1) % steps.size]
        screensaverMinutes = next
        prefs.screensaverMinutes = next
    }

    /** The film or show the screensaver is showing (a Movie or Series), for OK to open. */
    var screensaverTarget: Any? = null

    /**
     * Records a button press. Returns true if it woke the screensaver (and should go no further).
     * OK on the screensaver also opens what it was showing.
     */
    fun userActivity(wake: Boolean = true, keyCode: Int = 0): Boolean {
        lastActivity = android.os.SystemClock.uptimeMillis()
        if (screensaver && wake) {
            screensaver = false
            val ok = keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
                keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
            when (val t = screensaverTarget) {
                is Movie -> if (ok) push(Screen.MovieDetail(t))
                is Series -> if (ok) push(Screen.SeriesDetail(t))
            }
            screensaverTarget = null
            return true
        }
        return false
    }

    /** Coming back to the app: straight to where you were, never the screensaver. */
    fun appResumed() {
        syncProgressWithTvs()
        maybeCheckForUpdates()
        screensaver = false
        screensaverTarget = null
        lastActivity = android.os.SystemClock.uptimeMillis()
    }

    /** Starts the screensaver after a while without button presses, except during playback and pop-ups. */
    fun checkIdle() {
        // Never while the app is in the background: it would be waiting, already on, when you came back.
        if (!appVisible) {
            lastActivity = android.os.SystemClock.uptimeMillis()
            return
        }
        if (screensaver || screensaverMinutes == 0) return
        val busy = repo == null || pickingProfile || playerOpen || dueReminder != null || update != null
        if (busy) {
            lastActivity = android.os.SystemClock.uptimeMillis()
            return
        }
        if (android.os.SystemClock.uptimeMillis() - lastActivity >= screensaverMinutes * 60_000L) screensaver = true
    }

    fun toggleInvertZap() {
        invertZap = !invertZap
        prefs.invertZap = invertZap
    }

    // ---- Watching ----

    fun recordChannel(c: Channel) {
        val f = favouriteOf(c)
        recentChannels.removeAll { it.id == f.id }
        recentChannels.add(0, f)
        while (recentChannels.size > 15) recentChannels.removeAt(recentChannels.lastIndex)
        prefs.recentChannels = recentChannels.toList()
    }

    fun cycleAudioLanguage() {
        val next = if (audioLanguage.isEmpty()) "en" else ""
        audioLanguage = next
        prefs.audioLanguage = next
    }

    fun cycleSubtitles() {
        val next = if (subtitleMode == "off") "en" else "off"
        subtitleMode = next
        prefs.subtitleMode = next
    }

    private val sleepSteps = listOf(0, 15, 30, 60, 90, 120)

    /** Off → 15 → 30 → 60 → 90 → 120 minutes → off. */
    fun cycleSleepTimer() {
        val remaining = sleepAt?.let { ((it - System.currentTimeMillis()) / 60_000L).toInt() } ?: 0
        val next = sleepSteps.firstOrNull { it > remaining + 1 } ?: 0
        sleepAfterThis = false
        sleepAt = if (next == 0) null else System.currentTimeMillis() + next * 60_000L
        notify(if (next == 0) "Sleep timer off" else "Sleep timer: $next minutes")
    }

    /** Stops when the programme on now ends (live TV). */
    fun sleepAtTime(ms: Long) {
        sleepAfterThis = false
        sleepAt = ms
        notify("Sleep timer: stops at ${formatClock(ms / 1000)}")
    }

    /** Stops when the film or episode playing now ends, instead of moving on to the next one. */
    var sleepAfterThis by mutableStateOf(false)
        private set

    fun toggleSleepAfterThis() {
        sleepAfterThis = !sleepAfterThis
        if (sleepAfterThis) sleepAt = null
        notify(if (sleepAfterThis) "Sleep timer: stops when this ends" else "Sleep timer off")
    }

    /** The player reached the end with [sleepAfterThis] on. True if it should stop here. */
    fun takeSleepAfterThis(): Boolean {
        if (!sleepAfterThis) return false
        sleepAfterThis = false
        notify("Sleep timer: playback stopped")
        return true
    }

    /** The last minute of the timer: a card asks whether you're still watching. */
    var sleepWarning by mutableStateOf(false)

    fun keepWatching(minutes: Int) {
        sleepWarning = false
        sleepAt = System.currentTimeMillis() + minutes * 60_000L
        notify("Sleep timer: $minutes more minutes")
    }

    fun sleepOff() {
        sleepWarning = false
        sleepAt = null
        sleepAfterThis = false
        notify("Sleep timer off")
    }

    fun sleepMinutesLeft(now: Long = System.currentTimeMillis()): Int? =
        sleepAt?.let { ((it - now + 59_999L) / 60_000L).toInt().coerceAtLeast(0) }

    /** Called when the sleep timer runs out: stop anything that's playing. */
    fun sleepNow() {
        sleepAt = null
        sleepWarning = false
        var stopped = false
        while (stack.size > 1 && (stack.last() is Screen.PlayLive || stack.last() is Screen.PlayVod)) {
            pop()
            stopped = true
        }
        if (stopped) notify("Sleep timer: playback stopped")
    }

    // ---- Updates ----

    fun checkForUpdates(manual: Boolean) {
        updateCheckedAt = android.os.SystemClock.elapsedRealtime()
        viewModelScope.launch {
            val latest = Updates.latest(app.embertv.BuildConfig.UPDATE_REPO)
            when {
                // Couldn't look just now, but one was found earlier: offer that.
                latest == null && manual && updateAvailable != null -> update = updateAvailable
                latest == null -> if (manual) notify("Couldn't check for updates")
                latest.versionCode > app.embertv.BuildConfig.VERSION_CODE -> {
                    updateAvailable = latest
                    // "Not now" on this version holds it back for a day, unless asked for in Settings.
                    val snoozed = prefs.updateSnoozedCode == latest.versionCode && System.currentTimeMillis() < prefs.updateSnoozedUntil
                    if (manual || !snoozed) update = latest
                }
                manual -> notify("You're up to date (version ${app.embertv.BuildConfig.VERSION_NAME})")
            }
        }
    }

    /** Looks again when it's been a while: a Fire Stick can leave the app running for days. */
    fun maybeCheckForUpdates() {
        if (repo == null || update != null || updateProgress != null) return
        if (android.os.SystemClock.elapsedRealtime() - updateCheckedAt < 4 * 3600_000L) return
        checkForUpdates(manual = false)
    }

    /** "Not now": that version isn't offered again for a day. Settings still shows it. */
    fun dismissUpdate() {
        update?.let {
            prefs.updateSnoozedCode = it.versionCode
            prefs.updateSnoozedUntil = System.currentTimeMillis() + 24 * 3600_000L
        }
        update = null
        updateProgress = null
    }

    fun installUpdate() {
        val info = update ?: return
        if (updateProgress != null) return
        val context = getApplication<Application>()
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                notify("Allow Streammania to install apps, then choose Install again")
            } catch (e: ActivityNotFoundException) {
                notify("Allow Streammania under Settings → Install unknown apps, then try again")
            }
            return
        }
        updateProgress = 0f
        viewModelScope.launch {
            try {
                val file = Updates.download(info, File(context.cacheDir, "updates")) { p ->
                    viewModelScope.launch { updateProgress = p }
                }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                context.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                update = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(e.message ?: "The update couldn't be downloaded")
            } finally {
                updateProgress = null
            }
        }
    }

    // ---- Playback ----

    fun liveUrl(c: Channel, alternate: Boolean): String {
        val format = if (alternate) (if (streamFormat == "m3u8") "ts" else "m3u8") else streamFormat
        return repo?.client?.liveUrl(c.streamId, format) ?: ""
    }

    /** Opens the quality choice for a film straight away, whatever Settings → Quality to play says. */
    fun chooseMovieQuality(m: Movie, fromStart: Boolean) {
        val versions = versionsOf(m)
        if (versions.size <= 1) {
            playMovie(m, fromStart)
            return
        }
        foundVersions["m:${m.streamId}"] = versions
        choosingVersion = VersionChoice.ForMovie(Versions.cleanTitle(m.name), versions, if (fromStart) 0L else moviePosition(m))
    }

    /** What happens with qualities when Play is pressed, in words, for the film page. */
    val qualityPlan: String
        get() = when (qualityChoice) {
            "best" -> "Plays the best quality"
            "FHD" -> "Plays Full HD when there is one"
            "HD" -> "Plays HD when there is one"
            else -> "Choose when you play"
        }

    /** Plays a film, asking which quality first when there's more than one (unless set in Settings). */
    fun playMovie(m: Movie, fromStart: Boolean) {
        // Still looking for other qualities: finish that first, so the choice is always offered.
        if (mergeVersions && m.streamId !in checkedMovies) {
            // Give the check a few seconds at most: on a big library the full film list can take a
            // while, and Play should never just sit there. It plays with what's known so far.
            notify("Checking for other qualities…")
            checkedMovies += m.streamId
            // The check carries on in the background if it runs out of time, ready for next time.
            val check = viewModelScope.launch { loadVersions(m) }
            viewModelScope.launch {
                kotlinx.coroutines.withTimeoutOrNull(VERSION_CHECK_MS) { check.join() }
                playMovie(m, fromStart)
            }
            return
        }
        val versions = versionsOf(m)
        val startAt = if (fromStart) 0L else moviePosition(m)
        if (versions.size > 1) {
            // Remember the group, so the player can offer the other qualities while you watch.
            foundVersions["m:${m.streamId}"] = versions
            val auto = autoVersion(versions.map { it.quality })
            if (auto == null) {
                choosingVersion = VersionChoice.ForMovie(Versions.cleanTitle(m.name), versions, startAt)
            } else {
                // Picked for you by Settings: say which, so it's never a mystery.
                notify("Playing in ${versions[auto].quality.title}")
                playMovieVersion(versions[auto], startAt)
            }
            return
        }
        playMovieVersion(m, startAt)
    }

    fun playMovieVersion(m: Movie, startAt: Long) {
        choosingVersion = null
        val r = repo ?: return
        val key = "movie:${m.streamId}"
        val start = startAt
        val art = r.peekMovieInfo(m.streamId)?.backdrop?.takeIf { it.isNotBlank() } ?: m.poster
        val item = VodItem(
            key = key,
            title = if (mergeVersions) Versions.cleanTitle(m.name) else m.name,
            subtitle = "",
            url = r.client.movieUrl(m.streamId, m.ext),
            contentId = m.streamId,
            image = art,
            seriesCover = m.poster,
            ext = m.ext,
        )
        push(Screen.PlayVod(listOf(item), 0, start))
    }

    /** Plays episodes, asking which quality first when the show comes in more than one. */
    fun playEpisodes(s: Series, episodes: List<Episode>, index: Int, fromStart: Boolean) {
        if (index !in episodes.indices) return
        val versions = versionsOf(s)
        if (versions.size > 1) {
            foundVersions["s:${s.seriesId}"] = versions
            val auto = autoVersion(versions.map { it.quality })
            if (auto == null) {
                choosingVersion = VersionChoice.ForEpisode(Versions.cleanTitle(s.name), versions, s, episodes, index, fromStart)
            } else {
                playEpisodeVersion(versions[auto], s, episodes, index, fromStart)
            }
            return
        }
        playEpisodesIn(s, episodes, index, fromStart, null)
    }

    /** Plays the same episode from another version of the show, matched by season and episode number. */
    fun playEpisodeVersion(target: Series, from: Series, episodes: List<Episode>, index: Int, fromStart: Boolean) {
        choosingVersion = null
        val r = repo ?: return
        if (target.seriesId == from.seriesId) {
            playEpisodesIn(from, episodes, index, fromStart, null)
            return
        }
        val ep = episodes[index]
        viewModelScope.launch {
            val info = try {
                r.seriesInfo(target.seriesId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val season = info?.episodes?.get(ep.season).orEmpty()
            val i = season.indexOfFirst { it.number == ep.number }
            if (i >= 0) {
                playEpisodesIn(target.copy(name = from.name), season, i, fromStart, "ep:${ep.id}")
            } else {
                notify("That episode isn't in ${target.quality.badge.ifEmpty { "that version" }}, so playing this one")
                playEpisodesIn(from, episodes, index, fromStart, null)
            }
        }
    }

    /** [fallbackKey]: resume from there if this exact episode has no saved position (same episode, other quality). */
    private fun playEpisodesIn(s: Series, episodes: List<Episode>, index: Int, fromStart: Boolean, fallbackKey: String?) {
        val r = repo ?: return
        if (index !in episodes.indices) return
        val items = episodes.map { e ->
            VodItem(
                key = "ep:${e.id}",
                title = s.name,
                subtitle = "Season ${e.season} · Episode ${e.number}  ${e.title}",
                url = r.client.episodeUrl(e.id, e.ext),
                seriesId = s.seriesId,
                episodeId = e.id,
                contentId = e.id,
                image = e.image.ifBlank { r.peekSeriesInfo(s.seriesId)?.backdrop?.takeIf { it.isNotBlank() } ?: s.cover },
                seriesCover = s.cover,
                ext = e.ext,
            )
        }
        val start = when {
            fromStart -> 0L
            else -> prefs.position(items[index].key).takeIf { it > 0 } ?: fallbackKey?.let { prefs.position(it) } ?: 0L
        }
        push(Screen.PlayVod(items, index, start))
    }

    fun saveProgress(item: VodItem, positionMs: Long, durationMs: Long) {
        if (item.key.startsWith(CATCHUP_PREFIX)) return
        prefs.savePosition(item.key, positionMs, durationMs)
        val sid = item.seriesId
        val eid = item.episodeId
        if (sid != null && eid != null) prefs.setLastEpisode(sid, eid)
        updateHistory(item, positionMs, durationMs)
        // For New Episodes and Because You Watched on Home.
        if (sid != null) {
            noteSeriesSeen(sid)
            openedSeries(listOf(sid))
        }
        val watched = if (sid != null) "s:$sid" else if (item.contentId > 0) "m:${item.contentId}" else null
        if (watched != null && watched != lastWatched) {
            lastWatched = watched
            prefs.lastWatched = watched
        }
    }

    // ---- Catch-up ----

    /** Keeps the live screen's entry in step with zapping, so returning to it resumes the same channel. */
    fun noteLiveIndex(i: Int) {
        val top = stack.lastOrNull() as? Screen.PlayLive ?: return
        if (top.index != i) stack[stack.lastIndex] = top.copy(index = i)
    }

    /** Plays [p] on [channel] from the provider's recordings, from its start. */
    fun playCatchup(channel: Channel, p: Programme) {
        val r = repo ?: return
        val url = r.client.catchupUrl(channel.streamId, p, accountInfo?.serverTimezone ?: "")
        val item = VodItem(
            key = "$CATCHUP_PREFIX${channel.streamId}:${p.start}",
            title = p.title,
            subtitle = "${channel.name}  ·  ${formatDay(p.start)} ${formatClock(p.start)}",
            url = url,
            image = channel.icon,
        )
        push(Screen.PlayVod(listOf(item), 0, 0L))
    }

    // ---- Richer detail pages ----

    var tmdbKey by mutableStateOf(prefs.tmdbKey)
        private set
    private var tmdb: Tmdb? = prefs.tmdbKey.takeIf { it.isNotBlank() }?.let { Tmdb(it) }

    /** Saves a TMDB key after checking it works. Empty removes it. */
    fun saveTmdbKey(raw: String) {
        val key = raw.trim()
        if (key.isEmpty()) {
            tmdbKey = ""
            prefs.tmdbKey = ""
            tmdb = null
            notify("Movie details from TMDB turned off")
            return
        }
        viewModelScope.launch {
            val t = app.embertv.data.Tmdb(key)
            if (t.check()) {
                tmdbKey = key
                prefs.tmdbKey = key
                tmdb = t
                notify("TMDB connected: cast photos and suggestions are on")
            } else {
                notify("That TMDB key didn't work. Check it and try again")
            }
        }
    }

    private var prefetching: kotlinx.coroutines.Job? = null

    /**
     * Resting on a poster on the TV: its page's details (and extras) start loading, so they're
     * there when it's opened. Moving on before half a second cancels it; once asked for, a fetch
     * is allowed to finish so its answer's kept.
     */
    fun prefetch(screen: Screen) {
        val r = repo ?: return
        prefetching?.cancel()
        prefetching = viewModelScope.launch {
            delay(450)
            viewModelScope.launch {
                runCatching {
                    when (screen) {
                        is Screen.MovieDetail -> movieExtras(screen.movie, r.movieInfo(screen.movie.streamId))
                        is Screen.SeriesDetail -> seriesExtras(screen.series, r.seriesInfo(screen.series.seriesId))
                        else -> Unit
                    }
                }
            }
        }
    }

    suspend fun movieExtras(m: Movie, info: app.embertv.data.MovieInfo?): app.embertv.data.Extras? =
        tmdb?.extras("movie", info?.tmdbId ?: 0, m.name, info?.year ?: "")

    suspend fun seriesExtras(s: Series, info: app.embertv.data.SeriesInfo?): app.embertv.data.Extras? =
        tmdb?.extras("tv", info?.tmdbId ?: 0, s.name, info?.year ?: s.year)

    /**
     * TMDB's suggestions that you can actually watch, then more from the same category. Runs off the
     * main thread and only works out title keys for as many films as it needs: the whole library can
     * be tens of thousands of titles, and doing them all on screen froze the app.
     */
    suspend fun moreLikeThis(m: Movie, extras: app.embertv.data.Extras?): List<Movie> {
        val r = repo ?: return emptyList()
        val sameCategory = try {
            r.movies(m.categoryId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val pool = if (extras?.suggestions.isNullOrEmpty()) emptyList() else r.loadedMovies()
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            pickMore(
                ownName = m.name,
                suggestions = extras?.suggestions.orEmpty(),
                pool = pool,
                fallback = sameCategory.shuffled(java.util.Random(m.streamId.toLong())),
                name = { it.name },
                year = { Versions.year(it.name) },
            )
        }
    }

    suspend fun moreLikeThis(s: Series, extras: app.embertv.data.Extras?): List<Series> {
        val r = repo ?: return emptyList()
        val sameCategory = try {
            r.series(s.categoryId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val pool = if (extras?.suggestions.isNullOrEmpty()) emptyList() else r.loadedSeries()
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            pickMore(
                ownName = s.name,
                suggestions = extras?.suggestions.orEmpty(),
                pool = pool,
                fallback = sameCategory.shuffled(java.util.Random(s.seriesId.toLong())),
                name = { it.name },
                year = { null },
            )
        }
    }

    /**
     * The films and series in your provider's lists that [person] is in (from TMDB's credits).
     * Null when there's no TMDB key or the credits can't be read.
     */
    suspend fun withActor(person: app.embertv.data.CastMember): Pair<List<Movie>, List<Series>>? {
        val t = tmdb ?: return null
        val r = repo ?: return null
        if (person.id <= 0) return null
        val (films, shows) = t.creditsFor(person.id)
        if (films.isEmpty() && shows.isEmpty()) return emptyList<Movie>() to emptyList()
        suspend fun <T> safely(block: suspend () -> List<T>): List<T> = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val movies = if (films.isEmpty()) emptyList() else safely { r.allMovies() }
        val series = if (shows.isEmpty()) emptyList() else safely { r.allSeries() }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            fun <T> match(wanted: List<app.embertv.data.Suggestion>, pool: List<T>, name: (T) -> String, year: (T) -> String?): List<T> {
                val byKey = HashMap<String, app.embertv.data.Suggestion>()
                for (w in wanted) byKey.putIfAbsent(Versions.key(w.title), w)
                val found = LinkedHashMap<String, T>()
                for (item in pool) {
                    val k = Versions.key(name(item))
                    val w = byKey[k] ?: continue
                    val y = year(item)
                    if (k !in found && (w.year.isEmpty() || y == null || y == w.year)) found[k] = item
                }
                // In the order TMDB ranks them (best known first).
                return wanted.mapNotNull { found[Versions.key(it.title)] }.distinct()
            }
            match(films, movies, { it.name }, { Versions.year(it.name) }) to match(shows, series, { it.name }, { null })
        }
    }

    private fun <T> pickMore(
        ownName: String,
        suggestions: List<app.embertv.data.Suggestion>,
        pool: List<T>,
        fallback: List<T>,
        name: (T) -> String,
        year: (T) -> String?,
    ): List<T> {
        val own = Versions.key(ownName)
        val out = ArrayList<T>()
        val seen = HashSet<String>().apply { add(own) }
        if (suggestions.isNotEmpty() && pool.isNotEmpty()) {
            // Match suggestions by a cheap first word before the full title key.
            val wanted = suggestions.associateBy { Versions.key(it.title) }
            val firstWords = wanted.keys.mapNotNull { it.split(' ').firstOrNull()?.takeIf { w -> w.length > 1 } }.toSet()
            val found = HashMap<String, T>()
            for (item in pool) {
                val n = name(item)
                val first = n.lowercase().split(' ', ':', '-', '|').firstOrNull { it.length > 1 } ?: continue
                if (firstWords.none { n.contains(it, ignoreCase = true) } && first !in firstWords) continue
                val k = Versions.key(n)
                val sg = wanted[k] ?: continue
                val y = year(item)
                if (k !in found && (sg.year.isEmpty() || y == null || y == sg.year)) found[k] = item
            }
            for (k in wanted.keys) {
                val item = found[k] ?: continue
                if (seen.add(k)) out += item
                if (out.size >= 16) return out
            }
        }
        for (item in fallback) {
            if (seen.add(Versions.key(name(item)))) out += item
            if (out.size >= 16) break
        }
        return out
    }

    /** Opens a YouTube trailer in the YouTube app (or the browser if it isn't installed). */
    fun playTrailer(youtubeId: String) {
        val ctx = getApplication<Application>()
        val app = Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$youtubeId")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$youtubeId")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(app)
        } catch (e: ActivityNotFoundException) {
            try {
                ctx.startActivity(web)
            } catch (e2: ActivityNotFoundException) {
                notify("Install the YouTube app to watch trailers")
            }
        }
    }

    // ---- Live Sport Now and the score bug ----

    /** A match on now, and the channels found showing it (best first). */
    /** A match for the Home row; [searching] while its channels are still being looked for. */
    data class LiveSport(val match: Match, val hits: List<MatchHit>, val searching: Boolean = false)

    /** Your leagues, shown first in Live Sport Now. */
    var sportLeagues by mutableStateOf(prefs.sportLeagues)
        private set
    var sportOthers by mutableStateOf(prefs.sportOthers)
        private set

    fun setSportLeague(code: String, on: Boolean) = chooseSportLeagues(if (on) sportLeagues + code else sportLeagues - code)

    fun chooseSportLeagues(codes: Set<String>) {
        if (codes == sportLeagues) return
        sportLeagues = codes
        prefs.sportLeagues = codes
        restartLiveSport()
    }

    fun toggleSportOthers() {
        sportOthers = !sportOthers
        prefs.sportOthers = sportOthers
        restartLiveSport()
    }

    private fun restartLiveSport() {
        if (sportJob != null) watchLiveSport(true)
    }

    var sportOnHome by mutableStateOf(prefs.sportOnHome)
        private set
    /** Football on now (or about to start), for the Home row. */
    var liveSport by mutableStateOf<List<LiveSport>>(emptyList())
        private set
    private var sportJob: kotlinx.coroutines.Job? = null
    // Channel searches by match id, with when they were done.
    private val sportHits = HashMap<String, Pair<Long, List<MatchHit>>>()

    /** The channel showing an upcoming game, from the guide ("" = looked, not found). */
    val fixtureChannels = androidx.compose.runtime.mutableStateMapOf<String, String>()
    private val fixtureQueue = ArrayDeque<Match>()
    private var fixtureJob: kotlinx.coroutines.Job? = null

    /**
     * Looks up which channel an upcoming game is on, one at a time and only for games in the next
     * 18 hours (further ahead the guide usually doesn't reach). Each look is a few guide requests.
     */
    fun lookUpFixtureChannel(m: Match) {
        if (m.state != MatchState.UPCOMING || m.id in fixtureChannels || fixtureQueue.any { it.id == m.id }) return
        if (m.kickoff - System.currentTimeMillis() > 18 * 3600_000L) return
        val r = repo ?: return
        fixtureQueue.addLast(m)
        if (fixtureJob?.isActive == true) return
        fixtureJob = viewModelScope.launch {
            while (fixtureQueue.isNotEmpty()) {
                // A gentle background job: it waits for a quiet moment and never runs while
                // something's playing, so it doesn't slow down pages (or the picture) by
                // competing for the provider's attention.
                kotlinx.coroutines.delay(2_500)
                while (playerOpen || !appVisible) kotlinx.coroutines.delay(5_000)
                val next = fixtureQueue.removeFirst()
                val hit = try {
                    app.embertv.data.MatchFinder.find(r, next, nowSeconds(), guideBudget = 6) { _, _, _ -> }
                        .firstOrNull { it.score >= 8 }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                fixtureChannels[next.id] = hit?.channel?.let { channelParts(it.name).first } ?: ""
            }
        }
    }

    fun toggleSportOnHome() {
        sportOnHome = !sportOnHome
        prefs.sportOnHome = sportOnHome
        if (!sportOnHome) liveSport = emptyList()
    }

    /** Home calls this while it's showing: refreshes live matches every minute and finds their channels. */
    /** The next games in your leagues (Settings → My leagues), for Home when nothing's live. */
    var leagueFixtures by mutableStateOf<List<Match>>(emptyList())
        private set
    private var leagueJob: kotlinx.coroutines.Job? = null

    fun watchLiveSport(active: Boolean) {
        sportJob?.cancel()
        sportJob = null
        leagueJob?.cancel()
        leagueJob = null
        if (!active || !sportOnHome || profile?.kids == true) return
        val r = repo ?: return
        // Your leagues' next games, a week ahead, checked every half hour.
        leagueJob = viewModelScope.launch {
            while (true) {
                val mine = app.embertv.data.LEAGUES.filter { it.code in sportLeagues }
                if (mine.isEmpty()) {
                    leagueFixtures = emptyList()
                } else {
                    val next = try {
                        ScoresClient.upcoming(mine, 7)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (next != null) {
                        val nowMs = System.currentTimeMillis()
                        leagueFixtures = next.filter { it.state == MatchState.UPCOMING && it.kickoff > nowMs }.sortedBy { it.kickoff }.take(12)
                    }
                }
                kotlinx.coroutines.delay(30 * 60_000L)
            }
        }
        sportJob = viewModelScope.launch {
            // Let Home's own rows start first; the sport search can wait a moment.
            var waited = 0
            while ((homeFeed is LoadResult.Loading || (homeFeed as? LoadResult.Ok)?.value?.loading?.isNotEmpty() == true) && waited < 6_000) {
                kotlinx.coroutines.delay(500)
                waited += 500
            }
            while (true) {
                val nowMs = System.currentTimeMillis()
                val mine = sportLeagues
                // Your leagues, plus the usual ones too unless you've said only yours.
                val leagues = (app.embertv.data.LEAGUES.filter { it.code in mine } +
                    (if (sportOthers) app.embertv.data.POPULAR_LEAGUES else emptyList())).distinctBy { it.code }
                val matches = try {
                    ScoresClient.today(leagues)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }.filter {
                    it.state == MatchState.LIVE || (it.state == MatchState.UPCOMING && it.kickoff - nowMs in 0..15 * 60_000L)
                }.sortedWith(compareBy({ if (it.league.code in mine) 0 else 1 }, { if (it.state == MatchState.LIVE) 0 else 1 }, { it.kickoff }))
                    .take(8)
                // Every card straight away, with channels filled in as each search finishes.
                val out = ArrayList<LiveSport>()
                val start = matches.map { m ->
                    val cached = sportHits[m.id]
                    if (cached != null && nowMs - cached.first < 10 * 60_000L) LiveSport(m, cached.second) else LiveSport(m, emptyList(), searching = true)
                }
                liveSport = sortSport(start)
                for (m in matches) {
                    val cached = sportHits[m.id]
                    val hits = if (cached != null && nowMs - cached.first < 10 * 60_000L) cached.second else {
                        val found = try {
                            // Home: channel names, plus the guides of just a handful of channels.
                            app.embertv.data.MatchFinder.find(r, m, nowSeconds(), guideBudget = 10) { _, _, _ -> }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            emptyList()
                        }.filter { it.score >= 8 }.take(30)
                        sportHits[m.id] = nowMs to found
                        found
                    }
                    out += LiveSport(m, hits)
                    // Show what's ready so far rather than waiting for every search.
                    liveSport = sortSport(out + start.filter { s -> out.none { it.match.id == s.match.id } })
                }
                liveSport = sortSport(out)
                kotlinx.coroutines.delay(60_000)
            }
        }
    }

    // Your leagues first, then what's live, then soonest; the order doesn't jump about as channels are found.
    private fun sortSport(list: List<LiveSport>): List<LiveSport> =
        list.sortedWith(
            compareBy(
                { if (it.match.league.code in sportLeagues) 0 else 1 },
                { if (it.match.state == MatchState.LIVE) 0 else 1 },
                { it.match.kickoff },
            )
        )

    /** A match whose score sits in the corner of the screen. */
    var pinnedMatch by mutableStateOf<Match?>(null)
        private set
    /** When the pinned score last changed (ms), to flash it. */
    var pinnedChangedAt by mutableStateOf(0L)
        private set
    private var pinJob: kotlinx.coroutines.Job? = null

    fun pinMatch(m: Match) {
        pinJob?.cancel()
        pinnedMatch = m
        pinnedChangedAt = 0L
        notify("${m.home.shortName} v ${m.away.shortName} pinned to the corner")
        pinJob = viewModelScope.launch {
            var finishedAt = 0L
            while (true) {
                kotlinx.coroutines.delay(30_000)
                val fresh = try {
                    ScoresClient.matches(m.league).firstOrNull { it.id == m.id }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                } ?: continue
                val before = pinnedMatch ?: break
                if (fresh.home.score != before.home.score || fresh.away.score != before.away.score) {
                    pinnedChangedAt = System.currentTimeMillis()
                }
                pinnedMatch = fresh
                if (fresh.state == MatchState.FINISHED) {
                    if (finishedAt == 0L) finishedAt = System.currentTimeMillis()
                    // Leave the final score up for a few minutes.
                    if (System.currentTimeMillis() - finishedAt > 4 * 60_000L) break
                }
            }
            pinnedMatch = null
        }
    }

    fun unpinMatch() {
        pinJob?.cancel()
        pinJob = null
        pinnedMatch = null
    }

    // ---- Followed teams ----

    fun isFollowing(team: Team): Boolean = followedTeams.any { it.id == team.id }

    fun toggleFollow(team: Team) {
        val i = followedTeams.indexOfFirst { it.id == team.id }
        if (i >= 0) followedTeams.removeAt(i) else followedTeams.add(team)
        prefs.followedTeams = followedTeams.toList()
        startTeamWatcher()
    }

    fun dismissTeamAlert(alert: TeamAlert) {
        if (teamAlert == alert) teamAlert = null
    }

    /**
     * While the app is open, keeps an eye on the followed teams: their fixtures for the next three
     * weeks (for Home), and today's matches every 45 seconds while one is on, announcing kick-offs,
     * goals and full time.
     */
    private fun startTeamWatcher() {
        teamWatcher?.cancel()
        teamMatches = emptyList()
        if (followedTeams.isEmpty()) return
        teamWatcher = viewModelScope.launch {
            val seen = HashMap<String, Match>()
            var fixtures = emptyList<Match>()
            var fixturesAt = 0L
            var recentResults = emptyList<Match>()
            var recentAt = 0L
            while (true) {
                val ids = followedTeams.map { it.id }.toSet()
                fun ours(m: Match) = m.home.id in ids || m.away.id in ids
                val leagues = followedTeams.flatMap { t ->
                    listOfNotNull(app.embertv.data.LEAGUES.firstOrNull { it.code == t.league }) + cupsFor(t.league)
                }.distinctBy { it.code }
                val nowMs = System.currentTimeMillis()
                if (nowMs - fixturesAt > 30 * 60_000L || fixtures.isEmpty() && nowMs - fixturesAt > 5 * 60_000L) {
                    fixtures = try {
                        // Each club's own fixture list first (next games and recent results), then the
                        // competitions' lists to catch anything missing.
                        val own = ScoresClient.schedules(followedTeams.toList())
                        (own + ScoresClient.upcoming(leagues, 45)).filter { ours(it) }.distinctBy { it.id }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fixtures
                    }
                    fixturesAt = nowMs
                }
                // Today's scoreboards, only for competitions where one of ours plays today
                // (all of their competitions if the fixture list couldn't be fetched).
                val todayLeagues = if (fixtures.isEmpty()) leagues else fixtures
                    .filter { it.state == MatchState.LIVE || startOfDayMs(it.kickoff) == startOfDayMs(nowMs) }
                    .map { it.league }
                    .distinctBy { it.code }
                val today = if (todayLeagues.isEmpty()) emptyList() else try {
                    ScoresClient.today(todayLeagues).filter { ours(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
                for (m in today) {
                    val before = seen[m.id]
                    if (before != null) announce(before, m, ids)
                    seen[m.id] = m
                }
                // Yesterday's result stays until a day and a half after kick-off, so there's always
                // something to see between games; the next fixture is always there (45 days ahead).
                val recent = if (nowMs - recentAt > 30 * 60_000L) {
                    recentAt = nowMs
                    try {
                        ScoresClient.recent(leagues, 2).filter { ours(it) && it.state == MatchState.FINISHED }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        recentResults
                    }.also { recentResults = it }
                } else recentResults
                val all = (today + recent + fixtures).distinctBy { it.id }
                val merged = all
                    .filter { it.state != MatchState.FINISHED || nowMs - it.kickoff < 36 * 3600_000L }
                    .sortedWith(
                        compareBy<Match>(
                            { when (it.state) { MatchState.LIVE -> 0; MatchState.FINISHED -> 1; MatchState.UPCOMING -> 2 } },
                            { if (it.state == MatchState.FINISHED) -it.kickoff else it.kickoff },
                        )
                    )
                teamMatches = merged
                val busy = today.any {
                    it.state == MatchState.LIVE || (it.state == MatchState.UPCOMING && it.kickoff - nowMs < 20 * 60_000L)
                }
                kotlinx.coroutines.delay(if (busy) 45_000L else 5 * 60_000L)
            }
        }
    }

    private fun startOfDayMs(ms: Long): Long = startOfDay(ms / 1000)

    private fun announce(before: Match, now: Match, ids: Set<String>) {
        val hs = now.home.score.toIntOrNull() ?: 0
        val as_ = now.away.score.toIntOrNull() ?: 0
        val hb = before.home.score.toIntOrNull() ?: 0
        val ab = before.away.score.toIntOrNull() ?: 0
        val alert = when {
            before.state == MatchState.UPCOMING && now.state == MatchState.LIVE -> TeamAlert(TeamAlert.Kind.KICK_OFF, now, null)
            hs > hb -> TeamAlert(TeamAlert.Kind.GOAL, now, if (now.home.id in ids) true else if (now.away.id in ids) false else null)
            as_ > ab -> TeamAlert(TeamAlert.Kind.GOAL, now, if (now.away.id in ids) true else if (now.home.id in ids) false else null)
            before.state == MatchState.LIVE && now.state == MatchState.FINISHED -> TeamAlert(TeamAlert.Kind.FULL_TIME, now, null)
            else -> null
        }
        if (alert != null) teamAlert = alert
    }

    /** Plays one of the channels "Where's it on?" found, with the others a channel-change away. */
    fun playFound(hits: List<MatchHit>, index: Int) {
        findingMatch = null
        val channels = hits.map { it.channel }
        if (index !in channels.indices) return
        val top = stack.last()
        if (top is Screen.PlayLive || top is Screen.PlayVod) pop()
        push(Screen.PlayLive(channels, index))
    }

    // ---- Reminders ----

    fun hasReminder(streamId: Int, start: Long): Boolean = reminders.any { it.streamId == streamId && it.start == start }

    fun toggleReminder(channel: Channel, p: Programme) {
        val existing = reminders.indexOfFirst { it.streamId == channel.streamId && it.start == p.start }
        if (existing >= 0) {
            reminders.removeAt(existing)
            notify("Reminder removed")
        } else {
            reminders.add(
                Reminder(channel.streamId, channel.name, channel.icon, channel.categoryId, channel.num, p.title, p.start, p.end)
            )
            reminders.sortBy { it.start }
            notify("We'll remind you at ${formatClock(p.start)}" + if (alertsWhenClosed()) "" else " while Streammania is open")
            askForAlertsOnce()
        }
        prefs.reminders = reminders.toList()
    }

    fun removeReminder(r: Reminder) {
        if (reminders.removeAll { it.key == r.key }) notify("Reminder removed")
        prefs.reminders = reminders.toList()
    }

    /** Called every few seconds: pops up the next reminder whose programme is about to start. */
    fun checkReminders(now: Long) {
        // Only while someone can see them; otherwise a notification does it (see Alerts), and any
        // still waiting pop up on coming back.
        if (repo == null || pickingProfile || !appVisible || inPip) return
        checkKickoffs(now)
        if (dueReminder != null) return
        val expired = reminders.filter { it.end <= now }
        val due = reminders.firstOrNull { it.start - 60 <= now && it.end > now }
        if (expired.isEmpty() && due == null) return
        reminders.removeAll(expired.toSet())
        if (due != null) {
            reminders.remove(due)
            dueReminder = due
        }
        prefs.reminders = reminders.toList()
    }

    fun dismissReminder() {
        dueReminder = null
    }

    /** Five minutes before one of your teams kicks off, asks whether to watch. */
    private fun checkKickoffs(now: Long) {
        if ((!kickoffReminders && matchReminders.isEmpty()) || dueKickoff != null || dueReminder != null || findingMatch != null) return
        val nowMs = now * 1000
        // Your teams (if turned on), and any game you asked to be reminded about.
        val asked = if (matchReminders.isEmpty()) emptyList() else {
            val pool = remindedMatches.values + teamMatches + leagueFixtures + liveSport.map { it.match }
            pool.filter { it.id in matchReminders }.distinctBy { it.id }
        }
        val candidates = (if (kickoffReminders) teamMatches else emptyList()) + asked
        val m = candidates.firstOrNull {
            it.state == MatchState.UPCOMING && it.kickoff - nowMs in -2 * 60_000L..5 * 60_000L && it.id !in kickoffsShown
        } ?: return
        kickoffsShown.add(m.id)
        // Already on a channel showing it: no need to ask.
        val live = stack.last() as? Screen.PlayLive
        val onNow = live?.channels?.getOrNull(live.index)?.streamId
        if (onNow != null && liveSport.firstOrNull { it.match.id == m.id }?.hits?.any { it.channel.streamId == onNow } == true) return
        userActivity(wake = true)
        dueKickoff = m
    }

    // ---- Reminders while the app is closed ----

    /** The device-wide switch in Settings. */
    var closedAlerts by mutableStateOf(prefs.closedAlerts)
        private set

    /** Set to have the screen ask Android to let us show notifications. */
    var askForAlerts by mutableStateOf(false)

    /** A reminder's notification that was picked, until it's been opened. */
    var pendingAlert by mutableStateOf<Alert?>(null)
    private var openingAlert = false

    /** Whether reminders will show with the app closed: switched on, and allowed by the device. */
    fun alertsWhenClosed(): Boolean = closedAlerts && Alerts.allowed(getApplication())

    fun toggleClosedAlerts() {
        // On but blocked by the device: ask again rather than switching off.
        if (closedAlerts && !Alerts.allowed(getApplication())) {
            askForAlerts = true
            return
        }
        closedAlerts = !closedAlerts
        prefs.closedAlerts = closedAlerts
        if (closedAlerts && !Alerts.allowed(getApplication())) askForAlerts = true
    }

    private fun askForAlertsOnce() {
        if (!closedAlerts || prefs.askedForAlerts || Alerts.allowed(getApplication())) return
        prefs.askedForAlerts = true
        askForAlerts = true
    }

    /** What this profile should be alerted about, or null while that isn't known yet. */
    private fun wantedAlerts(): Pair<String, List<Alert>>? {
        val p = profile ?: return null
        if (repo == null || pickingProfile) return null
        if (!closedAlerts) return p.id to emptyList()
        val programmes = reminders.map { r ->
            Alert(
                p.id, r.key, r.title, "Starts at ${formatClock(r.start)} on ${channelParts(r.channelName).first}",
                // A little before the app's own pop-up, to leave time for it to open.
                at = r.start - 120, until = r.end,
                streamId = r.streamId, categoryId = r.categoryId, num = r.num, channelName = r.channelName, channelIcon = r.channelIcon,
            )
        }
        val nowMs = System.currentTimeMillis()
        val games = ((if (kickoffReminders) teamMatches else emptyList()) + remindedGames())
            .filter { it.state == MatchState.UPCOMING && it.kickoff > nowMs }
            .distinctBy { it.id }
            .map { m ->
                val at = m.kickoff / 1000
                Alert(
                    p.id, "match:${m.id}", "${m.home.shortName} v ${m.away.shortName}", "Kick-off at ${formatClock(at)}  ·  ${m.league.name}",
                    at = at - 300, until = at + 90 * 60,
                    matchId = m.id, homeId = m.home.id, awayId = m.away.id,
                )
            }
        return p.id to (programmes + games)
    }

    /** Keeps the device's list of alerts to come matching the reminders, fixtures and settings here. */
    private fun keepAlertsInStep() {
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow {
                Triple(wantedAlerts(), if (kickoffReminders) followedTeams.map { it.id }.toSet() else emptySet(), matchReminders)
            }.collect { (wanted, teams, games) ->
                val (id, list) = wanted ?: return@collect
                val on = closedAlerts
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        Alerts.sync(getApplication(), id, list) { a -> on && (a.matchId in games || a.homeId in teams || a.awayId in teams) }
                    }
                }
            }
        }
    }

    /** Opened from a reminder's notification: once signed in and past the profile picker, go to it. */
    fun openPendingAlert() {
        val a = pendingAlert ?: return
        val p = profile ?: return
        if (repo == null || pickingProfile) return
        openingAlert = true
        pendingAlert = null
        // Someone else's reminder, or it's past bedtime: just the app.
        if (a.profile != p.id || bedtimeLock != null) return
        userActivity(wake = true)
        if (a.matchId.isEmpty()) {
            val r = Reminder(a.streamId, a.channelName, a.channelIcon, a.categoryId, a.num, a.title, a.at + 120, a.until)
            reminders.removeAll { it.key == r.key }
            prefs.reminders = reminders.toList()
            watchReminder(r)
            return
        }
        kickoffsShown.add(a.matchId)
        viewModelScope.launch {
            // The fixtures take a moment to load.
            repeat(40) {
                val m = (remindedMatches.values + teamMatches + leagueFixtures + liveSport.map { it.match }).firstOrNull { it.id == a.matchId }
                if (m != null) {
                    watchKickoff(m)
                    return@launch
                }
                kotlinx.coroutines.delay(500)
            }
        }
    }

    /** Switches to the reminder's channel, within its category so up/down still change channel. */
    fun watchReminder(rem: Reminder) {
        dueReminder = null
        val r = repo ?: return
        viewModelScope.launch {
            val list = try {
                r.channels(rem.categoryId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            val top = stack.last()
            if (top is Screen.PlayLive || top is Screen.PlayVod) pop()
            val i = list.indexOfFirst { it.streamId == rem.streamId }
            if (i >= 0) push(Screen.PlayLive(list, i)) else push(Screen.PlayLive(listOf(rem.toChannel()), 0))
        }
    }

    // ---- Continue Watching ----

    private fun updateHistory(item: VodItem, positionMs: Long, durationMs: Long) {
        if (item.contentId == 0) return
        val finished = durationMs > 0 && positionMs.toDouble() > durationMs.toDouble() * 0.95
        val isEpisode = item.seriesId != null
        if (finished) {
            markFinished(item)
            return
        }
        if (positionMs < 60_000L) return
        val entry = HistoryEntry(
            key = item.key,
            type = if (isEpisode) ContentType.SERIES else ContentType.MOVIE,
            id = item.contentId,
            seriesId = item.seriesId ?: 0,
            title = item.title,
            subtitle = item.subtitle,
            image = item.image,
            seriesCover = item.seriesCover,
            ext = item.ext,
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAt = System.currentTimeMillis(),
        )
        // One entry per movie, and one per series (the latest episode).
        history.removeAll { it.key == entry.key || (isEpisode && it.seriesId == entry.seriesId && it.type == ContentType.SERIES) }
        history.add(0, entry)
        while (history.size > 30) history.removeAt(history.lastIndex)
        prefs.history = history.toList()
    }

    fun removeHistory(key: String, notifyUser: Boolean = true) {
        if (history.removeAll { it.key == key }) {
            prefs.history = history.toList()
            if (notifyUser) notify("Removed from Continue Watching")
        }
    }

    /** Carries on from where you stopped. Episodes reload the season so the next one plays after. */
    fun resume(entry: HistoryEntry) {
        val r = repo ?: return
        if (entry.type == ContentType.MOVIE) {
            // Carry on in the same version that was being watched.
            playMovieVersion(Movie(entry.id, entry.title, entry.seriesCover, "", "", entry.ext.ifBlank { "mp4" }, 0L), prefs.position(entry.key))
            return
        }
        val series = Series(entry.seriesId, entry.title, entry.seriesCover, "", "", "", "", "")
        viewModelScope.launch {
            try {
                val info = r.seriesInfo(entry.seriesId)
                val season = info.episodes.values.firstOrNull { eps -> eps.any { it.id == entry.id } }
                if (season != null) {
                    playEpisodesIn(series, season, season.indexOfFirst { it.id == entry.id }, fromStart = false, fallbackKey = null)
                    return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Fall through and play just this episode.
            }
            val item = VodItem(
                key = entry.key,
                title = entry.title,
                subtitle = entry.subtitle,
                url = r.client.episodeUrl(entry.id, entry.ext.ifBlank { "mp4" }),
                seriesId = entry.seriesId,
                episodeId = entry.id,
                contentId = entry.id,
                image = entry.image,
                seriesCover = entry.seriesCover,
                ext = entry.ext,
            )
            push(Screen.PlayVod(listOf(item), 0, prefs.position(entry.key)))
        }
    }

    // Runs last, so everything above is set up before the saved profile and sign-in are restored.
    init {
        DetailCache.init(getApplication<android.app.Application>().cacheDir)
        profiles.addAll(prefs.profiles)
        if (profiles.isEmpty()) {
            profiles.add(Profile(MAIN_PROFILE, "Me", 0))
            prefs.profiles = profiles.toList()
        }
        val last = prefs.lastProfile
        val start = profiles.firstOrNull { it.id == last } ?: profiles.first()
        activate(start)
        pickingProfile = profiles.size > 1 || start.locked
        val saved = prefs.account
        if (saved != null) startSession(saved, null)
        keepAlertsInStep()
        // Kids profiles' bedtime and daily limit, checked every minute.
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(60_000L)
                tickKidsClock()
            }
        }
        // Continue Watching with linked TVs (and the TV for a phone), every few minutes while on screen.
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(3 * 60_000L)
                if (appVisible) syncProgressWithTvs(force = true)
                if (appVisible) maybeCheckForUpdates()
            }
        }
        // Check for new films and series now and then while the app is on screen.
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(15 * 60_000L)
                if (appVisible) updateFilmsAndSeriesIfDue()
            }
        }
    }
}

/** Names for the picture zoom modes, in order. */
val PICTURE_MODES = listOf("Fit", "Zoom", "Stretch")

/** How often films and series are checked for new additions. */
private const val VOD_UPDATE_EVERY_MS = 3 * 60 * 60_000L

/** Home's rows that can be moved or turned off, with their names, in their usual order. */
val HOME_ROWS = listOf(
    "sport" to "Sport (live games and your teams)",
    "continue" to "Continue Watching",
    "coming-up" to "Coming Up on Your Channels",
    "reminders" to "Your Reminders",
    "new-episodes" to "New Episodes",
    "recently-added" to "Trending Now",
    "because" to "Because You Watched",
    "recent-channels" to "Recently Watched channels",
    "fav-channels" to "Your Channels",
    "mylist-movies" to "My Movies",
    "mylist-series" to "My Series",
    "live" to "Live channels",
    "movies" to "Movie categories",
    "series" to "Series categories",
)

/** Home's old single My List row becomes its two rows, My Movies and My Series, in the same place. */
private fun splitMyList(ids: List<String>): List<String> =
    ids.flatMap { if (it == "mylist") listOf("mylist-movies", "mylist-series") else listOf(it) }

/** The longest Play waits to find a film's other qualities before playing anyway. */
private const val VERSION_CHECK_MS = 4_000L

/** Ways to sort the Movies and Series grids, with their names. */
val SORTS = listOf("provider" to "Provider order", "newest" to "Newest", "az" to "A–Z", "rating" to "Rating", "year" to "Year")

fun sortName(id: String): String = SORTS.firstOrNull { it.first == id }?.second ?: "Provider order"

private fun yearOf(name: String): Int = Versions.year(name)?.filter { it.isDigit() }?.toIntOrNull() ?: 0

fun sortMovies(list: List<Movie>, mode: String): List<Movie> = when (mode) {
    "newest" -> list.sortedByDescending { it.added }
    "az" -> list.sortedBy { Versions.cleanTitle(it.name).lowercase() }
    "rating" -> list.sortedByDescending { it.rating.toFloatOrNull() ?: 0f }
    "year" -> list.sortedByDescending { yearOf(it.name) }
    else -> list
}

/** When the show last had an episode added, in any of its qualities. */
fun Series.latest(): Long = maxOf(updated, versions.maxOfOrNull { it.updated } ?: 0L)

/** The Series grids' name for a sort order: there, newest means the latest episodes. */
fun seriesSortName(id: String): String = if (id == "newest") "New episodes" else sortName(id)

fun sortSeries(list: List<Series>, mode: String): List<Series> = when (mode) {
    "newest" -> list.sortedByDescending { it.latest() }
    "az" -> list.sortedBy { Versions.cleanTitle(it.name).lowercase() }
    "rating" -> list.sortedByDescending { it.rating.toFloatOrNull() ?: 0f }
    "year" -> list.sortedByDescending { it.year.filter { c -> c.isDigit() }.take(4).toIntOrNull() ?: yearOf(it.name) }
    else -> list
}
