package com.billy.drivesync

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Song(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val genre: String,
    val durationMs: Long,
    val folder: String,
    val dateAdded: Long,
    /** Every artist on the song, including featured ones. */
    val artists: List<String>,
) {
    fun toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(uri.toString())
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setGenre(genre)
                .build(),
        )
        .build()
}

/** Every song on the phone, from Android's media database (includes Music/DriveSync). */
object Library {
    private const val UNKNOWN = "<unknown>"

    suspend fun load(ctx: Context): List<Song> = withContext(Dispatchers.IO) {
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.GENRE,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_ADDED,
        )
        // Music files, plus anything in our sync folder even if Android didn't tag it as music.
        val selection = "(${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?)" +
            " AND ${MediaStore.Audio.Media.IS_PENDING} = 0"
        val args = arrayOf("${MediaFiles.ROOT}%")
        val songs = ArrayList<Song>()
        runCatching {
            ctx.contentResolver.query(collection, projection, selection, args, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val iAlbumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val iGenre = c.getColumnIndexOrThrow(MediaStore.Audio.Media.GENRE)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val iPath = c.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
                val iName = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val iAdded = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val fileName = c.getString(iName) ?: ""
                    var title = clean(c.getString(iTitle)) ?: fileName.substringBeforeLast('.')
                    var artist = clean(c.getString(iArtist))
                    if (artist == null) {
                        // No artist tag: try "Artist - Title.mp3"
                        Artists.fromFileName(fileName)?.let { (a, t) ->
                            artist = a
                            if (title == fileName.substringBeforeLast('.')) title = t
                        }
                    }
                    val artistName = artist ?: "Unknown artist"
                    songs += Song(
                        id = id,
                        uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                        title = title,
                        artist = artistName,
                        album = clean(c.getString(iAlbum)) ?: "Unknown album",
                        albumId = c.getLong(iAlbumId),
                        genre = clean(c.getString(iGenre)) ?: "Unknown genre",
                        durationMs = c.getLong(iDur),
                        folder = (c.getString(iPath) ?: "").trimEnd('/').ifEmpty { "Internal storage" },
                        dateAdded = c.getLong(iAdded),
                        artists = Artists.split(artist ?: "", title).ifEmpty { listOf(artistName) },
                    )
                }
            }
        }
        songs.sortBy { it.title.lowercase() }
        songs
    }

    private fun clean(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() && it != UNKNOWN }
}
