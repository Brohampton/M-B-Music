package com.billy.drivesync

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Share playlists with your friend (and get theirs) through the Drive music folder. */
@Composable
fun SharingScreen(state: PlayerState, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf(prefs.shareStatus ?: "") }
    var inviteEmail by remember { mutableStateOf("") }

    fun syncNow() {
        if (busy) return
        busy = true
        message = "Syncing playlists…"
        scope.launch {
            message = try {
                SyncEngine.syncPlaylists(ctx)
                state.reloadFromDisk()
                prefs.shareStatus ?: "Done"
            } catch (e: SyncEngine.SignInNeeded) {
                "Google needs you to reconnect: open the Drive sync screen and tap “Connect Google Drive”."
            } catch (e: Exception) {
                "Couldn't sync playlists: ${e.message}"
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { if (prefs.folderId != null) syncNow() }
    BackHandler(onBack = onClose)

    Box(Modifier.fillMaxSize().background(Night).clickable(enabled = false) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Text("Playlist sharing", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                if (busy) CircularProgressIndicator(Modifier.padding(end = 16.dp).size(22.dp), strokeWidth = 2.dp, color = Mint)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Text(
                    "Playlists are shared through your Google Drive music folder, so your friend's iPhone and your Samsung see the same playlists.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp,
                )
                if (prefs.folderId == null) {
                    Card {
                        Text("Set up Google Drive sync first.", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Pill("Open Drive sync", { ctx.startActivity(Intent(ctx, SyncActivity::class.java)) }, primary = true)
                    }
                }

                Card {
                    Text(prefs.myName ?: "You", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    prefs.myEmail?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Spacer(Modifier.height(10.dp))
                    ToggleRow("Share all my playlists", "Every playlist you make is shared automatically.", state.shareAll) {
                        state.changeShareAll(it); syncNow()
                    }
                    Text(
                        "Or share them one by one with the Share button on a playlist.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                    )
                }

                SectionLabel("FRIENDS")
                if (state.friends.isEmpty()) {
                    Card {
                        Text("No friends here yet.", fontWeight = FontWeight.Bold)
                        Text(
                            "Once your friend opens Drive Music and syncs, they'll show up here.",
                            fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                state.friends.forEach { f ->
                    Card {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(42.dp).clip(CircleShape).background(tagColor(f.email)),
                                contentAlignment = Alignment.Center,
                            ) { Text(f.name.take(1).uppercase(), fontWeight = FontWeight.ExtraBold, color = Color.White, fontSize = 18.sp) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                Text(
                                    "${f.playlists.size} shared playlist${if (f.playlists.size == 1) "" else "s"}" + if (f.device.isNotEmpty()) " · ${f.device}" else "",
                                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        ToggleRow(
                            "Automatically add their playlists",
                            "Their shared playlists appear in your library and stay exactly in sync. Otherwise, add them one at a time from the Playlists tab.",
                            f.email in state.autoAdd,
                        ) { state.setAutoAdd(f.email, it) }
                    }
                }

                SectionLabel("INVITE A FRIEND")
                Card {
                    Text(
                        "Only needed once, by the person who owns the music folder. Enter your friend's Gmail: they get view access to the music and can share playlists back.",
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    TextField(
                        value = inviteEmail, onValueChange = { inviteEmail = it.trim() },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("friend@gmail.com") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        shape = RoundedCornerShape(14.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color(0x1AFFFFFF), unfocusedContainerColor = Color(0x12FFFFFF),
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    Pill("Invite", {
                        busy = true
                        scope.launch {
                            message = try {
                                SyncEngine.invite(ctx, inviteEmail)
                                "Invited $inviteEmail. On their iPhone they open Drive Music, sign in, and pick your music folder under “Shared with me”."
                            } catch (e: SyncEngine.SignInNeeded) {
                                "Google needs you to reconnect on the Drive sync screen first."
                            } catch (e: Exception) {
                                "Couldn't invite: ${e.message}"
                            }
                            busy = false
                        }
                    }, primary = true, enabled = inviteEmail.contains("@") && !busy)
                }

                if (message.isNotEmpty()) {
                    Text(message, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
                }
                Pill("Sync playlists now", { syncNow() }, enabled = !busy && prefs.folderId != null)
                Spacer(Modifier.height(30.dp))
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0x0FFFFFFF)).padding(16.dp),
    ) { content() }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 12.sp, letterSpacing = 1.3.sp, color = Mint, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 22.dp))
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Text(subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Mint, checkedThumbColor = Ink),
        )
    }
}
