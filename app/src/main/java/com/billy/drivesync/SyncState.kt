package com.billy.drivesync

import android.content.Context
import org.json.JSONObject
import java.io.File

/** What the app knows about one synced song, keyed by its Google Drive file ID. */
data class Entry(
    var uri: String,
    var md5: String?,
    var size: Long,
    var relPath: String,
    var name: String,
    /** You deleted it on the phone, so it won't be downloaded again. */
    var excluded: Boolean = false,
    /** It was removed from the Drive folder; waiting for you to decide. */
    var pendingRemoval: Boolean = false,
)

class SyncState private constructor(private val file: File, val entries: MutableMap<String, Entry>) {

    fun save() {
        val root = JSONObject()
        for ((id, e) in entries) {
            root.put(id, JSONObject().apply {
                put("uri", e.uri)
                put("md5", e.md5 ?: JSONObject.NULL)
                put("size", e.size)
                put("relPath", e.relPath)
                put("name", e.name)
                put("excluded", e.excluded)
                put("pendingRemoval", e.pendingRemoval)
            })
        }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(root.toString())
            tmp.delete()
        }
    }

    companion object {
        fun load(ctx: Context): SyncState {
            val f = File(ctx.applicationContext.filesDir, "sync_state.json")
            val map = LinkedHashMap<String, Entry>()
            if (f.exists()) {
                runCatching {
                    val o = JSONObject(f.readText())
                    for (id in o.keys()) {
                        val e = o.getJSONObject(id)
                        map[id] = Entry(
                            uri = e.getString("uri"),
                            md5 = if (e.isNull("md5")) null else e.getString("md5"),
                            size = e.optLong("size"),
                            relPath = e.optString("relPath"),
                            name = e.optString("name"),
                            excluded = e.optBoolean("excluded"),
                            pendingRemoval = e.optBoolean("pendingRemoval"),
                        )
                    }
                }
            }
            return SyncState(f, map)
        }
    }
}
