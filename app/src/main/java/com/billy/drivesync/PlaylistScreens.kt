package com.billy.drivesync

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlin.math.abs

/** Opens the ⋮ menu for a song (provided by PlayerApp). */
val LocalSongMenu = staticCompositionLocalOf<(Song) -> Unit> { {} }

private val fieldColors @Composable get() = TextFieldDefaults.colors(
    focusedContainerColor = Color(0x1AFFFFFF), unfocusedContainerColor = Color(0x12FFFFFF),
    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
)

/** Stable colour for a tag, from its name. */
fun tagColor(name: String): Color = Color.hsl((abs(name.lowercase().hashCode()) % 360).toFloat(), 0.62f, 0.58f)

// ---------------------------------------------------------------- Shared bits

@Composable
fun NameDialog(title: String, initial: String, confirm: String, placeholder: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.ExtraBold) },
        text = {
            TextField(
                value = text, onValueChange = { text = it }, singleLine = true,
                placeholder = { Text(placeholder) }, shape = RoundedCornerShape(14.dp), colors = fieldColors,
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text(confirm, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = Panel,
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.ExtraBold) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, color = Color(0xFFFF5C6C), fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = Panel,
    )
}

@Composable
fun Chip(text: String, selected: Boolean, dot: Color? = null, onClick: () -> Unit) {
    val textColor by animateColorAsState(if (selected) Ink else Color(0xFFD5DBE1), label = "chip")
    Row(
        Modifier.clip(RoundedCornerShape(18.dp))
            .then(if (selected) Modifier.background(BrandGradient) else Modifier.background(Color(0x14FFFFFF)))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (selected) Ink else dot))
            Spacer(Modifier.width(7.dp))
        }
        Text(text, color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
    }
}

/** Sort button + tag filter chips, used on the Songs tab and inside playlists and tags. */
@Composable
fun SortAndTagBar(
    state: PlayerState,
    sort: SortMode,
    onSort: (SortMode) -> Unit,
    tagFilter: String?,
    onTagFilter: (String?) -> Unit,
    allowCustom: Boolean,
    showTags: Boolean = true,
) {
    var menu by remember { mutableStateOf(false) }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0x14FFFFFF)).clickable { menu = true }
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_sort), contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(sort.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Panel) {
                    SortMode.entries.filter { allowCustom || it != SortMode.CUSTOM }.forEach { m ->
                        DropdownMenuItem(
                            text = { Text(m.label, fontWeight = if (m == sort) FontWeight.Bold else FontWeight.Normal, color = if (m == sort) Mint else Color.White) },
                            onClick = { onSort(m); menu = false },
                        )
                    }
                }
            }
        }
        if (showTags && state.tags.isNotEmpty()) {
            item { Chip("All", tagFilter == null) { onTagFilter(null) } }
            items(state.tags, key = { it.id }) { t ->
                Chip(t.name, tagFilter == t.id, dot = tagColor(t.name)) { onTagFilter(if (tagFilter == t.id) null else t.id) }
            }
        }
    }
}

/** Small ⤒ ↑ ↓ buttons for edit mode. */
@Composable
fun MoveButtons(index: Int, last: Int, onMove: (Int) -> Unit, onDelete: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMove(0) }, enabled = index > 0, modifier = Modifier.size(38.dp)) {
            Icon(painterResource(R.drawable.ic_to_top), contentDescription = "Move to top", tint = if (index > 0) Color.White else Color(0x40FFFFFF))
        }
        IconButton(onClick = { onMove(index - 1) }, enabled = index > 0, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up", tint = if (index > 0) Color.White else Color(0x40FFFFFF))
        }
        IconButton(onClick = { onMove(index + 1) }, enabled = index < last, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move down", tint = if (index < last) Color.White else Color(0x40FFFFFF))
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = Color(0xFFFF7A86))
            }
        }
    }
}

// ---------------------------------------------------------------- Playlists tab

