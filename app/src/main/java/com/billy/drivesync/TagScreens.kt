package com.billy.drivesync

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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

@Composable
private fun TagBadge(name: String, size: Dp) {
    val c = tagColor(name)
    Box(
        Modifier.size(size).shadow(8.dp, RoundedCornerShape(size / 4)).clip(RoundedCornerShape(size / 4))
            .background(Brush.linearGradient(listOf(c, c.copy(alpha = 0.55f)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_tag), contentDescription = null, tint = Color.White, modifier = Modifier.size(size / 2.3f))
    }
}

/** Your tags (e.g. Rock, Gym) with how many songs have each. */
@Composable
fun TagsTab(state: PlayerState, bottomPad: Dp, onOpen: (Tag) -> Unit, onCreated: (Tag) -> Unit) {
    var creating by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(bottom = bottomPad)) {
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { Pill("New tag", { creating = true }, primary = true) }
        }
        if (state.tags.isEmpty()) {
            item {
                CenterMessage(
                    "🏷️",
                    "Make tags like “Rock” or “Gym” and put them on songs. Then find those songs here, or filter by tag on the Songs tab and in playlists.\n\nTip: tap ⋮ on any song to tag it.",
                    null, null,
                )
            }
        }
        itemsIndexed(state.tags, key = { _, t -> t.id }) { i, t ->
            val count = state.songsWithTag(t.id, state.songs).size
            Row(
                Modifier.animateItem().enter(i).fillMaxWidth().clickable { onOpen(t) }.padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TagBadge(t.name, 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(countLabel(count), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (creating) {
        NameDialog("New tag", "", "Create", "e.g. Rock, Gym, Chill", onDismiss = { creating = false }) { name ->
            creating = false
            onCreated(state.createTag(name))
        }
    }
}

@Composable
fun TagDetail(tag: Tag, state: PlayerState, bottomPad: Dp, onBack: () -> Unit, onAdd: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var sort by rememberSaveable(tag.id) { mutableStateOf(SortMode.TITLE) }
    val songs = remember(state.songs, state.songTags, sort) { sortSongs(state.songsWithTag(tag.id, state.songs), sort) }

    LazyColumn(contentPadding = PaddingValues(bottom = bottomPad)) {
        item {
            Column(Modifier.fillMaxWidth()) {
                IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.Bottom) {
                    TagBadge(tag.name, 110.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("TAG", fontSize = 12.sp, letterSpacing = 1.4.sp, color = tagColor(tag.name), fontWeight = FontWeight.Bold)
                        Text(tag.name, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(countLabel(songs.size), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item { Pill("Play", { state.playList(songs, -1) }, icon = R.drawable.ic_play, primary = true, enabled = songs.isNotEmpty()) }
                    item { Pill("Shuffle", { state.playList(songs, -1, shuffled = true) }, icon = R.drawable.ic_shuffle, enabled = songs.isNotEmpty()) }
                    item { Pill("+ Tag songs", onAdd) }
                    item { Pill("Rename", { renaming = true }) }
                    item { Pill("Delete tag", { deleting = true }) }
                }
                if (songs.size > 1) SortAndTagBar(state, sort, { sort = it }, null, {}, allowCustom = false, showTags = false)
            }
        }
        if (songs.isEmpty()) item { CenterMessage("🎵", "No songs have this tag yet.", "Tag songs", onAdd) }
        itemsIndexed(songs, key = { _, s -> s.id }) { index, song ->
            SongRow(
                song, state, Modifier.animateItem().enter(index),
                trailing = {
                    IconButton(onClick = { state.removeTagFromSong(tag.id, song.uri.toString()) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove tag from song", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
            ) { state.playList(songs, index) }
        }
    }
    if (renaming) {
        NameDialog("Rename tag", tag.name, "Save", "Tag name", onDismiss = { renaming = false }) { name ->
            renaming = false
            state.renameTag(tag.id, name)
        }
    }
    if (deleting) {
        ConfirmDialog("Delete tag “${tag.name}”?", "The songs stay; only the tag is removed from them.", "Delete",
            onDismiss = { deleting = false }) { deleting = false; state.deleteTag(tag.id); onBack() }
    }
}
