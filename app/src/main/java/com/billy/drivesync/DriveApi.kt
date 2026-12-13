package com.billy.drivesync

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class AuthExpiredException : IOException("Google rejected the sign-in token")

data class DriveItem(
    val id: String,
    val name: String,
    val mimeType: String,
    val md5: String?,
    val size: Long,
    /** For Drive shortcuts: the real file/folder the shortcut points to. */
    val targetId: String? = null,
    val targetMime: String? = null,
) {
    val isFolder: Boolean get() = mimeType == FOLDER_MIME

    companion object {
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
        const val SHORTCUT_MIME = "application/vnd.google-apps.shortcut"
    }
}

/** A song in Drive plus the subfolder path it lives in, relative to the synced folder ("" or "Rock/Album/"). */
data class RemoteSong(val item: DriveItem, val relDir: String)

/** Minimal Google Drive v3 REST client (plain HTTP, no Google client library needed). */
object DriveApi {
    private const val FILES = "https://www.googleapis.com/drive/v3/files"

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun open(url: String, token: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("Authorization", "Bearer $token")
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        val code = c.responseCode
        if (code == 401) {
            c.disconnect()
            throw AuthExpiredException()
        }
        if (code !in 200..299) {
            val body = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
            c.disconnect()
            throw IOException("Google Drive error $code: ${body?.take(300)}")
        }
        return c
    }

    /** Lists what's directly inside a folder. Use "root" for the top of My Drive. */
    fun listChildren(token: String, folderId: String, foldersOnly: Boolean = false): List<DriveItem> {
        val out = ArrayList<DriveItem>()
        var pageToken: String? = null
        do {
            var q = "'$folderId' in parents and trashed=false"
            if (foldersOnly) q += " and mimeType='${DriveItem.FOLDER_MIME}'"
            val url = StringBuilder(FILES)
                .append("?q=").append(enc(q))
                .append("&fields=").append(enc("nextPageToken,files(id,name,mimeType,md5Checksum,size,shortcutDetails(targetId,targetMimeType))"))
                .append("&orderBy=").append(enc("folder,name"))
                .append("&pageSize=1000&supportsAllDrives=true&includeItemsFromAllDrives=true")
            if (pageToken != null) url.append("&pageToken=").append(enc(pageToken))

            val c = open(url.toString(), token)
            val json = try {
                JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            } finally {
                c.disconnect()
            }
            val files = json.optJSONArray("files")
            if (files != null) {
                for (i in 0 until files.length()) {
                    val f = files.getJSONObject(i)
                    val sc = f.optJSONObject("shortcutDetails")
                    out += DriveItem(
                        id = f.getString("id"),
                        name = f.getString("name"),
                        mimeType = f.optString("mimeType"),
                        md5 = f.optString("md5Checksum").ifEmpty { null },
                        size = f.optString("size").toLongOrNull() ?: 0L,
                        targetId = sc?.optString("targetId")?.ifEmpty { null },
                        targetMime = sc?.optString("targetMimeType")?.ifEmpty { null },
                    )
                }
            }
            pageToken = json.optString("nextPageToken").ifEmpty { null }
        } while (pageToken != null)
        return out
    }

    /** Every audio file in the folder and all of its subfolders. */
    fun listSongs(token: String, rootId: String): List<RemoteSong> {
        val songs = ArrayList<RemoteSong>()
        val queue = ArrayDeque<Pair<String, String>>()
        val seen = HashSet<String>()
        val songIds = HashSet<String>()
        queue.addLast(rootId to "")
        seen.add(rootId)
        while (queue.isNotEmpty()) {
            val (folderId, relDir) = queue.removeFirst()
            for (raw in listChildren(token, folderId)) {
                // Follow Drive shortcuts to the real song/folder they point to.
                val item = if (raw.mimeType == DriveItem.SHORTCUT_MIME && raw.targetId != null) {
                    raw.copy(id = raw.targetId, mimeType = raw.targetMime ?: "", md5 = null, size = 0L)
                } else raw
                if (item.isFolder) {
                    if (seen.add(item.id)) queue.addLast(item.id to relDir + MediaFiles.sanitize(item.name) + "/")
                } else if (MediaFiles.isAudio(item.name, item.mimeType) && songIds.add(item.id)) {
                    songs += RemoteSong(item, relDir)
                }
            }
        }
        return songs
    }

    // ---------------------------------------------------------------- writing (shared playlists)

