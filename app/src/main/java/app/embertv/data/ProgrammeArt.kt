package app.embertv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import kotlin.math.abs

/** A film or show TMDB found for a title. [votes] is how many people have rated it: how well known it is. */
data class ArtMatch(val kind: String, val names: List<String>, val year: Int, val votes: Int, val english: Boolean, val backdrop: String)

/**
 * A wide picture for a programme in the guide, from TMDB, by its title. Careful rather than keen:
 * only a title that matches exactly counts, and when two could be meant neither is used, because the
 * wrong picture is worse than the channel's logo. What's found (or not) is kept on the device.
 */
object ProgrammeArt {
    private const val FOUND_MS = 45L * 24 * 3_600_000
    private const val MISSED_MS = 7L * 24 * 3_600_000
    private const val MAX = 1_500

    /** One answer: a picture's address, or "" for none, and when it was found. */
    private class Saved(val url: String, val at: Long)

    private val known = LinkedHashMap<String, Saved>()
    private var file: File? = null
    private var loaded = false
    // A few at a time: a page of channels asks for a dozen at once.
    private val gate = Semaphore(3)

    fun init(cacheDir: File) {
        file = File(cacheDir, "programme-art.json")
    }

    fun clear() {
        synchronized(known) {
            known.clear()
            runCatching { file?.delete() }
        }
    }

    /** What's already known, straight away: null when it hasn't been looked up yet. */
    fun ready(p: Programme): String? {
        val key = keyOf(p) ?: return ""
        return synchronized(known) { known[key] }?.takeIf { fresh(it) }?.url
    }

    /** The picture for [p], or "" when there isn't one to be sure of. */
    suspend fun find(tmdb: Tmdb, p: Programme): String {
        val key = keyOf(p) ?: return ""
        load()
        return gate.withPermit {
            // Another channel showing the same thing may have just asked.
            synchronized(known) { known[key] }?.takeIf { fresh(it) }?.let { return@withPermit it.url }
            // Couldn't ask (no internet): nothing's remembered, so it's asked again next time.
            val url = search(tmdb, p) ?: return@withPermit ""
            synchronized(known) {
                known.remove(key)
                known[key] = Saved(url, System.currentTimeMillis())
                while (known.size > MAX) known.remove(known.keys.first())
            }
            save()
            url
        }
    }

    private suspend fun search(tmdb: Tmdb, p: Programme): String? {
        val title = clean(p.title)
        val long = isLong(p)
        val year = yearOf(p)
        val shows = tmdb.titles("tv", title) ?: return null
        val films = if (long) tmdb.titles("movie", title) ?: return null else emptyList()
        pick(title, films + shows, year)?.let { return it.backdrop }
        // "Gavin & Stacey: The Finale" is an episode of the part before the colon.
        val show = title.substringBefore(": ", "").trim()
        if (show.split(' ').size < 2) return ""
        val whole = tmdb.titles("tv", show) ?: return null
        return pick(show, whole, null)?.backdrop.orEmpty()
    }

    /** The one [title] must mean, or null when that isn't clear. */
    internal fun pick(title: String, found: List<ArtMatch>, year: Int?): ArtMatch? {
        val want = plain(title)
        val same = found
            .filter { m -> m.names.any { plain(it) == want } && (m.english || m.votes >= 50) }
            .sortedByDescending { it.votes }
        // The guide gives a film's year: that settles it.
        if (year != null) same.firstOrNull { it.kind == "movie" && abs(it.year - year) <= 1 }?.let { return it.takeIf { m -> m.backdrop.isNotEmpty() } }
        val best = same.firstOrNull() ?: return null
        // A one-word title fits all sorts of things, so it has to be something people know.
        if (' ' !in want && best.votes < 10) return null
        // Two that could be meant: only when one is far better known.
        val next = same.getOrNull(1)
        if (next != null && best.votes <= next.votes * 3) return null
        return best.takeIf { it.backdrop.isNotEmpty() }
    }

    private fun isLong(p: Programme) = p.end - p.start >= 75 * 60

