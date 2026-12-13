package com.billy.drivesync

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Automatic sorting: which language a song is in, which genre it belongs to, and whether it's a love song.
 * The iPhone web app uses the exact same rules (docs/app.js), so both apps group songs the same way.
 */
object SmartSort {
    const val LOVE = "❤️ Love songs"

    /** Language from the title (and album/artist), based on the alphabet and special letters used. */
    fun language(title: String, artist: String, album: String): String {
        fun detect(t: String): String? {
            if (t.isBlank()) return null
            return when {
                Regex("[əƏ]").containsMatchIn(t) -> "Azerbaijani"
                Regex("[\\u0400-\\u04FF]").containsMatchIn(t) ->
                    if (Regex("[іїєґІЇЄҐ]").containsMatchIn(t)) "Ukrainian" else "Russian"
                Regex("[\\u0590-\\u05FF]").containsMatchIn(t) -> "Hebrew"
                Regex("[پچژگ]").containsMatchIn(t) -> "Persian"
                Regex("[\\u0600-\\u06FF]").containsMatchIn(t) -> "Arabic"
                Regex("[\\u0530-\\u058F]").containsMatchIn(t) -> "Armenian"
                Regex("[\\u10A0-\\u10FF]").containsMatchIn(t) -> "Georgian"
                Regex("[\\u0370-\\u03FF]").containsMatchIn(t) -> "Greek"
                Regex("[\\u0900-\\u097F]").containsMatchIn(t) -> "Hindi"
                Regex("[\\uAC00-\\uD7AF]").containsMatchIn(t) -> "Korean"
                Regex("[\\u3040-\\u30FF]").containsMatchIn(t) -> "Japanese"
                Regex("[\\u4E00-\\u9FFF]").containsMatchIn(t) -> "Chinese"
                Regex("[\\u0E00-\\u0E7F]").containsMatchIn(t) -> "Thai"
                Regex("[ğışĞİŞ]").containsMatchIn(t) -> "Turkish"
                Regex("[ñ¿¡]").containsMatchIn(t) ||
                    Regex("\\b(el|la|los|las|mi|tu|que|amor|corazón|quiero|noche|vida|con|para|por)\\b", RegexOption.IGNORE_CASE).findAll(t).count() >= 2 -> "Spanish"
                Regex("[ãõ]").containsMatchIn(t) -> "Portuguese"
                Regex("[œæàâçèêëîïôûù]", RegexOption.IGNORE_CASE).containsMatchIn(t) ||
                    Regex("\\b(je|tu|le|les|des|une|mon|ma|toi|moi|pas|c'est|j'ai)\\b", RegexOption.IGNORE_CASE).findAll(t).count() >= 2 -> "French"
                Regex("[äöüß]", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "German"
                Regex("[a-zA-Z]").containsMatchIn(t) -> "English"
                else -> null
            }
        }
        val byTitle = detect(title)
        val byArtist = detect(artist)
        // A Cyrillic (etc.) artist name with a Latin title is still usually that language's music
        return when {
            byTitle != null && byTitle != "English" -> byTitle
            byArtist != null && byArtist != "English" -> byArtist
            else -> byTitle ?: detect(album) ?: byArtist ?: "Other"
        }
    }

    /** Turns any genre name (from the file, or Apple's catalog) into one of a tidy set of groups. */
    fun normalizeGenre(raw: String?): String? {
        val g = raw?.trim()?.lowercase() ?: return null
        if (g.isEmpty() || g == "unknown genre" || g == "other" || g == "unknown" || g == "music") return null
        return when {
            Regex("rap|hip.?hop|trap|drill|grime").containsMatchIn(g) -> "Hip-Hop & Rap"
            Regex("r&b|rnb|r'n'b|soul|funk").containsMatchIn(g) -> "R&B & Soul"
            Regex("reggaeton|latin|salsa|bachata|urbano|cumbia").containsMatchIn(g) -> "Latin"
            Regex("reggae|dancehall|afro").containsMatchIn(g) -> "Reggae & Afrobeats"
            Regex("dance|electro|house|edm|techno|trance|dubstep").containsMatchIn(g) -> "Dance & Electronic"
            Regex("rock|metal|punk|alternative|indie|grunge").containsMatchIn(g) -> "Rock & Alternative"
            Regex("chanson|шансон").containsMatchIn(g) -> "Chanson"
            Regex("pop|k-pop|j-pop").containsMatchIn(g) -> "Pop"
            Regex("country").containsMatchIn(g) -> "Country"
            Regex("jazz|blues").containsMatchIn(g) -> "Jazz & Blues"
            Regex("classical|opera|orchestra").containsMatchIn(g) -> "Classical"
            Regex("gospel|christian|worship").containsMatchIn(g) -> "Gospel & Christian"
            Regex("soundtrack|score|anime").containsMatchIn(g) -> "Soundtracks"
            Regex("folk|world|traditional").containsMatchIn(g) -> "Folk & World"
            else -> raw.trim().replaceFirstChar { it.uppercase() }
        }
    }

    private val LOVE_WORDS = Regex(
        "\\b(love|lovin|lover|loving|in love|heart|baby|darling|kiss|romance|valentine|forever|my girl|sweetheart|" +
            "amor|te amo|te quiero|corazón|mi vida|je t'aime|amour|mon cœur|ti amo|sevgi|sevgilim|sevirəm|eşq|sevgilim)\\b|" +
            "любов|люблю|любим|сердц|поцелу|нежн|милая|милый|родная|кохаю",
        RegexOption.IGNORE_CASE,
    )

    fun isLoveSong(title: String): Boolean = LOVE_WORDS.containsMatchIn(title)

    // ---------------------------------------------------------------- Genres from Apple's catalog (by artist)

    private val RAP_HINTS = Regex("\\b(lil|young|yung|mc|21|nba|kodak|gunna|lil'|\\$)\\b", RegexOption.IGNORE_CASE)

    private fun cacheFile(ctx: Context) = File(ctx.applicationContext.filesDir, "artist_genres.json")
    @Volatile private var cache: MutableMap<String, String>? = null

    fun cached(ctx: Context): MutableMap<String, String> {
        cache?.let { return it }
        val m = HashMap<String, String>()
        runCatching {
            val f = cacheFile(ctx)
            if (f.exists()) { val o = JSONObject(f.readText()); for (k in o.keys()) m[k] = o.getString(k) }
        }
        cache = m
        return m
    }

    private fun saveCache(ctx: Context) {
        val m = cache ?: return
        runCatching { cacheFile(ctx).writeText(JSONObject(m as Map<*, *>).toString()) }
    }

    /** Best genre for a song: its own genre tag, else its artist's genre from Apple, else a rap hint, else "Other". */
    fun genreFor(ctx: Context, tagGenre: String, artists: List<String>): String {
        normalizeGenre(tagGenre)?.let { return it }
        val c = cached(ctx)
        for (a in artists) normalizeGenre(c[a.lowercase()])?.let { return it }
        if (artists.any { RAP_HINTS.containsMatchIn(it) }) return "Hip-Hop & Rap"
        return "Other"
    }

    /**
     * Looks up artists we don't know yet in Apple's free public music catalog (one every ~3 seconds,
     * which stays under its limit). Returns true if anything new was learned. Results are saved, so each
     * artist is only looked up once.
     */
    suspend fun learnArtistGenres(ctx: Context, artists: Collection<String>, max: Int = 60): Boolean = withContext(Dispatchers.IO) {
        val c = cached(ctx)
        val todo = artists.map { it.trim() }.filter { it.isNotEmpty() && it != "Unknown artist" && it.lowercase() !in c }
            .distinctBy { it.lowercase() }.take(max)
        var learned = false
        for (artist in todo) {
            val cyrillic = Regex("[\\u0400-\\u04FF]").containsMatchIn(artist)
            val genre = lookup(artist, if (cyrillic) "ru" else "us") ?: if (!cyrillic) null else lookup(artist, "us")
            if (genre == null && !networkOk) break // offline or rate-limited: try again another time
            c[artist.lowercase()] = genre ?: ""
            if (!genre.isNullOrEmpty()) learned = true
            saveCache(ctx)
            delay(3000)
        }
        learned
    }

    @Volatile private var networkOk = true

    private fun lookup(artist: String, country: String): String? = runCatching {
        val url = "https://itunes.apple.com/search?term=${URLEncoder.encode(artist, "UTF-8")}&entity=musicArtist&limit=3&country=$country"
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 10_000
        try {
            if (c.responseCode != 200) { networkOk = false; return null }
            networkOk = true
            val results = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONArray("results") ?: return ""
            val want = artist.lowercase()
            for (i in 0 until results.length()) {
                val r = results.getJSONObject(i)
                val name = r.optString("artistName").lowercase()
                if (name == want || name.startsWith(want) || want.startsWith(name)) return r.optString("primaryGenreName")
            }
            ""
        } finally { c.disconnect() }
    }.getOrElse { networkOk = false; null }
}
