package com.billy.drivesync

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * One sync pass: compare the Drive folder with what's on the phone, download new or changed songs,
 * move renamed ones, and flag songs that disappeared from Drive for you to review.
 */
object SyncEngine {
    /** Only one sync (or review) touches the files at a time. */
    val mutex = Mutex()

    class SignInNeeded : Exception("Google sign-in needed")

    /** Just the shared-playlists part (used right after you change sharing settings). */
    suspend fun syncPlaylists(ctx: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val app = ctx.applicationContext
            val folderId = Prefs(app).folderId ?: throw IllegalStateException("Choose a Drive folder first (Drive sync screen).")
            val token = DriveAuth.silentToken(app) ?: throw SignInNeeded()
            try {
                ShareSync.run(app, token, folderId)
            } catch (e: AuthExpiredException) {
                DriveAuth.invalidate(app, token)
                ShareSync.run(app, DriveAuth.silentToken(app) ?: throw SignInNeeded(), folderId)
            }
        }
    }

    suspend fun invite(ctx: Context, email: String) = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        val folderId = Prefs(app).folderId ?: throw IllegalStateException("Choose a Drive folder first (Drive sync screen).")
        val token = DriveAuth.silentToken(app) ?: throw SignInNeeded()
        ShareSync.invite(app, token, folderId, email)
    }

    suspend fun run(
        ctx: Context,
        folderId: String,
        isStopped: () -> Boolean,
        onStartDownloads: suspend (String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val app = ctx.applicationContext
            val prefs = Prefs(app)
            val cr = app.contentResolver

            var token = DriveAuth.silentToken(app) ?: throw SignInNeeded()

            suspend fun <T> withAuth(block: (String) -> T): T = try {
                block(token)
            } catch (e: AuthExpiredException) {
                DriveAuth.invalidate(app, token)
                token = DriveAuth.silentToken(app) ?: throw SignInNeeded()
                try {
                    block(token)
                } catch (e2: AuthExpiredException) {
                    throw SignInNeeded()
                }
            }

            val remote = withAuth { DriveApi.listSongs(it, folderId) }
            val remoteIds = remote.mapTo(HashSet()) { it.item.id }
            val state = SyncState.load(app)

            // 1. Work out what needs doing.
            val toDownload = ArrayList<RemoteSong>()
            var moved = 0
            var adopted = 0
            for (song in remote) {
                val id = song.item.id
                val relPath = MediaFiles.ROOT + song.relDir
                val name = MediaFiles.sanitize(song.item.name)
                val e = state.entries[id]

                if (e == null) {
                    val existing = MediaFiles.findExisting(cr, relPath, name, song.item.size)
                    if (existing != null) {
                        state.entries[id] = Entry(existing.toString(), song.item.md5, song.item.size, relPath, name)
                        adopted++
                    } else {
                        toDownload += song
                    }
                    continue
                }

                e.pendingRemoval = false // it's back in Drive
                if (e.excluded) continue

                val uri = Uri.parse(e.uri)
                if (!MediaFiles.exists(cr, uri)) {
                    e.excluded = true
                    prefs.log("Won't re-download \"$name\" (you deleted it on the phone)")
                    continue
                }
                val changed = song.item.md5 != null && e.md5 != null && song.item.md5 != e.md5
                if (changed) {
                    toDownload += song
                } else if (e.relPath != relPath || e.name != name) {
                    if (MediaFiles.move(cr, uri, relPath, name)) {
                        e.relPath = relPath
                        e.name = name
                        moved++
                    } else {
                        toDownload += song
                    }
                }
            }

            // 2. Songs gone from Drive: never delete automatically — ask first.
            // (If the same phone file is now linked to a song in the new folder — e.g. after switching
            // Google accounts — just forget the old record so the file is never offered for deletion.)
            val urisInUse = state.entries.filterKeys { it in remoteIds }.values.map { it.uri }.toHashSet()
            state.entries.entries.removeAll { (id, e) -> id !in remoteIds && e.uri in urisInUse }
            var newlyRemoved = 0
            for ((id, e) in state.entries) {
                if (id !in remoteIds && !e.excluded && !e.pendingRemoval) {
                    e.pendingRemoval = true
                    newlyRemoved++
                }
            }
            // Songs you already deleted on the phone and that are now gone from Drive too: forget them.
            state.entries.entries.removeAll { (id, e) -> id !in remoteIds && e.excluded }
            state.save()

            // 3. Download.
            var downloaded = 0
            var failed = 0
            if (toDownload.isNotEmpty()) {
                onStartDownloads("Downloading ${toDownload.size} song${if (toDownload.size == 1) "" else "s"}…")
            }
            for ((index, song) in toDownload.withIndex()) {
                if (isStopped()) break
                val id = song.item.id
                val relPath = MediaFiles.ROOT + song.relDir
                val name = MediaFiles.sanitize(song.item.name)
                val mime = MediaFiles.mimeFor(name, song.item.mimeType)
                Notifier.progress(app, index, toDownload.size, name)
                try {
                    val old = state.entries[id]
                    val oldUri = old?.let { Uri.parse(it.uri) }?.takeIf { MediaFiles.exists(cr, it) }
                    var finalRel = relPath
                    var finalName = name

                    val conn = withAuth { DriveApi.openDownload(it, id) }
                    val uri = try {
                        conn.inputStream.use { input ->
                            if (old != null && oldUri != null && MediaFiles.overwrite(cr, oldUri, input, isStopped)) {
                                if ((old.relPath != relPath || old.name != name) &&
                                    !MediaFiles.move(cr, oldUri, relPath, name)
                                ) {
                                    finalRel = old.relPath
                                    finalName = old.name
                                }
                                oldUri
                            } else {
                                if (oldUri != null) MediaFiles.delete(cr, oldUri)
                                MediaFiles.write(cr, relPath, name, mime, input, isStopped)
                            }
                        }
                    } finally {
                        conn.disconnect()
                    }

                    state.entries[id] = Entry(uri.toString(), song.item.md5, song.item.size, finalRel, finalName)
                    state.save() // save after every song so an interrupted sync resumes where it left off
                    downloaded++
                } catch (e: SignInNeeded) {
                    throw e
                } catch (e: IOException) {
                    failed++
                    prefs.log("Couldn't download \"$name\": ${e.message}")
                } catch (e: SecurityException) {
                    failed++
                    prefs.log("Android blocked writing \"$name\": ${e.message}")
                }
            }
            Notifier.clearProgress(app)

            // 4. Shared playlists (send mine, get my friends').
            try {
                ShareSync.run(app, token, folderId)
            } catch (e: Exception) {
                if (e !is AuthExpiredException) prefs.log("Playlist sharing: ${e.message}")
            }

            // 5. Report.
            val pending = state.entries.values.count { it.pendingRemoval }
            if (newlyRemoved > 0) Notifier.removalsPending(app, pending)
            if (downloaded > 0) Notifier.newSongs(app, downloaded)

            val parts = ArrayList<String>()
            parts += "$downloaded downloaded"
            if (moved > 0) parts += "$moved moved/renamed"
            if (adopted > 0) parts += "$adopted already on phone"
            if (failed > 0) parts += "$failed failed"
            if (pending > 0) parts += "$pending waiting for your OK to delete"
            if (isStopped()) parts += "paused by Android, will continue"
            val summary = parts.joinToString(", ") + " · ${remote.size} songs in the Drive folder"
            prefs.lastSync = System.currentTimeMillis()
            prefs.lastSummary = summary
            prefs.log("Sync: $summary")
        }
    }
}