@Composable
fun PlaylistsTab(state: PlayerState, bottomPad: Dp, onOpen: (Playlist) -> Unit, onCreated: (Playlist) -> Unit, onSharing: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Playlist?>(null) }
    val byId = remember(state.songs) { state.songs.associateBy { it.uri.toString() } }
    LazyColumn(contentPadding = PaddingValues(bottom = bottomPad)) {
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill("New playlist", { creating = true }, primary = true)
                Spacer(Modifier.width(10.dp))
                Pill("Sharing", onSharing)
                Spacer(Modifier.width(10.dp))
                if (state.playlists.size > 1 || editing) Pill(if (editing) "Done" else "Edit order", { editing = !editing })
            }
        }
        if (state.playlists.isEmpty()) {
            item { CenterMessage("✨", "No playlists yet. Tap “New playlist”, then pick songs — you can filter by artist.", null, null) }
        }
        itemsIndexed(state.playlists, key = { _, p -> p.id }) { i, p ->
            val songs = p.songIds.mapNotNull { byId[it] }
            Row(
                Modifier.animateItem().enter(i).fillMaxWidth()
                    .clickable(enabled = !editing) { onOpen(p) }
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaylistCover(songs, 58.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val from = p.ownerName?.let { if (p.isLinked) " · from $it (auto)" else " · from $it" } ?: if (p.shared || state.shareAll) " · shared" else ""
                        Text(countLabel(songs.size) + from, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (p.shuffle) Icon(painterResource(R.drawable.ic_shuffle), null, tint = Mint, modifier = Modifier.padding(start = 6.dp).size(14.dp))
                        if (p.repeat != Player.REPEAT_MODE_OFF) {
                            Icon(
                                painterResource(if (p.repeat == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat),
                                null, tint = Mint, modifier = Modifier.padding(start = 4.dp).size(14.dp),
                            )
                        }
                    }
                }
                if (editing) MoveButtons(i, state.playlists.lastIndex, onMove = { to -> state.movePlaylist(i, to) }, onDelete = { deleting = p })
            }
        }
        // Playlists your friends shared that you haven't added yet
        val have = state.playlists.flatMap { listOfNotNull(it.linkedFrom, it.copiedFrom) }.toSet()
        state.friends.forEach { f ->
            val notAdded = f.playlists.filter { "${f.email}|${it.id}" !in have }
            if (notAdded.isNotEmpty()) {
                item(key = "friend:" + f.email) {
                    Text(
                        "FROM ${f.name.uppercase()}" + if (f.device.isNotEmpty()) " · ${f.device.uppercase()}" else "",
                        fontSize = 12.sp, letterSpacing = 1.3.sp, color = Mint, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 18.dp, top = 18.dp, bottom = 6.dp),
                    )
                }
                items(notAdded, key = { "fp:" + f.email + it.id }) { sp ->
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(58.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x14FFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(painterResource(R.drawable.ic_queue), null, tint = Mint) }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(sp.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(countLabel(sp.driveIds.size) + " · shared by ${f.name}", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Pill("Add", { state.copyFriendPlaylist(f, sp) }, primary = true)
                    }
                }
            }
        }
    }
    if (creating) {
        NameDialog("New playlist", "", "Create", "Playlist name", onDismiss = { creating = false }) { name ->
            creating = false
            onCreated(state.createPlaylist(name))
        }
    }
    deleting?.let { p ->
        ConfirmDialog("Delete “${p.name}”?", "The songs stay on your phone; only the playlist is deleted.", "Delete",
            onDismiss = { deleting = null }) { state.deletePlaylist(p.id); deleting = null }
    }
}

/** 2×2 mosaic of the first album covers in the playlist. */
@Composable
fun PlaylistCover(songs: List<Song>, size: Dp) {
    val covers = songs.distinctBy { it.albumId }.take(4)
    Box(
        Modifier.size(size).shadow(10.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)).background(BrandGradient),
        contentAlignment = Alignment.Center,
    ) {
        when {
            covers.size >= 4 -> Column {
                Row { Artwork(covers[0].uri, size / 2, corner = 0.dp); Artwork(covers[1].uri, size / 2, corner = 0.dp) }
                Row { Artwork(covers[2].uri, size / 2, corner = 0.dp); Artwork(covers[3].uri, size / 2, corner = 0.dp) }
            }
            covers.isNotEmpty() -> Artwork(covers[0].uri, size, corner = 0.dp)
            else -> Icon(painterResource(R.drawable.ic_queue), contentDescription = null, tint = Ink, modifier = Modifier.size(size / 2.4f))
        }
    }
}

