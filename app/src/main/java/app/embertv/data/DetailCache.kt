package app.embertv.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Film and series details, and their extras from The Movie Database, saved on the device so their
 * pages fill in at once the next time. Text only (the pictures are saved by the image loader), a few
 * kilobytes each: kept to about 20 MB, the ones opened least recently going first, anything over a
 * month old dropped, and all of it cleared on signing out or refreshing everything. It lives in the
 * app's own storage and nothing in it leaves the device; no passwords are kept here.
 */
object DetailCache {
    private const val VERSION = 1
    private const val MAX_BYTES = 20L * 1024 * 1024
    private const val MAX_AGE_MS = 30L * 24 * 3_600_000
    private val lock = Any()

    @Volatile
    private var root: File? = null
    private var writes = 0

    fun init(cacheDir: File) {
        root = File(cacheDir, "details")
    }

    /** Everything, for every account (signing out, refreshing everything). */
    fun clear() {
        synchronized(lock) { runCatching { root?.deleteRecursively() } }
        ProgrammeArt.clear()
    }

    // ---- Films ----

    fun movieInfo(account: String, id: Int): MovieInfo? = read("$account/m$id")?.let { d ->
        MovieInfo(
            plot = d.optString("plot"),
            genre = d.optString("genre"),
            cast = d.optString("cast"),
            director = d.optString("director"),
            year = d.optString("year"),
            duration = d.optString("duration"),
            rating = d.optString("rating"),
            backdrop = d.optString("backdrop"),
            poster = d.optString("poster"),
            trailer = d.optString("trailer"),
            tmdbId = d.optInt("tmdbId"),
        )
    }

    fun saveMovieInfo(account: String, id: Int, m: MovieInfo) = write(
        "$account/m$id",
        JSONObject()
            .put("plot", m.plot).put("genre", m.genre).put("cast", m.cast).put("director", m.director)
            .put("year", m.year).put("duration", m.duration).put("rating", m.rating)
            .put("backdrop", m.backdrop).put("poster", m.poster).put("trailer", m.trailer).put("tmdbId", m.tmdbId),
    )

    // ---- Series ----

    fun seriesInfo(account: String, id: Int): SeriesInfo? = read("$account/s$id")?.let { d ->
        val seasons = d.optJSONArray("seasons") ?: JSONArray()
        val eps = d.optJSONObject("episodes") ?: JSONObject()
        val bySeason = LinkedHashMap<Int, List<Episode>>()
        for (i in 0 until seasons.length()) {
            val s = seasons.optInt(i)
            val list = eps.optJSONArray(s.toString()) ?: JSONArray()
            bySeason[s] = (0 until list.length()).mapNotNull { j ->
                val e = list.optJSONObject(j) ?: return@mapNotNull null
                Episode(
                    id = e.optInt("id"),
                    season = e.optInt("season", s),
                    number = e.optInt("number"),
                    title = e.optString("title"),
                    ext = e.optString("ext").ifEmpty { "mp4" },
                    plot = e.optString("plot"),
                    image = e.optString("image"),
                    duration = e.optString("duration"),
                )
            }
        }
        SeriesInfo(
            plot = d.optString("plot"),
            genre = d.optString("genre"),
            cast = d.optString("cast"),
            year = d.optString("year"),
            rating = d.optString("rating"),
            backdrop = d.optString("backdrop"),
            cover = d.optString("cover"),
            seasons = bySeason.keys.toList(),
            episodes = bySeason,
            trailer = d.optString("trailer"),
            tmdbId = d.optInt("tmdbId"),
        )
    }

    fun saveSeriesInfo(account: String, id: Int, s: SeriesInfo) {
        val seasons = JSONArray()
        val eps = JSONObject()
        for (season in s.seasons) {
            seasons.put(season)
            val list = JSONArray()
            for (e in s.episodes[season].orEmpty()) {
                list.put(
                    JSONObject()
                        .put("id", e.id).put("season", e.season).put("number", e.number).put("title", e.title)
                        .put("ext", e.ext).put("plot", e.plot).put("image", e.image).put("duration", e.duration)
                )
            }
            eps.put(season.toString(), list)
        }
        write(
            "$account/s$id",
            JSONObject()
                .put("plot", s.plot).put("genre", s.genre).put("cast", s.cast).put("year", s.year)
                .put("rating", s.rating).put("backdrop", s.backdrop).put("cover", s.cover)
                .put("seasons", seasons).put("episodes", eps).put("trailer", s.trailer).put("tmdbId", s.tmdbId),
        )
    }

    // ---- Extras from The Movie Database (the same for every account) ----

    fun extras(key: String): Extras? = read(extrasName(key))?.takeIf { it.optString("key") == key }?.let { d ->
        val cast = d.optJSONArray("cast") ?: JSONArray()
        val sugg = d.optJSONArray("suggestions") ?: JSONArray()
        Extras(
            cast = (0 until cast.length()).mapNotNull { i ->
                cast.optJSONObject(i)?.let { CastMember(it.optString("name"), it.optString("role"), it.optString("photo"), it.optInt("id")) }
            },
            trailer = d.optString("trailer"),
            suggestions = (0 until sugg.length()).mapNotNull { i ->
                sugg.optJSONObject(i)?.let { Suggestion(it.optString("title"), it.optString("year"), it.optString("poster")) }
            },
        )
    }

    fun saveExtras(key: String, x: Extras) {
        val cast = JSONArray()
        for (c in x.cast) cast.put(JSONObject().put("name", c.name).put("role", c.role).put("photo", c.photo).put("id", c.id))
        val sugg = JSONArray()
        for (s in x.suggestions) sugg.put(JSONObject().put("title", s.title).put("year", s.year).put("poster", s.poster))
        write(extrasName(key), JSONObject().put("key", key).put("cast", cast).put("trailer", x.trailer).put("suggestions", sugg))
    }

    private fun extrasName(key: String) = "tmdb/" + Integer.toHexString(key.hashCode()) + "-" + key.length

    // ---- Files ----

    private fun file(name: String): File? = root?.let { File(it, "$name.json") }

    private fun read(name: String): JSONObject? = runCatching {
        val f = file(name)?.takeIf { it.exists() } ?: return null
        val o = JSONObject(f.readText())
        if (o.optInt("v") != VERSION || System.currentTimeMillis() - o.optLong("saved") > MAX_AGE_MS) {
            f.delete()
            return null
        }
        // Opened again: kept longest when space runs short.
        f.setLastModified(System.currentTimeMillis())
        o.optJSONObject("d")
    }.getOrNull()

    private fun write(name: String, d: JSONObject) {
        runCatching {
            val f = file(name) ?: return
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("v", VERSION).put("saved", System.currentTimeMillis()).put("d", d).toString())
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }
        val trimNow = synchronized(lock) { (++writes % 25 == 1) }
        if (trimNow) trim()
    }

    /** Keeps it all under [MAX_BYTES], letting go of what was opened longest ago. */
    private fun trim() {
        synchronized(lock) {
            runCatching {
                val all = root?.walkTopDown()?.filter { it.isFile }?.toList() ?: return
                var total = all.sumOf { it.length() }
                if (total <= MAX_BYTES) return
                for (f in all.sortedBy { it.lastModified() }) {
                    if (total <= MAX_BYTES * 3 / 4) break
                    total -= f.length()
                    f.delete()
                }
            }
        }
    }
}
