package com.billy.drivesync

import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand

data class QueueEntry(val index: Int, val mediaId: String, val title: String, val artist: String)

/** Everything the player screens show, kept in sync with the background playback service. */
class PlayerState(private val appContext: android.content.Context) {
    var songs by mutableStateOf<List<Song>>(emptyList())
    var loading by mutableStateOf(true)
    var hasPermission by mutableStateOf(false)

    var currentId by mutableStateOf<String?>(null)
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var isPlaying by mutableStateOf(false)
    var shuffle by mutableStateOf(false)
    var repeatMode by mutableStateOf(Player.REPEAT_MODE_OFF)
    var durationMs by mutableLongStateOf(0L)
    var positionMs by mutableLongStateOf(0L)
    var queue by mutableStateOf<List<QueueEntry>>(emptyList())
    var currentIndex by mutableStateOf(0)
    var sleepAt by mutableLongStateOf(0L)
    var playlists by mutableStateOf(PlaylistStore.load(appContext))
    var tags by mutableStateOf<List<Tag>>(emptyList())
    var songTags by mutableStateOf<Map<String, Set<String>>>(emptyMap())

    var friends by mutableStateOf(ShareSync.loadFriends(appContext))
    var shareAll by mutableStateOf(Prefs(appContext).shareAll)
    var autoAdd by mutableStateOf(Prefs(appContext).autoAdd)

    init {
        val (t, st) = TagStore.load(appContext)
        tags = t
        songTags = st
    }

    /** Re-read playlists/friends after a background sync changed them. */
    fun reloadFromDisk() {
        val p = PlaylistStore.load(appContext)
        if (p != playlists) playlists = p
        val f = ShareSync.loadFriends(appContext)
        if (f != friends) friends = f
    }

    // ---- Sharing ----

    fun setPlaylistShared(id: String, on: Boolean) = updatePlaylist(id) { it.copy(shared = on) }

    fun changeShareAll(on: Boolean) {
        Prefs(appContext).shareAll = on
        shareAll = on
    }

    /** Auto-add on: friend's shared playlists appear and stay updated. Off: they stay as your own copies. */
    fun setAutoAdd(email: String, on: Boolean) {
        val next = if (on) autoAdd + email else autoAdd - email
        Prefs(appContext).autoAdd = next
        autoAdd = next
        if (on) {
            ShareSync.applyAutoAdd(appContext, friends)
            playlists = PlaylistStore.load(appContext)
        } else {
            savePlaylists(playlists.map {
                if (it.linkedFrom?.startsWith("$email|") == true) it.copy(linkedFrom = null, copiedFrom = it.linkedFrom) else it
            })
        }
    }

    private fun driveToUri(): Map<String, String> =
        SyncState.load(appContext).entries.mapValues { it.value.uri }

    /** One-time copy of a friend's playlist into your library (yours to edit). */
    fun copyFriendPlaylist(friend: FriendShare, sp: SharedPlaylist): Playlist {
        val map = driveToUri()
        val p = Playlist(
            PlaylistStore.newId(), sp.name, sp.driveIds.mapNotNull { map[it] }, sp.shuffle, sp.repeat,
            copiedFrom = "${friend.email}|${sp.id}", ownerName = friend.name,
        )
        savePlaylists(playlists + p)
        return p
    }

    /** Turn an auto-synced playlist into your own editable copy. */
    fun makeOwnCopy(pl: Playlist): Playlist {
        val p = pl.copy(id = PlaylistStore.newId(), name = pl.name + " (my copy)", linkedFrom = null, copiedFrom = pl.linkedFrom, shared = false)
        savePlaylists(playlists + p)
        return p
    }

    var controller: MediaController? = null
        private set