// ---------------------------------------------------------------- Playlist detail

@Composable
fun PlaylistDetail(playlist: Playlist, state: PlayerState, bottomPad: Dp, onBack: () -> Unit, onAdd: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editing by rememberSaveable(playlist.id) { mutableStateOf(false) }
    var sort by rememberSaveable(playlist.id) { mutableStateOf(SortMode.CUSTOM) }
    var tagFilter by rememberSaveable(playlist.id) { mutableStateOf<String?>(null) }
    val byId = remember(state.songs) { state.songs.associateBy { it.uri.toString() } }
    // (position in playlist, song) so moves use the real playlist position
    val all = playlist.songIds.mapIndexedNotNull { pos, id -> byId[id]?.let { pos to it } }
    val list = remember(all, sort, tagFilter, state.songTags) {
        val filtered = if (tagFilter == null) all else all.filter { tagFilter in state.tagsOf(it.second.uri.toString()) }
        if (sort == SortMode.CUSTOM) filtered else {
            val sorted = sortSongs(filtered.map { it.second }, sort)
            sorted.map { s -> filtered.first { it.second == s } }
        }
    }
    val songs = list.map { it.second }
    val totalMs = songs.sumOf { it.durationMs }
    val canEdit = sort == SortMode.CUSTOM && tagFilter == null && !playlist.isLinked

    LazyColumn(contentPadding = PaddingValues(bottom = bottomPad)) {
        item {
            Column(Modifier.fillMaxWidth()) {
                IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.Bottom) {
                    PlaylistCover(songs, 120.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                playlist.isLinked -> "FROM ${playlist.ownerName?.uppercase() ?: "A FRIEND"} · AUTO-SYNCED"
                                playlist.ownerName != null -> "PLAYLIST · FROM ${playlist.ownerName.uppercase()}"
                                else -> "PLAYLIST"
                            },
                            fontSize = 12.sp, letterSpacing = 1.4.sp, color = Mint, fontWeight = FontWeight.Bold,
                        )
                        Text(playlist.name, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 30.sp)
                        Text(
                            countLabel(all.size) + if (totalMs > 0) " · " + formatTime(all.sumOf { it.second.durationMs }) else "",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item { Pill("Play", { state.playPlaylist(playlist, songs, -1) }, icon = R.drawable.ic_play, primary = true, enabled = songs.isNotEmpty()) }
                    if (playlist.isLinked) {
                        item { Pill("Make my own copy", { state.makeOwnCopy(playlist) }) }
                    } else {
                        item { Pill("+ Add songs", onAdd) }
                        item { Pill(if (editing) "Done" else "Edit order", { editing = !editing }, enabled = canEdit || editing) }
                        item {
                            Pill(
                                if (playlist.shared || state.shareAll) "Shared ✓" else "Share",
                                { state.setPlaylistShared(playlist.id, !playlist.shared) },
                                enabled = !state.shareAll,
                            )
                        }
                        item { Pill("Rename", { renaming = true }) }
                        item { Pill("Delete", { confirmDelete = true }) }
                    }
                }
                // This playlist's own shuffle / repeat settings
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingToggle(R.drawable.ic_shuffle, if (playlist.shuffle) "Shuffle on" else "Shuffle off", playlist.shuffle) {
                        state.setPlaylistShuffle(playlist.id, !playlist.shuffle)
                    }
                    SettingToggle(
                        if (playlist.repeat == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                        when (playlist.repeat) { Player.REPEAT_MODE_ALL -> "Repeat all"; Player.REPEAT_MODE_ONE -> "Repeat one"; else -> "Repeat off" },
                        playlist.repeat != Player.REPEAT_MODE_OFF,
                    ) { state.cyclePlaylistRepeat(playlist.id) }
                }
                if (all.size > 1) {
                    SortAndTagBar(state, sort, { sort = it; if (it != SortMode.CUSTOM) editing = false }, tagFilter, { tagFilter = it; if (it != null) editing = false }, allowCustom = true)
                }
                if (playlist.isLinked) {
                    Text(
                        "This playlist updates automatically when ${playlist.ownerName ?: "your friend"} changes it. Tap “Make my own copy” to edit it.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                    )
                }
                if (editing) {
                    Text(
                        "Use ⤒ to move a song to the top, or ↑ ↓ to move it one place.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                    )
                }
            }
        }
        if (all.isEmpty()) {
            item { CenterMessage("🎶", "No songs yet. Tap “Add songs”.", "Add songs", onAdd) }
        } else if (list.isEmpty()) {
            item { CenterMessage("🏷️", "No songs in this playlist have that tag.", null, null) }
        }
        itemsIndexed(list, key = { _, e -> "${e.first}:${e.second.id}" }) { index, (pos, song) ->
            val rowModifier = Modifier.animateItem().enter(index)
            if (editing) {
                // Edit mode: ⤒ ↑ ↓ and remove buttons on each song
                SongRow(
                    song, state, rowModifier,
                    trailing = {
                        MoveButtons(pos, all.lastIndex, onMove = { to -> state.movePlaylistSong(playlist.id, pos, to) }) {
                            state.removeFromPlaylist(playlist.id, song.uri.toString())
                        }
                    },
                ) { state.playPlaylist(playlist, songs, index) }
            } else {
                SongRow(song, state, rowModifier) { state.playPlaylist(playlist, songs, index) }
            }
        }
    }

    if (renaming) {
        NameDialog("Rename playlist", playlist.name, "Save", "Playlist name", onDismiss = { renaming = false }) { name ->
            renaming = false
            state.renamePlaylist(playlist.id, name)
        }
    }
    if (confirmDelete) {
        ConfirmDialog("Delete “${playlist.name}”?", "The songs stay on your phone; only the playlist is deleted.", "Delete",
            onDismiss = { confirmDelete = false }) { confirmDelete = false; state.deletePlaylist(playlist.id); onBack() }
    }
}

@Composable
private fun SettingToggle(icon: Int, label: String, on: Boolean, onClick: () -> Unit) {
    val bg = if (on) Brush.linearGradient(listOf(Mint.copy(alpha = 0.28f), Teal.copy(alpha = 0.22f))) else Brush.linearGradient(listOf(Color(0x14FFFFFF), Color(0x14FFFFFF)))
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = if (on) Mint else Color(0x99FFFFFF), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else Color(0x99FFFFFF))
    }
}

