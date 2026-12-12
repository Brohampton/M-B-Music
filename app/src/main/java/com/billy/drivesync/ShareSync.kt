package com.billy.drivesync

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** A playlist a friend shared. Songs are Google Drive file IDs, so they work on iPhone and Samsung alike. */
data class SharedPlaylist(val id: String, val name: String, val driveIds: List<String>, val shuffle: Boolean, val repeat: Int)

/** Everything one friend shares (one file per person in the shared-playlists folder). */
data class FriendShare(val email: String, val name: String, val device: String, val updated: Long, val playlists: List<SharedPlaylist>)

/**
 * Playlist sharing through the Drive music folder.
 *
 * Inside the synced music folder there's a "Drive Music Playlists" folder. Each person's app writes one file there
 * ("playlists-<email>.json") with the playlists they share, and reads everyone else's.
 * The Samsung app and the iPhone web app use the same format.
 */
object ShareSync {
    const val FOLDER_NAME = "Drive Music Playlists"
    private const val PREFIX = "playlists-"

    private fun friendsFile(ctx: Context) = File(ctx.applicationContext.filesDir, "friends.json")

    fun loadFriends(ctx: Context): List<FriendShare> = runCatching {
        val f = friendsFile(ctx)
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).map { parseFriend(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun parseFriend(o: JSONObject): FriendShare {
        val pls = o.optJSONArray("playlists") ?: JSONArray()
        return FriendShare(
            email = o.optString("email"),
            name = o.optString("name").ifEmpty { o.optString("email") },
            device = o.optString("device"),
            updated = o.optLong("updated"),
            playlists = (0 until pls.length()).map { i ->
                val p = pls.getJSONObject(i)
                val songs = p.optJSONArray("songs") ?: JSONArray()
                SharedPlaylist(
                    p.getString("id"), p.optString("name", "Playlist"),
                    (0 until songs.length()).map { songs.getString(it) },
                    p.optBoolean("shuffle"), p.optInt("repeat"),
                )
            },
        )
    }

    private fun friendJson(f: FriendShare) = JSONObject().apply {
        put("email", f.email); put("name", f.name); put("device", f.device); put("updated", f.updated)
        put("playlists", JSONArray().apply {
            f.playlists.forEach { p ->
                put(JSONObject().put("id", p.id).put("name", p.name).put("songs", JSONArray(p.driveIds)).put("shuffle", p.shuffle).put("repeat", p.repeat))
            }
        })
    }

    /** Phone song address (library form) ↔ Drive file ID, from the sync records. */
    fun idMaps(ctx: Context): Pair<Map<String, String>, Map<String, String>> {
        val entries = SyncState.load(ctx).entries
        val uriToDrive = HashMap<String, String>()
        val driveToUri = HashMap<String, String>()
        for ((driveId, e) in entries) {
            val lib = MediaFiles.libraryUri(e.uri) ?: continue
            uriToDrive[lib] = driveId
            driveToUri[driveId] = lib
        }
        return uriToDrive to driveToUri
    }

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Finds (or, if allowed, creates) the shared-playlists folder inside the music folder. */
    private fun sharesFolder(token: String, musicFolderId: String, create: Boolean): String? {
        DriveApi.findChild(token, musicFolderId, FOLDER_NAME, folder = true)?.let { return it }
        if (!create || !DriveApi.canAddChildren(token, musicFolderId)) return null
        return DriveApi.create(token, musicFolderId, FOLDER_NAME, DriveItem.FOLDER_MIME)
    }

    /**
     * Uploads my shared playlists, downloads my friends', and updates auto-added playlists.
     * Runs at the end of every Drive sync, and when sharing settings change.
     */
    fun run(ctx: Context, token: String, musicFolderId: String) {
        val prefs = Prefs(ctx)
        val (email, name) = DriveApi.me(token)
        prefs.myEmail = email
        prefs.myName = name

        val folder = sharesFolder(token, musicFolderId, create = true)
        if (folder == null) {
            prefs.shareStatus = "Playlist sharing isn't set up for this folder yet. Ask the person who owns the music folder to open " +
                "Drive Music → Playlists → Sharing and invite you."
            return
        }

        // 1. My shared playlists → my file
        val (uriToDrive, driveToUri) = idMaps(ctx)
        val mine = PlaylistStore.load(ctx).filter { !it.isLinked && (it.shared || prefs.shareAll) }
        val myShare = FriendShare(
            email, name, "Samsung", System.currentTimeMillis(),
            mine.map { p -> SharedPlaylist(p.id, p.name, p.songIds.mapNotNull { uriToDrive[MediaFiles.libraryUri(it) ?: it] }, p.shuffle, p.repeat) },
        )
        val body = friendJson(myShare)
        val hash = sha(body.toString().replace(Regex("\"updated\":\\d+"), ""))
        val myFileName = "$PREFIX$email.json"
        if (hash != prefs.lastShareHash) {
            val fileId = DriveApi.findChild(token, folder, myFileName, folder = false)
                ?: DriveApi.create(token, folder, myFileName, "application/json")
            DriveApi.uploadText(token, fileId, body.toString())
            prefs.lastShareHash = hash
        }

        // 2. Friends' files
        val friends = DriveApi.listByPrefix(token, folder, PREFIX)
            .filter { it.second != myFileName }
            .mapNotNull { (id, _) -> runCatching { parseFriend(JSONObject(DriveApi.downloadText(token, id))) }.getOrNull() }
            .filter { it.email != email }
            .sortedBy { it.name.lowercase() }
        friendsFile(ctx).writeText(JSONArray().apply { friends.forEach { put(friendJson(it)) } }.toString())

        // 3. Auto-added playlists follow the friend's version exactly
        applyAutoAdd(ctx, friends, driveToUri)

        prefs.shareStatus = buildString {
            append(if (mine.isEmpty()) "You're not sharing any playlists yet." else "Sharing ${mine.size} playlist${if (mine.size == 1) "" else "s"}.")
            if (friends.isNotEmpty()) append(" Friends: " + friends.joinToString { "${it.name} (${it.playlists.size})" } + ".")
        }
    }

    /** Creates/updates/removes linked playlists for friends with auto-add on. */
    fun applyAutoAdd(ctx: Context, friends: List<FriendShare>, driveToUri: Map<String, String> = idMaps(ctx).second) {
        val auto = Prefs(ctx).autoAdd
        val current = PlaylistStore.load(ctx)
        val wanted = LinkedHashMap<String, Playlist>()
        for (f in friends.filter { it.email in auto }) for (sp in f.playlists) {
            val key = "${f.email}|${sp.id}"
            val existing = current.firstOrNull { it.linkedFrom == key }
            wanted[key] = Playlist(
                id = existing?.id ?: PlaylistStore.newId(),
                name = sp.name,
                songIds = sp.driveIds.mapNotNull { driveToUri[it] },
                shuffle = sp.shuffle, repeat = sp.repeat,
                linkedFrom = key, ownerName = f.name,
            )
        }
        // keep everything that isn't linked; replace linked ones with the friend's current version (in place)
        val result = ArrayList<Playlist>()
        for (p in current) {
            val key = p.linkedFrom
            if (key == null) result += p
            else wanted.remove(key)?.let { result += it } // removed from source → dropped
        }
        result += wanted.values // new ones at the end
        if (result != current) PlaylistStore.save(ctx, result)
    }

    /** Owner only: lets a friend's Google account write to the shared-playlists folder. */
    fun invite(ctx: Context, token: String, musicFolderId: String, friendEmail: String) {
        val folder = sharesFolder(token, musicFolderId, create = true)
            ?: throw IllegalStateException("Only the owner of the music folder can invite people.")
        // They can see (not change) the music, and add their own playlist file.
        runCatching { DriveApi.shareFolder(token, musicFolderId, friendEmail, role = "reader") }
        DriveApi.shareFolder(token, folder, friendEmail, role = "writer")
        Prefs(ctx).log("Invited $friendEmail (music folder + shared playlists)")
    }
}