    private fun yearOf(p: Programme): Int? = (YEAR.find(p.title) ?: YEAR.find(p.description.take(200)))?.groupValues?.get(1)?.toIntOrNull()

    private fun keyOf(p: Programme): String? {
        val t = plain(clean(p.title))
        if (t.length < 3 || t in TOO_PLAIN) return null
        return (if (isLong(p)) "long|" else "") + t + (yearOf(p)?.takeIf { isLong(p) }?.let { "|$it" } ?: "")
    }

    private fun fresh(s: Saved): Boolean = System.currentTimeMillis() - s.at < (if (s.url.isEmpty()) MISSED_MS else FOUND_MS)

    /** The programme's own name, without what guides add to it: "New: ", "ᴺᴱᵂ", "S2 E4", "(2009)". */
    internal fun clean(raw: String): String {
        var t = raw.filterNot { it in '\u02B0'..'\u02FF' || it in '\u1D2C'..'\u1DBF' || it in '\u2070'..'\u209F' }
        t = YEAR.replace(t, " ")
        t = BEFORE.replace(t.trim(), "")
        t = BRACKETS.replace(t, " ")
        t = EPISODE.replace(t.trim(), "")
        return SPACES.replace(t, " ").trim(' ', '-', '–', ':', ',', '.')
    }

    /** For comparing: small letters and numbers only, "&" as "and", no "the" in front. */
    internal fun plain(s: String): String =
        OTHER.replace(MARKS.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "").replace("&", " and ").replace("'", "").replace("’", ""), " ")
            .trim().removePrefix("the ")

    private val YEAR = Regex("[(\\[]((?:19|20)\\d{2})[)\\]]")
    private val BEFORE = Regex("^(?:(?:new|live|film|movie|premiere|repeat)\\s*[:\\-–]\\s*)+", RegexOption.IGNORE_CASE)
    private val BRACKETS = Regex("[(\\[](?:new|live|repeat|r|hd|s|ad|sl|premiere)[)\\]]", RegexOption.IGNORE_CASE)
    private val EPISODE = Regex(
        "[\\s,:\\-–]*[(\\[]?\\b(?:s\\d{1,2}\\s*[,.:]?\\s*e(?:p)?\\.?\\s*\\d{1,3}|(?:series|season|episode)\\s+\\d+|ep\\.?\\s*\\d+)\\b.*$",
        RegexOption.IGNORE_CASE,
    )
    private val SPACES = Regex("\\s{2,}")
    private val MARKS = Regex("\\p{M}+")
    private val OTHER = Regex("[^\\p{L}\\p{N}]+")

    /** Titles that say what sort of thing it is, not which one. */
    private val TOO_PLAIN = setOf(
        "untitled", "no information", "no information available", "to be announced", "tba", "programmes", "programming", "off air", "closedown", "close",
        "news", "weather", "news and weather", "breaking news", "sport", "sports", "sports news", "live", "live football", "live cricket", "live sport",
        "football", "cricket", "darts", "golf", "tennis", "rugby", "boxing", "racing", "basketball", "snooker", "test cricket", "film", "movie", "music",
        "teleshopping", "shopping", "paid programming", "highlights", "breakfast",
    )

    // ---- Kept on the device ----

    private suspend fun load() {
        if (loaded) return
        withContext(Dispatchers.IO) {
            synchronized(known) {
                if (loaded) return@synchronized
                loaded = true
                runCatching {
                    val f = file?.takeIf { it.exists() } ?: return@runCatching
                    val o = JSONObject(f.readText())
                    for (k in o.keys()) {
                        val v = o.getString(k)
                        known.putIfAbsent(k, Saved(v.substringAfter('|'), v.substringBefore('|').toLong()))
                    }
                }
            }
        }
    }

    private suspend fun save() = withContext(Dispatchers.IO) {
        synchronized(known) {
            runCatching {
                val o = JSONObject()
                for ((k, v) in known) o.put(k, "${v.at}|${v.url}")
                file?.writeText(o.toString())
            }
        }
        Unit
    }
}
