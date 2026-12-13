package com.billy.drivesync

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.session.MediaController
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class PlayerActivity : ComponentActivity() {

    private lateinit var state: PlayerState
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var reloadJob: Job? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { reload() }

    /** Reload the library when songs are added/removed (e.g. by Drive sync). */
    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = scheduleReload()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Always-dark look: light status/navigation bar icons over our dark screens.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        Notifier.channels(this)
        state = PlayerState(applicationContext)

        setContent {
            DriveMusicTheme {
                PlayerApp(
                    state = state,
                    onOpenSync = { startActivity(Intent(this, SyncActivity::class.java)) },
                    onGrantPermission = { askPermissions() },
                )
            }
        }

        // After a background sync, pick up changed playlists (e.g. ones a friend shared).
        val wm = WorkManager.getInstance(this)
        listOf(Scheduler.NOW, Scheduler.PERIODIC).forEach { name ->
            wm.getWorkInfosForUniqueWorkLiveData(name).observe(this) { infos ->
                if (infos.any { it.state.isFinished || it.state == WorkInfo.State.ENQUEUED }) state.reloadFromDisk()
            }
        }

        contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, mediaObserver)
        askPermissions()
        reload()
        Scheduler.schedule(this)
    }

    override fun onResume() {
        super.onResume()
        state.reloadFromDisk()
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            runCatching { future.get() }.getOrNull()?.let { state.attach(it) }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        state.detach()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(mediaObserver)
        super.onDestroy()
    }

    private fun hasAudioPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
                   else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
    }

    private fun askPermissions() {
        val wanted = if (Build.VERSION.SDK_INT >= 33) {
            listOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    private fun scheduleReload() {
        reloadJob?.cancel()
        reloadJob = lifecycleScope.launch {
            delay(1500)
            reload()
        }
    }

    private var genreJob: Job? = null

    /** In the background, look up genres for artists we haven't seen (Apple's public catalog), then re-sort. */
    private fun learnGenres() {
        if (genreJob?.isActive == true) return
        val artists = state.songs.flatMap { it.artists }.toSet()
        genreJob = lifecycleScope.launch {
            if (SmartSort.learnArtistGenres(this@PlayerActivity, artists)) {
                state.songs = Library.load(this@PlayerActivity)
            }
        }
    }

    private fun reload() {
        lifecycleScope.launch {
            state.hasPermission = hasAudioPermission()
            if (!state.hasPermission) {
                state.loading = false
                return@launch
            }
            state.songs = Library.load(this@PlayerActivity)
            state.loading = false
            learnGenres()
        }
    }
}
