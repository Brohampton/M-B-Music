package com.billy.drivesync

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Remembers the last queue and position, so play resumes after the app (or phone) restarts. */
object QueueStore {
    data class Saved(val items: List<MediaItem>, val index: Int, val positionMs: Long)

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "queue.json")

    fun save(ctx: Context, items: List<MediaItem>, index: Int, positionMs: Long) {
        runCatching {
            val arr = JSONArray()
            for (item in items) {
                val md = item.mediaMetadata
                arr.put(JSONObject().apply {
                    put("id", item.mediaId)
                    put("t", md.title?.toString() ?: "")
                    put("a", md.artist?.toString() ?: "")
                    put("al", md.albumTitle?.toString() ?: "")
                })
            }
            val root = JSONObject().put("index", index).put("pos", positionMs).put("items", arr)
            val f = file(ctx)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(f)) f.writeText(root.toString())
        }
    }

    fun load(ctx: Context): Saved? = runCatching {
        val f = file(ctx)
        if (!f.exists()) return null
        val root = JSONObject(f.readText())
        val arr = root.getJSONArray("items")
        val items = ArrayList<MediaItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.getString("id")
            items += MediaItem.Builder()
                .setMediaId(id)
                .setUri(Uri.parse(id))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(o.optString("t"))
                        .setArtist(o.optString("a"))
                        .setAlbumTitle(o.optString("al"))
                        .build(),
                )
                .build()
        }
        if (items.isEmpty()) return null
        Saved(items, root.optInt("index").coerceIn(0, items.size - 1), root.optLong("pos"))
    }.getOrNull()
}