    val currentUri: Uri? get() = currentId?.let { Uri.parse(it) }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = sync()
    }

    fun attach(c: MediaController) {
        controller = c
        c.addListener(listener)
        if (c.mediaItemCount == 0) {
            // Show (but don't start) whatever was playing last time.
            val saved = QueueStore.load(appContext)
            if (saved != null) {
                c.setMediaItems(saved.items, saved.index, saved.positionMs)
                c.prepare()
            }
        }
        sync()
    }

    fun detach() {
        controller?.removeListener(listener)
        controller = null
    }

    fun sync() {
        val c = controller ?: return
        val item = c.currentMediaItem
        currentId = item?.mediaId
        title = item?.mediaMetadata?.title?.toString() ?: ""
        artist = item?.mediaMetadata?.artist?.toString() ?: ""
        isPlaying = c.isPlaying
        shuffle = c.shuffleModeEnabled
        repeatMode = c.repeatMode
        durationMs = c.duration.coerceAtLeast(0L)
        positionMs = c.currentPosition.coerceAtLeast(0L)
        currentIndex = c.currentMediaItemIndex
        sleepAt = PlaybackService.sleepAt
        val count = c.mediaItemCount
        val firstId = if (count > 0) c.getMediaItemAt(0).mediaId else null
        val lastId = if (count > 0) c.getMediaItemAt(count - 1).mediaId else null
        if (queue.size != count || queue.firstOrNull()?.mediaId != firstId || queue.lastOrNull()?.mediaId != lastId) {
            queue = (0 until count).map { i ->
                val m = c.getMediaItemAt(i)
                QueueEntry(i, m.mediaId, m.mediaMetadata.title?.toString() ?: "", m.mediaMetadata.artist?.toString() ?: "")
            }
        }
    }

    fun refreshPosition() {
        val c = controller ?: return
        positionMs = c.currentPosition.coerceAtLeast(0L)
        durationMs = c.duration.coerceAtLeast(0L)
        sleepAt = PlaybackService.sleepAt
    }

    // ---- Actions ----

    /** startIndex < 0 means "from the start" (a random song when shuffling). */
    fun playList(list: List<Song>, startIndex: Int, shuffled: Boolean = false, randomStart: Boolean = shuffled) {
        val c = controller ?: return
        if (list.isEmpty()) return
        c.shuffleModeEnabled = shuffled
        val start = if (randomStart || (shuffled && startIndex < 0)) list.indices.random() else startIndex.coerceIn(0, list.size - 1)
        c.setMediaItems(list.map { it.toMediaItem() }, start, 0L)
        c.prepare()
        c.play()
        queue = emptyList() // force rebuild
        sync()
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    fun next() { controller?.seekToNext() }
    fun previous() { controller?.seekToPrevious() }
    fun seekTo(ms: Long) { controller?.seekTo(ms); positionMs = ms }
    fun jumpTo(index: Int) { controller?.run { seekTo(index, 0L); play() } }
    fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }

    /** Off → repeat all (list loop) → repeat one (single loop) → off. */
    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    // ---- Playlists ----

    /** Plays a playlist using its own shuffle/repeat settings. index < 0 = Play button. */
    fun playPlaylist(pl: Playlist, songs: List<Song>, index: Int, shuffleButton: Boolean = false) {
        val shuffled = shuffleButton || pl.shuffle
        playList(songs, index, shuffled, randomStart = shuffleButton || (shuffled && index < 0))
        controller?.repeatMode = pl.repeat
    }

    private fun updatePlaylist(id: String, change: (Playlist) -> Playlist) =
        savePlaylists(playlists.map { if (it.id == id) change(it) else it })

    fun setPlaylistShuffle(id: String, on: Boolean) = updatePlaylist(id) { it.copy(shuffle = on) }

    /** Off → repeat all → repeat one → off. */
    fun cyclePlaylistRepeat(id: String) = updatePlaylist(id) {
        it.copy(repeat = when (it.repeat) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        })
    }

    /** Move a song inside a playlist (from/to are positions in the playlist). */
    fun movePlaylistSong(id: String, from: Int, to: Int) = updatePlaylist(id) { p ->
        if (from !in p.songIds.indices) p else {
            val l = p.songIds.toMutableList()
            val item = l.removeAt(from)
            l.add(to.coerceIn(0, l.size), item)
            p.copy(songIds = l)
        }
    }

    /** Move a playlist up/down in the Playlists list. */
    fun movePlaylist(from: Int, to: Int) {
        if (from !in playlists.indices) return
        val l = playlists.toMutableList()
        val item = l.removeAt(from)
        l.add(to.coerceIn(0, l.size), item)
        savePlaylists(l)
    }

    private fun savePlaylists(list: List<Playlist>) {
        playlists = list
        PlaylistStore.save(appContext, list)
    }

    fun createPlaylist(name: String): Playlist {
        val p = Playlist(PlaylistStore.newId(), name.trim().ifEmpty { "New playlist" }, emptyList())
        savePlaylists(playlists + p)
        return p
    }

    fun renamePlaylist(id: String, name: String) =
        savePlaylists(playlists.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it })

    fun deletePlaylist(id: String) = savePlaylists(playlists.filterNot { it.id == id })

    fun addToPlaylist(id: String, songIds: List<String>) = savePlaylists(playlists.map { p ->
        if (p.id == id) p.copy(songIds = p.songIds + songIds.filterNot { it in p.songIds }) else p
    })

    fun removeFromPlaylist(id: String, songId: String) =
        savePlaylists(playlists.map { if (it.id == id) it.copy(songIds = it.songIds - songId) else it })

    // ---- Tags ----

    private fun saveTags(t: List<Tag>, st: Map<String, Set<String>>) {
        tags = t
        songTags = st
        TagStore.save(appContext, t, st)
    }

    fun tagsOf(songId: String): Set<String> = songTags[songId].orEmpty()

    fun songsWithTag(tagId: String, all: List<Song>): List<Song> = all.filter { tagId in tagsOf(it.uri.toString()) }

    fun createTag(name: String): Tag {
        val clean = name.trim().ifEmpty { "Tag" }
        tags.firstOrNull { it.name.equals(clean, ignoreCase = true) }?.let { return it }
        val t = Tag(PlaylistStore.newId(), clean)
        saveTags(tags + t, songTags)
        return t
    }

    fun renameTag(id: String, name: String) =
        saveTags(tags.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it }, songTags)

    fun deleteTag(id: String) =
        saveTags(tags.filterNot { it.id == id }, songTags.mapValues { (_, v) -> v - id }.filterValues { it.isNotEmpty() })

    fun toggleSongTag(songId: String, tagId: String) {
        val cur = tagsOf(songId)
        val next = if (tagId in cur) cur - tagId else cur + tagId
        saveTags(tags, songTags + (songId to next))
    }

    fun addTagToSongs(tagId: String, songIds: List<String>) {
        val m = songTags.toMutableMap()
        songIds.forEach { m[it] = m[it].orEmpty() + tagId }
        saveTags(tags, m)
    }

    fun removeTagFromSong(tagId: String, songId: String) =
        saveTags(tags, (songTags + (songId to (tagsOf(songId) - tagId))).filterValues { it.isNotEmpty() })

    /** Queue a song right after the current one. */
    fun playNext(song: Song) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) { playList(listOf(song), 0); return }
        c.addMediaItem(c.currentMediaItemIndex + 1, song.toMediaItem())
    }

    fun setSleepTimer(minutes: Int) {
        val c = controller ?: return
        val args = Bundle().apply { putInt(PlaybackService.ARG_MINUTES, minutes) }
        c.sendCustomCommand(SessionCommand(PlaybackService.CMD_SLEEP, Bundle.EMPTY), args)
        sleepAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L
    }
}