    private fun call(url: String, token: String, method: String, body: ByteArray?, contentType: String?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("Authorization", "Bearer $token")
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        if (method == "PATCH") {
            c.requestMethod = "POST"
            c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        } else {
            c.requestMethod = method
        }
        if (body != null) {
            c.doOutput = true
            if (contentType != null) c.setRequestProperty("Content-Type", contentType)
            c.outputStream.use { it.write(body) }
        }
        val code = c.responseCode
        if (code == 401) { c.disconnect(); throw AuthExpiredException() }
        val text = runCatching { (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } }.getOrNull() ?: ""
        c.disconnect()
        if (code !in 200..299) throw IOException("Google Drive error $code: ${text.take(300)}")
        return text
    }

    private fun q(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

    /** Who is signed in: (email, display name). */
    fun me(token: String): Pair<String, String> {
        val j = JSONObject(call("https://www.googleapis.com/drive/v3/about?fields=user(displayName,emailAddress)", token, "GET", null, null))
        val u = j.getJSONObject("user")
        return u.optString("emailAddress") to u.optString("displayName").ifEmpty { u.optString("emailAddress") }
    }

    fun findChild(token: String, parentId: String, name: String, folder: Boolean): String? {
        val mime = if (folder) " and mimeType='${DriveItem.FOLDER_MIME}'" else " and mimeType!='${DriveItem.FOLDER_MIME}'"
        val query = "'$parentId' in parents and name='${q(name)}' and trashed=false$mime"
        val j = JSONObject(call("$FILES?q=${enc(query)}&fields=files(id)&supportsAllDrives=true&includeItemsFromAllDrives=true", token, "GET", null, null))
        val files = j.optJSONArray("files") ?: return null
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    fun canAddChildren(token: String, folderId: String): Boolean = runCatching {
        val j = JSONObject(call("$FILES/${enc(folderId)}?fields=capabilities(canAddChildren)&supportsAllDrives=true", token, "GET", null, null))
        j.optJSONObject("capabilities")?.optBoolean("canAddChildren") == true
    }.getOrDefault(false)

    /** Creates an empty file or folder and returns its ID. */
    fun create(token: String, parentId: String, name: String, mimeType: String): String {
        val meta = JSONObject().put("name", name).put("mimeType", mimeType).put("parents", org.json.JSONArray().put(parentId))
        val j = JSONObject(call("$FILES?supportsAllDrives=true&fields=id", token, "POST", meta.toString().toByteArray(), "application/json; charset=UTF-8"))
        return j.getString("id")
    }

    fun uploadText(token: String, fileId: String, text: String) {
        call(
            "https://www.googleapis.com/upload/drive/v3/files/${enc(fileId)}?uploadType=media&supportsAllDrives=true",
            token, "PATCH", text.toByteArray(), "application/json; charset=UTF-8",
        )
    }

    fun downloadText(token: String, fileId: String): String =
        call("$FILES/${enc(fileId)}?alt=media&supportsAllDrives=true", token, "GET", null, null)

    /** Files in a folder whose name starts with [prefix]: (id, name). */
    fun listByPrefix(token: String, parentId: String, prefix: String): List<Pair<String, String>> {
        val query = "'$parentId' in parents and name contains '${q(prefix)}' and trashed=false"
        val j = JSONObject(call("$FILES?q=${enc(query)}&fields=files(id,name)&pageSize=200&supportsAllDrives=true&includeItemsFromAllDrives=true", token, "GET", null, null))
        val files = j.optJSONArray("files") ?: return emptyList()
        return (0 until files.length()).map { files.getJSONObject(it) }.map { it.getString("id") to it.getString("name") }
            .filter { it.second.startsWith(prefix) }
    }

    /** Gives [email] access to [folderId]: "writer" (add/edit files) or "reader" (view only). */
    fun shareFolder(token: String, folderId: String, email: String, role: String = "writer") {
        val body = JSONObject().put("role", role).put("type", "user").put("emailAddress", email.trim())
        call("$FILES/${enc(folderId)}/permissions?sendNotificationEmail=false&supportsAllDrives=true", token, "POST", body.toString().toByteArray(), "application/json; charset=UTF-8")
    }

    /** Opens the file's contents for download. Caller must read and disconnect. */
    fun openDownload(token: String, fileId: String): HttpURLConnection =
        open("$FILES/${enc(fileId)}?alt=media&supportsAllDrives=true", token)
}