// ---------------------------------------------------------------- Song picker (for playlists and tags)

/** Pick songs: search, filter by artist (detected automatically) or tag, select all shown. */
@Composable
fun AddSongsScreen(title: String, subtitle: String, already: Set<String>, state: PlayerState, onAdd: (List<String>) -> Unit, onDone: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var artist by remember { mutableStateOf<String?>(null) }
    var tagFilter by remember { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateListOf<String>() }
    val artists = remember(state.songs) { artistGroups(state.songs) }

    val shown = remember(state.songs, query, artist, tagFilter, state.songTags) {
        val q = query.trim().lowercase()
        var base = if (artist == null) state.songs else artists.firstOrNull { it.first == artist }?.second ?: emptyList()
        if (tagFilter != null) base = base.filter { tagFilter in state.tagsOf(it.uri.toString()) }
        if (q.isEmpty()) base else base.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) || it.album.lowercase().contains(q)
        }
    }

    BackHandler(onBack = onDone)

    Box(Modifier.fillMaxSize().background(Night).clickable(enabled = false) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDone) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                    Text(subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Pill(
                    if (selected.isEmpty()) "Add" else "Add ${selected.size}",
                    { onAdd(selected.toList()); onDone() },
                    modifier = Modifier.padding(end = 10.dp), primary = true, enabled = selected.isNotEmpty(),
                )
            }
            TextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                singleLine = true,
                placeholder = { Text("Search songs") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                shape = RoundedCornerShape(16.dp), colors = fieldColors,
            )
            // Artist filter (detected automatically from your songs)
            LazyRow(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Chip("All artists", artist == null) { artist = null } }
                items(artists, key = { it.first.lowercase() }) { (name, list) ->
                    Chip("$name · ${list.size}", artist == name) { artist = if (artist == name) null else name }
                }
            }
            if (state.tags.isNotEmpty()) {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Chip("Any tag", tagFilter == null) { tagFilter = null } }
                    items(state.tags, key = { it.id }) { t ->
                        Chip(t.name, tagFilter == t.id, dot = tagColor(t.name)) { tagFilter = if (tagFilter == t.id) null else t.id }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${shown.size} shown · ${selected.size} selected", fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    val ids = shown.map { it.uri.toString() }.filter { it !in already }
                    if (ids.all { it in selected }) selected.removeAll(ids) else ids.filter { it !in selected }.forEach { selected.add(it) }
                }) { Text("Select all shown", color = Mint, fontWeight = FontWeight.Bold) }
            }
            HorizontalDivider(color = Color(0x14FFFFFF))
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(shown, key = { _, s -> s.id }) { i, song ->
                    val id = song.uri.toString()
                    val inAlready = id in already
                    val checked = inAlready || id in selected
                    SongRow(
                        song, state, Modifier.enter(i),
                        trailing = {
                            Checkbox(
                                checked = checked, enabled = !inAlready,
                                onCheckedChange = { if (it) selected.add(id) else selected.remove(id) },
                                colors = CheckboxDefaults.colors(checkedColor = Mint, checkmarkColor = Ink),
                            )
                        },
                    ) {
                        if (!inAlready) { if (id in selected) selected.remove(id) else selected.add(id) }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

// ---------------------------------------------------------------- Song ⋮ menu

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SongOptionsSheet(song: Song, state: PlayerState, onDismiss: () -> Unit) {
    val id = song.uri.toString()
    var newTag by remember { mutableStateOf(false) }
    var newPlaylist by remember { mutableStateOf(false) }
    val songTags = state.tagsOf(id)

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(song.uri, 56.dp, Modifier.shadow(8.dp, RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(10.dp))
            SheetAction(R.drawable.ic_queue, "Play next") { state.playNext(song); onDismiss() }

            Text("TAGS", fontSize = 12.sp, letterSpacing = 1.3.sp, color = Mint, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 8.dp))
            FlowRow(
                Modifier.padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.tags.forEach { t ->
                    Chip(t.name, t.id in songTags, dot = tagColor(t.name)) { state.toggleSongTag(id, t.id) }
                }
                Chip("+ New tag", false) { newTag = true }
            }

            Text("ADD TO PLAYLIST", fontSize = 12.sp, letterSpacing = 1.3.sp, color = Mint, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp))
            state.playlists.forEach { p ->
                val inIt = id in p.songIds
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !inIt) { state.addToPlaylist(p.id, listOf(id)) }
                        .padding(horizontal = 20.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(p.name, modifier = Modifier.weight(1f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (inIt) Icon(Icons.Filled.Check, contentDescription = "Added", tint = Mint)
                }
            }
            SheetAction(null, "+ New playlist") { newPlaylist = true }
        }
    }

    if (newTag) {
        NameDialog("New tag", "", "Create", "e.g. Rock, Gym, Chill", onDismiss = { newTag = false }) { name ->
            newTag = false
            val t = state.createTag(name)
            if (t.id !in state.tagsOf(id)) state.toggleSongTag(id, t.id)
        }
    }
    if (newPlaylist) {
        NameDialog("New playlist", "", "Create", "Playlist name", onDismiss = { newPlaylist = false }) { name ->
            newPlaylist = false
            val p = state.createPlaylist(name)
            state.addToPlaylist(p.id, listOf(id))
        }
    }
}

@Composable
private fun SheetAction(icon: Int?, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
        }
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (icon == null) Mint else Color.White)
    }
}
