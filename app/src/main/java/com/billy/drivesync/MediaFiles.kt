package com.billy.drivesync

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Writes songs into the phone's shared Music folder through Android's MediaStore.
 * Because they go through MediaStore, every music player (including Offline Music Player)
 * sees them right away — no manual "scan" needed in most cases.
 */
object MediaFiles {
    /** Where synced songs go: Internal storage/Music/DriveSync/... */
    const val ROOT = "Music/DriveSync/"

    private val FALLBACK_MIME = mapOf(
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac",
        "flac" to "audio/flac", "ogg" to "audio/ogg", "oga" to "audio/ogg",
        "opus" to "audio/ogg", "wav" to "audio/x-wav", "wma" to "audio/x-ms-wma",
        "amr" to "audio/amr", "aif" to "audio/x-aiff", "aiff" to "audio/x-aiff",
        "mka" to "audio/x-matroska", "mid" to "audio/midi", "midi" to "audio/midi",
        "m4b" to "audio/mp4", "m4p" to "audio/mp4", "mp2" to "audio/mpeg", "mpga" to "audio/mpeg", "mp1" to "audio/mpeg",
        "weba" to "audio/webm", "webm" to "audio/webm", "3gp" to "audio/3gpp", "3ga" to "audio/3gpp", "aifc" to "audio/x-aiff",
        "caf" to "audio/x-caf", "ape" to "audio/x-ape", "wv" to "audio/x-wavpack", "alac" to "audio/mp4", "dsf" to "audio/x-dsf",
        "ac3" to "audio/ac3", "eac3" to "audio/eac3", "awb" to "audio/amr-wb", "spx" to "audio/ogg",
    )

    private val collection: Uri
        get() = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    fun isAudio(name: String, driveMime: String): Boolean =
        driveMime.startsWith("audio/") || ext(name) in FALLBACK_MIME

    /** Uses Android's own extension→type table first so MediaStore never renames the file. */
    fun mimeFor(name: String, driveMime: String): String {
        val e = ext(name)
        val sys = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e)
        return when {
            sys != null && sys.startsWith("audio/") -> sys
            FALLBACK_MIME[e] != null -> FALLBACK_MIME.getValue(e)
            driveMime.startsWith("audio/") -> driveMime
            else -> "audio/mpeg"
        }
    }

    /** Makes a Drive name safe as a file/folder name. Leading dots would hide the file from players. */
    fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimStart('.')
        return cleaned.ifEmpty { "_" }
    }

    /**
     * The same song can be written as content://media/external_primary/audio/media/123 (how sync saves it)
     * or content://media/external/audio/media/123 (how the library lists it). This turns either into the
     * library form, so playlists, sharing and sync all agree on which song is which.
     */
    fun libraryUri(uri: String): String? = runCatching {
        ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, ContentUris.parseId(Uri.parse(uri))).toString()
    }.getOrNull()

    fun exists(cr: ContentResolver, uri: Uri): Boolean = runCatching {
        cr.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } ?: false
    }.getOrDefault(false)

    /** Finds a file already sitting at this path (e.g. from before a reinstall) so it isn't downloaded twice. */
    fun findExisting(cr: ContentResolver, relPath: String, name: String, size: Long): Uri? = runCatching {
        cr.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(relPath, name),
            null,
        )?.use { c ->
            if (c.moveToFirst() && (size <= 0L || c.getLong(1) == size)) {
                ContentUris.withAppendedId(collection, c.getLong(0))
            } else null
        }
    }.getOrNull()

    private fun copy(input: InputStream, out: OutputStream, isStopped: () -> Boolean) {
        val buf = ByteArray(64 * 1024)
        while (true) {
            if (isStopped()) throw IOException("Sync was stopped by Android; it will continue next time")
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
    }

    private fun pending(on: Boolean) = ContentValues().apply {
        put(MediaStore.MediaColumns.IS_PENDING, if (on) 1 else 0)
    }

    /** Creates a new song file. Hidden from players until it's completely written. */
    fun write(
        cr: ContentResolver, relPath: String, name: String, mime: String,
        input: InputStream, isStopped: () -> Boolean,
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(collection, values) ?: throw IOException("Android refused to create $name")
        try {
            val out = cr.openOutputStream(uri, "w") ?: throw IOException("Couldn't open $name for writing")
            out.use { copy(input, it, isStopped) }
            cr.update(uri, pending(false), null, null)
            return uri
        } catch (e: Throwable) {
            runCatching { cr.delete(uri, null, null) }
            throw e
        }
    }

    /** Replaces the contents of a song this app created. Returns false if Android won't allow it. */
    fun overwrite(cr: ContentResolver, uri: Uri, input: InputStream, isStopped: () -> Boolean): Boolean {
        val opened: OutputStream? = try {
            cr.update(uri, pending(true), null, null)
            cr.openOutputStream(uri, "wt")
        } catch (e: SecurityException) {
            null
        }
        val out = opened ?: return false
        try {
            out.use { copy(input, it, isStopped) }
        } finally {
            runCatching { cr.update(uri, pending(false), null, null) }
        }
        return true
    }

    /** Moves/renames a song this app created. */
    fun move(cr: ContentResolver, uri: Uri, relPath: String, name: String): Boolean = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        }
        cr.update(uri, values, null, null) > 0
    }.getOrDefault(false)

    /** Deletes a song this app created. Returns false if Android needs the user's permission. */
    fun delete(cr: ContentResolver, uri: Uri): Boolean = runCatching {
        cr.delete(uri, null, null) > 0
    }.getOrDefault(false)
}
