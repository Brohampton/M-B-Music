package com.billy.drivesync

import android.content.Context
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * A playlist you made. Songs are stored by their file address (MediaStore URI), in your order.
 * Each playlist remembers its own shuffle and repeat settings.
 */
data class Playlist(
    val id: String,
    val name: String,
    val songIds: List<String>,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    /** Shared with friends in the Drive music folder. */
    val shared: Boolean = false,
    /** "email|playlistId" when this is a friend's playlist that stays in sync automatically (read-only). */
    val linkedFrom: String? = null,
    /** "email|playlistId" when this was copied once from a friend (yours to edit). */
    val copiedFrom: String? = null,
    /** The friend's name, for "from Alex" labels. */
    val ownerName: String? = null,
) {
    val isLinked: Boolean get() = linkedFrom != null
}

/** A label you create (e.g. "Rock") and put on any songs. */
data class Tag(val id: String, val name: String)

object PlaylistStore {
    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "playlists.json")

    fun load(ctx: Context): List<Playlist> = runCatching {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val ids = o.getJSONArray("songs")
            Playlist(
                o.getString("id"), o.getString("name"), (0 until ids.length()).map { ids.getString(it) },
                o.optBoolean("shuffle", false), o.optInt("repeat", Player.REPEAT_MODE_OFF),
                o.optBoolean("shared", false),
                o.optString("linkedFrom").ifEmpty { null },
                o.optString("copiedFrom").ifEmpty { null },
                o.optString("ownerName").ifEmpty { null },
            )
        }
    }.getOrDefault(emptyList())

    fun save(ctx: Context, playlists: List<Playlist>) {
        val arr = JSONArray()
        for (p in playlists) {
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("songs", JSONArray(p.songIds))
                put("shuffle", p.shuffle)
                put("repeat", p.repeat)
                put("shared", p.shared)
                p.linkedFrom?.let { put("linkedFrom", it) }
                p.copiedFrom?.let { put("copiedFrom", it) }
                p.ownerName?.let { put("ownerName", it) }
            })
        }
        writeAtomic(file(ctx), arr.toString())
    }

    fun newId(): String = UUID.randomUUID().toString()
}

object TagStore {
    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "tags.json")

    fun load(ctx: Context): Pair<List<Tag>, Map<String, Set<String>>> = runCatching {
        val f = file(ctx)
        if (!f.exists()) return emptyList<Tag>() to emptyMap()
        val root = JSONObject(f.readText())
        val tagsArr = root.getJSONArray("tags")
        val tags = (0 until tagsArr.length()).map { val o = tagsArr.getJSONObject(it); Tag(o.getString("id"), o.getString("name")) }
        val songsObj = root.getJSONObject("songs")
        val map = HashMap<String, Set<String>>()
        for (k in songsObj.keys()) {
            val a = songsObj.getJSONArray(k)
            map[k] = (0 until a.length()).map { a.getString(it) }.toSet()
        }
        tags to map
    }.getOrDefault(emptyList<Tag>() to emptyMap())

    fun save(ctx: Context, tags: List<Tag>, songTags: Map<String, Set<String>>) {
        val root = JSONObject()
        root.put("tags", JSONArray().apply { tags.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) } })
        root.put("songs", JSONObject().apply { songTags.forEach { (k, v) -> if (v.isNotEmpty()) put(k, JSONArray(v.toList())) } })
        writeAtomic(file(ctx), root.toString())
    }
}

private fun writeAtomic(f: File, text: String) {
    runCatching {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) f.writeText(text)
    }
}

/** How a list of songs is ordered on screen. */
enum class SortMode(val label: String) {
    CUSTOM("Custom order"), TITLE("Title A–Z"), ARTIST("Artist"), ALBUM("Album"), GENRE("Genre"), LANGUAGE("Language"), RECENT("Recently added"),
}

fun sortSongs(list: List<Song>, mode: SortMode): List<Song> = when (mode) {
    SortMode.CUSTOM -> list
    SortMode.TITLE -> list.sortedBy { it.title.lowercase() }
    SortMode.ARTIST -> list.sortedWith(compareBy({ it.artist.lowercase() }, { it.album.lowercase() }, { it.title.lowercase() }))
    SortMode.ALBUM -> list.sortedWith(compareBy({ it.album.lowercase() }, { it.title.lowercase() }))
    SortMode.GENRE -> list.sortedWith(compareBy({ it.autoGenre == "Other" }, { it.autoGenre.lowercase() }, { it.artist.lowercase() }, { it.title.lowercase() }))
    SortMode.LANGUAGE -> list.sortedWith(compareBy({ it.language == "Other" }, { it.language }, { it.artist.lowercase() }, { it.title.lowercase() }))
    SortMode.RECENT -> list.sortedByDescending { it.dateAdded }
}
