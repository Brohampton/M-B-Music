package com.billy.drivesync

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlinx.coroutines.delay

// ---------------------------------------------------------------- Main screen

private val TABS = listOf("Songs", "Playlists", "Tags", "Artists", "Albums", "Genres", "Languages", "Folders")
private const val TAB_SONGS = 0
private const val TAB_PLAYLISTS = 1
private const val TAB_TAGS = 2
private const val TAB_ARTISTS = 3
private const val TAB_ALBUMS = 4
private const val TAB_GENRES = 5
private const val TAB_LANGUAGES = 6
private const val TAB_FOLDERS = 7

private data class Group(val key: String, val title: String, val subtitle: String, val songs: List<Song>)

@Composable
fun PlayerApp(state: PlayerState, onOpenSync: () -> Unit, onGrantPermission: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(TAB_SONGS) }
    var query by rememberSaveable { mutableStateOf("") }
    var openGroup by remember { mutableStateOf<Group?>(null) }
    var openPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var addingTo by rememberSaveable { mutableStateOf<String?>(null) }
    var openTagId by rememberSaveable { mutableStateOf<String?>(null) }
    var addingToTag by rememberSaveable { mutableStateOf<String?>(null) }
    var songMenuFor by remember { mutableStateOf<Song?>(null) }
    var songSort by rememberSaveable { mutableStateOf(SortMode.TITLE) }
    var songTag by rememberSaveable { mutableStateOf<String?>(null) }
    var showSharing by rememberSaveable { mutableStateOf(false) }
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }

    // Keep progress bars moving while music plays.
    LaunchedEffect(state.isPlaying) {
        while (state.isPlaying) {
            state.refreshPosition()
            delay(500)
        }
    }

    val filtered = remember(state.songs, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) state.songs else state.songs.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q) || it.folder.lowercase().contains(q)
        }
    }

    val overlay = showNowPlaying || addingTo != null || addingToTag != null || showSharing
    BackHandler(enabled = openGroup != null && !overlay) { openGroup = null }
    BackHandler(enabled = openPlaylistId != null && openGroup == null && !overlay) { openPlaylistId = null }
    BackHandler(enabled = openTagId != null && openGroup == null && !overlay) { openTagId = null }

    val artColor by rememberArtColor(state.currentUri, state.title + state.artist)

    CompositionLocalProvider(LocalSongMenu provides { song: Song -> songMenuFor = song }) {
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(0f to artColor.copy(alpha = 0.20f), 0.45f to Night, 1f to Night),
        ),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Title + sync
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Library", fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Color(0x14FFFFFF)).clickable(onClick = onOpenSync),
                    contentAlignment = Alignment.Center,
                ) { Icon(painterResource(R.drawable.ic_sync), contentDescription = "Google Drive sync", tint = Color.White) }
            }
            // Search
            TextField(
                value = query,
                onValueChange = { query = it; openGroup = null },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                singleLine = true,
                placeholder = { Text("Songs, artists, albums") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "Clear") }
                },
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color(0x1AFFFFFF), unfocusedContainerColor = Color(0x12FFFFFF),
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
            )
            // Tabs (animated pills)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(TABS) { i, name ->
                    TabPill(name, selected = tab == i) { tab = i; openGroup = null; openPlaylistId = null; openTagId = null }
                }
            }
            Spacer(Modifier.height(8.dp))

            Box(Modifier.weight(1f).fillMaxWidth()) {
                val bottomPad = if (state.currentId != null) 104.dp else 16.dp
                when {
                    !state.hasPermission && !state.loading -> CenterMessage(
                        "🎧", "Allow music access so the app can show the songs on your phone.", "Allow access", onGrantPermission,
                    )
                    state.loading -> CenterMessage("🎵", "Loading your music…", null, null)
                    state.songs.isEmpty() -> CenterMessage(
                        "🎧", "No songs yet. This app plays the songs in your Google Drive music folder — set up Drive sync, or add songs to the folder on your computer.", "Set up Drive sync", onOpenSync,
                    )
                    openGroup != null -> GroupDetail(openGroup!!, tab, state, bottomPad) { openGroup = null }
                    tab == TAB_SONGS -> {
                        val shown = remember(filtered, songSort, songTag, state.songTags) {
                            val f = if (songTag == null) filtered else filtered.filter { songTag in state.tagsOf(it.uri.toString()) }
                            sortSongs(f, songSort)
                        }
                        SongsTab(
                            shown, state, showRecent = query.isBlank() && songTag == null, bottomPad = bottomPad,
                            header = { SortAndTagBar(state, songSort, { songSort = it }, songTag, { songTag = it }, allowCustom = false) },
                        )
                    }
                    tab == TAB_PLAYLISTS -> {
                        val pl = state.playlists.firstOrNull { it.id == openPlaylistId }
                        if (pl == null) {
                            PlaylistsTab(
                                state, bottomPad, onOpen = { openPlaylistId = it.id },
                                onCreated = { openPlaylistId = it.id; addingTo = it.id },
                                onSharing = { showSharing = true },
                            )
                        } else {
                            PlaylistDetail(pl, state, bottomPad, onBack = { openPlaylistId = null }, onAdd = { addingTo = pl.id })
                        }
                    }
                    tab == TAB_TAGS -> {
                        val t = state.tags.firstOrNull { it.id == openTagId }
                        if (t == null) TagsTab(state, bottomPad, onOpen = { openTagId = it.id }, onCreated = { openTagId = it.id; addingToTag = it.id })
                        else TagDetail(t, state, bottomPad, onBack = { openTagId = null }, onAdd = { addingToTag = t.id })
                    }
                    tab == TAB_ARTISTS || tab == TAB_ALBUMS -> GroupGrid(groupsFor(tab, filtered), round = tab == TAB_ARTISTS, bottomPad) { openGroup = it }
                    else -> GroupList(groupsFor(tab, filtered), tab, bottomPad) { openGroup = it }
                }

                // Floating mini player
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.currentId != null,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically(spring(dampingRatio = 0.7f)) { it * 2 } + fadeIn(),
                    exit = slideOutVertically { it * 2 } + fadeOut(),
                ) {
                    MiniPlayer(state, artColor) { showNowPlaying = true }
                }
            }
        }

        val adding = state.playlists.firstOrNull { it.id == addingTo }
        AnimatedVisibility(
            visible = adding != null,
            enter = slideInVertically(tween(380)) { it } + fadeIn(),
            exit = slideOutVertically(tween(300)) { it } + fadeOut(),
        ) {
            if (adding != null) {
                AddSongsScreen(
                    "Add songs", "to ${adding.name}", adding.songIds.toSet(), state,
                    onAdd = { state.addToPlaylist(adding.id, it) },
                ) { addingTo = null }
            }
        }

        val taggingWith = state.tags.firstOrNull { it.id == addingToTag }
        AnimatedVisibility(
            visible = taggingWith != null,
            enter = slideInVertically(tween(380)) { it } + fadeIn(),
            exit = slideOutVertically(tween(300)) { it } + fadeOut(),
        ) {
            if (taggingWith != null) {
                AddSongsScreen(
                    "Tag songs", "as “${taggingWith.name}”",
                    state.songsWithTag(taggingWith.id, state.songs).map { it.uri.toString() }.toSet(), state,
                    onAdd = { state.addTagToSongs(taggingWith.id, it) },
                ) { addingToTag = null }
            }
        }

        AnimatedVisibility(
            visible = showSharing,
            enter = slideInVertically(tween(380)) { it } + fadeIn(),
            exit = slideOutVertically(tween(300)) { it } + fadeOut(),
        ) {
            SharingScreen(state) { showSharing = false }
        }

        AnimatedVisibility(
            visible = showNowPlaying && state.currentId != null,
            enter = slideInVertically(tween(420)) { it } + fadeIn(tween(300)),
            exit = slideOutVertically(tween(320)) { it } + fadeOut(tween(250)),
        ) {
            NowPlaying(state, artColor) { showNowPlaying = false }
        }

        songMenuFor?.let { song -> SongOptionsSheet(song, state) { songMenuFor = null } }
    }
    }
}

@Composable
private fun TabPill(text: String, selected: Boolean, onClick: () -> Unit) {
    val textColor by animateColorAsState(if (selected) Ink else Color(0xFF9AA5B1), label = "tabText")
    val scale by animateFloatAsState(if (selected) 1f else 0.96f, spring(dampingRatio = 0.5f), label = "tabScale")
    Box(
        Modifier.scale(scale).clip(RoundedCornerShape(20.dp))
            .then(if (selected) Modifier.background(BrandGradient) else Modifier.background(Color(0x12FFFFFF)))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) { Text(text, color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
}

/** Artist → songs. A song with featured artists appears under each of them. */
fun artistGroups(songs: List<Song>): List<Pair<String, List<Song>>> {
    val names = LinkedHashMap<String, String>()
    val map = LinkedHashMap<String, MutableList<Song>>()
    for (s in songs) for (a in s.artists) {
        val k = a.lowercase()
        names.getOrPut(k) { a }
        map.getOrPut(k) { ArrayList() }.add(s)
    }
    return map.map { (k, list) -> names.getValue(k) to list.toList() }.sortedBy { it.first.lowercase() }
}

private fun groupsFor(tab: Int, songs: List<Song>): List<Group> {
    if (tab == TAB_ARTISTS) {
        return artistGroups(songs).map { (name, list) -> Group("a:" + name.lowercase(), name, countLabel(list.size), list) }
    }
    if (tab == TAB_GENRES) {
        // Genres sorted automatically, with love songs as their own group at the top
        val love = songs.filter { it.isLove }
        val byGenre = songs.groupBy { it.autoGenre }
            .map { (k, list) -> Group("g:$k", k, countLabel(list.size), list) }
            .sortedWith(compareBy({ it.title == "Other" }, { it.title.lowercase() }))
        return (if (love.isNotEmpty()) listOf(Group("g:love", SmartSort.LOVE, countLabel(love.size), love)) else emptyList()) + byGenre
    }
    if (tab == TAB_LANGUAGES) {
        return songs.groupBy { it.language }
            .map { (k, list) -> Group("l:$k", k, countLabel(list.size), list) }
            .sortedWith(compareBy({ it.title == "Other" }, { -it.songs.size }))
    }
    val grouped: Map<String, List<Song>> = when (tab) {
        TAB_ALBUMS -> songs.groupBy { "${it.albumId}" }
        else -> songs.groupBy { it.folder }
    }
    return grouped.map { (key, list) ->
        val first = list.first()
        when (tab) {
            TAB_ALBUMS -> Group(key, first.album, first.artist, list)
            else -> {
                // Show Drive folder names, e.g. "Русские", rather than the phone's Music/DriveSync/... path
                val sub = key.removePrefix(MediaFiles.ROOT.trimEnd('/')).trim('/')
                Group(
                    key, if (sub.isEmpty()) "Top of your Drive folder" else sub.substringAfterLast('/'),
                    (if (sub.isEmpty()) "Music Sync" else sub) + " · " + countLabel(list.size), list,
                )
            }
        }
    }.sortedBy { it.title.lowercase() }
}

@Composable
fun CenterMessage(emoji: String, text: String, button: String?, onClick: (() -> Unit)?) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(emoji, fontSize = 48.sp)
        Spacer(Modifier.height(10.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (button != null && onClick != null) {
            Spacer(Modifier.height(18.dp))
            Pill(button, onClick, primary = true)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 18.dp, top = 12.dp, bottom = 10.dp))
}

@Composable
private fun SongsTab(songs: List<Song>, state: PlayerState, showRecent: Boolean, bottomPad: Dp, header: @Composable () -> Unit = {}) {
    val recent = remember(state.songs) { state.songs.sortedByDescending { it.dateAdded }.take(12) }
    LazyColumn(contentPadding = PaddingValues(bottom = bottomPad)) {
        if (showRecent && state.songs.size > 4) {
            item { SectionTitle("Recently added") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(recent, key = { _, s -> s.id }) { i, s ->
                        Column(Modifier.width(142.dp).enter(i).clip(RoundedCornerShape(16.dp)).clickable { state.playList(recent, i) }) {
                            Artwork(
                                s.uri, null,
                                Modifier.fillMaxWidth().aspectRatio(1f).shadow(14.dp, RoundedCornerShape(16.dp)),
                                corner = 16.dp,
                            )
                            Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                            Text(s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item { SectionTitle("All songs") }
        }
        item { header() }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill("Shuffle all", { state.playList(songs, 0, shuffled = true) }, icon = R.drawable.ic_shuffle, primary = true, enabled = songs.isNotEmpty())
                Spacer(Modifier.width(12.dp))
                Text(countLabel(songs.size), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        itemsIndexed(songs, key = { _, s -> s.id }) { index, song ->
            SongRow(song, state, Modifier.enter(index)) { state.playList(songs, index) }
        }
    }
}

@Composable
fun SongRow(
    song: Song,
    state: PlayerState,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val isCurrent = song.uri.toString() == state.currentId
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(song.uri, 50.dp, Modifier.shadow(6.dp, RoundedCornerShape(10.dp)))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp,
                color = if (isCurrent) Mint else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
            )
            Text(
                song.artist + " · " + song.album, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (isCurrent) {
            Spacer(Modifier.width(8.dp))
            EqBars(state.isPlaying)
        }
        Spacer(Modifier.width(8.dp))
        if (trailing != null) trailing()
        else {
            Text(formatTime(song.durationMs), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val openMenu = LocalSongMenu.current
            IconButton(onClick = { openMenu(song) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More options", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun GroupGrid(groups: List<Group>, round: Boolean, bottomPad: Dp, onOpen: (Group) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(if (round) 3 else 2),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottomPad),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        items(groups.size, key = { groups[it].key }) { i ->
            val g = groups[i]
            Column(
                Modifier.enter(i).clip(RoundedCornerShape(16.dp)).clickable { onOpen(g) },
                horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                Artwork(
                    g.songs.first().uri, null,
                    Modifier.fillMaxWidth().aspectRatio(1f).shadow(14.dp, if (round) CircleShape else RoundedCornerShape(16.dp)),
                    corner = 16.dp, round = round,
                )
                Text(
                    g.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
                    textAlign = if (round) TextAlign.Center else TextAlign.Start, modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    g.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = if (round) TextAlign.Center else TextAlign.Start,
                )
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(1.dp)) }
    }
}

@Composable
private fun GroupList(groups: List<Group>, tab: Int, bottomPad: Dp, onOpen: (Group) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(bottom = bottomPad)) {
        itemsIndexed(groups, key = { _, g -> g.key }) { i, g ->
            Row(
                Modifier.enter(i).fillMaxWidth().clickable { onOpen(g) }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tab == TAB_FOLDERS) {
                    Box(
                        Modifier.size(50.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E2A26)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(painterResource(R.drawable.ic_folder), contentDescription = null, tint = Mint) }
                } else {
                    Artwork(g.songs.first().uri, 50.dp)
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(g.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                    Text(g.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun GroupDetail(group: Group, tab: Int, state: PlayerState, bottomPad: Dp, onBack: () -> Unit) {
    LazyColumn(contentPadding = PaddingValues(bottom = bottomPad)) {
        item {
            Column(Modifier.fillMaxWidth()) {
                IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.Bottom) {
                    val round = tab == TAB_ARTISTS
                    Artwork(
                        group.songs.first().uri, 120.dp,
                        Modifier.shadow(20.dp, if (round) CircleShape else RoundedCornerShape(16.dp)),
                        corner = 16.dp, round = round,
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(group.title, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 30.sp)
                        Text(
                            if (tab == TAB_ALBUMS) group.subtitle + " · " + countLabel(group.songs.size) else group.subtitle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                Row(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp)) {
                    Pill("Play", { state.playList(group.songs, 0) }, icon = R.drawable.ic_play, primary = true)
                    Spacer(Modifier.width(10.dp))
                    Pill("Shuffle", { state.playList(group.songs, 0, shuffled = true) }, icon = R.drawable.ic_shuffle)
                }
            }
        }
        itemsIndexed(group.songs, key = { _, s -> s.id }) { index, song ->
            SongRow(song, state, Modifier.enter(index)) { state.playList(group.songs, index) }
        }
    }
}

// ---------------------------------------------------------------- Mini player

@Composable
private fun MiniPlayer(state: PlayerState, artColor: Color, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .fillMaxWidth()
            .shadow(18.dp, shape)
            .clip(shape)
            .background(Panel)
            .background(Brush.horizontalGradient(listOf(artColor.copy(alpha = 0.38f), artColor.copy(alpha = 0.10f))))
            .border(1.dp, Color(0x1AFFFFFF), shape)
            .clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 9.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Crossfade(targetState = state.currentUri, animationSpec = tween(400), label = "miniArt") { uri ->
                Artwork(uri, 46.dp)
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text(state.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = Color(0xB3FFFFFF))
            }
            IconButton(onClick = { state.previous() }) { Icon(painterResource(R.drawable.ic_prev), contentDescription = "Previous", tint = Color.White) }
            IconButton(onClick = { state.togglePlay() }) { PlayPauseIcon(state.isPlaying, Color.White, 30) }
            IconButton(onClick = { state.next() }) { Icon(painterResource(R.drawable.ic_next), contentDescription = "Next", tint = Color.White) }
        }
        val progress = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
        Box(
            Modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp).fillMaxWidth().height(2.dp)
                .clip(RoundedCornerShape(1.dp)).background(Color(0x1FFFFFFF)),
        ) {
            Box(Modifier.fillMaxWidth(progress).height(2.dp).background(Color.White))
        }
    }
}

@Composable
private fun PlayPauseIcon(playing: Boolean, tint: Color, sizeDp: Int) {
    AnimatedContent(
        targetState = playing,
        transitionSpec = { (scaleIn(spring(dampingRatio = 0.5f)) + fadeIn()) togetherWith (scaleOut() + fadeOut()) },
        label = "playPause",
    ) { p ->
        Icon(
            painterResource(if (p) R.drawable.ic_pause else R.drawable.ic_play),
            contentDescription = if (p) "Pause" else "Play", tint = tint, modifier = Modifier.size(sizeDp.dp),
        )
    }
}

// ---------------------------------------------------------------- Now playing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NowPlaying(state: PlayerState, artColor: Color, onClose: () -> Unit) {
    var showQueue by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1f else 0.84f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow),
        label = "artScale",
    )

    BackHandler(onBack = onClose)

    Box(Modifier.fillMaxSize().background(Color.Black).clickable(enabled = false) {}) {
        // Blurred album art behind everything (Android 12+), tinted with the art colour
        if (Build.VERSION.SDK_INT >= 31) {
            Crossfade(targetState = state.currentUri, animationSpec = tween(800), label = "bg") { uri ->
                Artwork(uri, null, Modifier.fillMaxSize().scale(1.4f).blur(80.dp), corner = 0.dp)
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to artColor.copy(alpha = 0.55f),
                    0.45f to Color.Black.copy(alpha = 0.45f),
                    1f to Color.Black.copy(alpha = 0.9f),
                ),
            ),
        )

        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(30.dp))
                }
                Text(
                    "NOW PLAYING", fontSize = 12.sp, letterSpacing = 1.5.sp, color = Color(0xBFFFFFFF),
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { showQueue = true }) { Icon(painterResource(R.drawable.ic_queue), contentDescription = "Queue", tint = Color.White) }
            }

            Spacer(Modifier.weight(0.6f))
            Crossfade(targetState = state.currentUri, animationSpec = tween(450), label = "art") { uri ->
                Artwork(
                    uri, null,
                    Modifier.fillMaxWidth().aspectRatio(1f).scale(artScale).shadow(36.dp, RoundedCornerShape(20.dp)),
                    corner = 20.dp,
                )
            }
            Spacer(Modifier.height(30.dp))

            AnimatedContent(
                targetState = state.title to state.artist,
                transitionSpec = { (slideInVertically { it / 3 } + fadeIn()) togetherWith (slideOutVertically { -it / 3 } + fadeOut()) },
                label = "titles",
            ) { (title, artist) ->
                Column(Modifier.fillMaxWidth()) {
                    Text(title, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(artist, fontSize = 18.sp, color = Color(0xB3FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Spacer(Modifier.height(14.dp))
            val duration = state.durationMs.coerceAtLeast(1L).toFloat()
            Slider(
                value = if (dragging) dragValue else state.positionMs.toFloat().coerceIn(0f, duration),
                onValueChange = { dragging = true; dragValue = it },
                onValueChangeFinished = { state.seekTo(dragValue.toLong()); dragging = false },
                valueRange = 0f..duration,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x38FFFFFF)),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime(if (dragging) dragValue.toLong() else state.positionMs), fontSize = 13.sp, color = Color(0xA6FFFFFF))
                Spacer(Modifier.weight(1f))
                Text(formatTime(state.durationMs), fontSize = 13.sp, color = Color(0xA6FFFFFF))
            }

            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                ToggleButton(R.drawable.ic_shuffle, "Shuffle", on = state.shuffle) { state.toggleShuffle() }
                IconButton(onClick = { state.previous() }, modifier = Modifier.size(60.dp)) {
                    Icon(painterResource(R.drawable.ic_prev), contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(40.dp))
                }
                val bounce by animateFloatAsState(if (state.isPlaying) 1f else 1.06f, spring(dampingRatio = 0.4f), label = "playBtn")
                Box(
                    Modifier.size(80.dp).scale(bounce).shadow(20.dp, CircleShape).clip(CircleShape).background(Color.White)
                        .clickable { state.togglePlay() },
                    contentAlignment = Alignment.Center,
                ) { PlayPauseIcon(state.isPlaying, Night, 42) }
                IconButton(onClick = { state.next() }, modifier = Modifier.size(60.dp)) {
                    Icon(painterResource(R.drawable.ic_next), contentDescription = "Next", tint = Color.White, modifier = Modifier.size(40.dp))
                }
                ToggleButton(
                    if (state.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                    "Repeat", on = state.repeatMode != Player.REPEAT_MODE_OFF,
                ) { state.cycleRepeat() }
            }

            Spacer(Modifier.height(20.dp))
            val sleepLeft = if (state.sleepAt > 0) state.sleepAt - System.currentTimeMillis() else 0L
            Row(
                Modifier.clip(RoundedCornerShape(22.dp)).background(Color(0x1FFFFFFF)).clickable { showSleep = true }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_timer), contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (sleepLeft > 0) "Sleep in ${formatTime(sleepLeft)}" else "Sleep timer", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.weight(0.4f))
        }
    }

    if (showSleep) {
        val options = listOf(0 to "Off", 15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour", 90 to "1½ hours", 120 to "2 hours")
        AlertDialog(
            onDismissRequest = { showSleep = false },
            title = { Text("Stop music after…") },
            text = {
                Column {
                    options.forEach { (minutes, label) ->
                        Text(
                            label,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { state.setSleepTimer(minutes); showSleep = false }
                                .padding(vertical = 12.dp, horizontal = 6.dp),
                            fontSize = 17.sp,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSleep = false }) { Text("Cancel") } },
            containerColor = Panel,
        )
    }

    if (showQueue) {
        ModalBottomSheet(onDismissRequest = { showQueue = false }, containerColor = Panel) {
            Text("Up next", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = (state.currentIndex - 2).coerceAtLeast(0))
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().height(480.dp)) {
                itemsIndexed(state.queue, key = { i, _ -> i }) { _, entry ->
                    val current = entry.index == state.currentIndex
                    Row(
                        Modifier.fillMaxWidth().clickable { state.jumpTo(entry.index) }.padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (current) Mint else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                            )
                            Text(entry.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (current) EqBars(state.isPlaying)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleButton(icon: Int, label: String, on: Boolean, onClick: () -> Unit) {
    val tint by animateColorAsState(if (on) Color.White else Color(0x8CFFFFFF), label = "toggle")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick) { Icon(painterResource(icon), contentDescription = label, tint = tint) }
        Box(Modifier.size(4.dp).clip(CircleShape).background(if (on) Color.White else Color.Transparent))
    }
}
