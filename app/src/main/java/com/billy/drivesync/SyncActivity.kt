package com.billy.drivesync

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkManager
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SyncActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_REVIEW = "review"
        private val INTERVALS = intArrayOf(1, 3, 6, 12, 24)
    }

    private lateinit var prefs: Prefs
    private lateinit var tvAccount: TextView
    private lateinit var tvFolder: TextView
    private lateinit var tvSaveTo: TextView
    private lateinit var tvLast: TextView
    private lateinit var tvLog: TextView
    private lateinit var rowRunning: View
    private lateinit var btnConnect: Button
    private lateinit var btnFolder: Button
    private lateinit var btnSyncNow: Button
    private lateinit var btnReview: Button
    private lateinit var btnInterval: Button
    private lateinit var btnBattery: Button
    private lateinit var btnRestore: Button
    private lateinit var swCharging: MaterialSwitch

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private val consentLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
            try {
                val result = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(res.data)
                if (result.accessToken != null) onConnected() else toast("Google didn't grant access")
            } catch (e: Exception) {
                toast("Sign-in cancelled")
            }
        }

    private val deleteLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        prefs = Prefs(this)
        Notifier.channels(this)

        tvAccount = findViewById(R.id.tvAccount)
        tvFolder = findViewById(R.id.tvFolder)
        tvSaveTo = findViewById(R.id.tvSaveTo)
        tvLast = findViewById(R.id.tvLast)
        tvLog = findViewById(R.id.tvLog)
        rowRunning = findViewById(R.id.rowRunning)
        btnConnect = findViewById(R.id.btnConnect)
        btnFolder = findViewById(R.id.btnFolder)
        btnSyncNow = findViewById(R.id.btnSyncNow)
        btnReview = findViewById(R.id.btnReview)
        btnInterval = findViewById(R.id.btnInterval)
        btnBattery = findViewById(R.id.btnBattery)
        btnRestore = findViewById(R.id.btnRestore)
        swCharging = findViewById(R.id.swCharging)

        btnConnect.setOnClickListener { connect() }
        btnFolder.setOnClickListener {
            if (!prefs.connected) connect() else browseFolder("root", listOf("root" to "My Drive"))
        }
        btnSyncNow.setOnClickListener {
            if (prefs.folderId == null) {
                toast("Choose a Drive folder first")
            } else {
                Scheduler.syncNow(this)
                toast("Sync started")
            }
        }
        btnReview.setOnClickListener { showReview() }
        btnInterval.setOnClickListener { chooseInterval() }
        btnBattery.setOnClickListener { requestBatteryExemption() }
        btnRestore.setOnClickListener { restoreExcluded() }

        swCharging.isChecked = prefs.chargingOnly
        swCharging.setOnCheckedChangeListener { _, checked ->
            prefs.chargingOnly = checked
            Scheduler.schedule(this)
        }

        val wm = WorkManager.getInstance(this)
        wm.getWorkInfosForUniqueWorkLiveData(Scheduler.NOW).observe(this) { refresh() }
        wm.getWorkInfosForUniqueWorkLiveData(Scheduler.PERIODIC).observe(this) { refresh() }

        askPermissions()
        Scheduler.schedule(this)
        if (intent?.getBooleanExtra(EXTRA_REVIEW, false) == true) showReview()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_REVIEW, false)) showReview()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    // ---------- Screen state ----------

    private fun refresh() {
        lifecycleScope.launch {
            val counts = withContext(Dispatchers.IO) {
                val s = SyncState.load(this@SyncActivity)
                Triple(
                    s.entries.values.count { it.pendingRemoval },
                    s.entries.values.count { it.excluded },
                    Scheduler.isRunning(this@SyncActivity),
                )
            }
            val (pending, excluded, running) = counts

            tvAccount.text = if (prefs.connected) "Google Drive: connected ✓" else "Google Drive: not connected"
            btnConnect.text = if (prefs.connected) "Reconnect Google Drive" else "Connect Google Drive"
            tvFolder.text = "Drive folder: " + (prefs.folderName ?: "none chosen yet")
            tvSaveTo.text = "Songs are saved to: Internal storage/${MediaFiles.ROOT}"
            tvLast.text = if (prefs.lastSync == 0L) "Not synced yet" else
                "Last sync " + DateUtils.getRelativeTimeSpanString(prefs.lastSync) + ": " + (prefs.lastSummary ?: "")
            rowRunning.visibility = if (running) View.VISIBLE else View.GONE
            btnSyncNow.isEnabled = !running

            btnReview.visibility = if (pending > 0) View.VISIBLE else View.GONE
            btnReview.text = "Review $pending song${if (pending == 1) "" else "s"} removed from Drive"

            btnRestore.visibility = if (excluded > 0) View.VISIBLE else View.GONE
            btnRestore.text = "Re-download $excluded song${if (excluded == 1) "" else "s"} I deleted on the phone"

            btnInterval.text = "Check for new songs every ${prefs.intervalHours} hour${if (prefs.intervalHours == 1) "" else "s"}"

            val pm: PowerManager? = getSystemService(PowerManager::class.java)
            val exempt = pm?.isIgnoringBatteryOptimizations(packageName) == true
            btnBattery.visibility = if (exempt) View.GONE else View.VISIBLE

            tvLog.text = prefs.logText.ifEmpty { "Nothing yet." }
        }
    }

    // ---------- Google sign-in ----------

    private fun connect() {
        lifecycleScope.launch {
            try {
                val result = DriveAuth.authorize(this@SyncActivity)
                val pi = result.pendingIntent
                if (result.hasResolution() && pi != null) {
                    consentLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                } else {
                    onConnected()
                }
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                prefs.log("Connect failed: $msg")
                val hint = if (msg.startsWith("10:")) {
                    "\n\nError 10 means Google doesn't recognise this app. Check the Android OAuth client's package name (com.billy.drivesync) and SHA-1 in Google Cloud."
                } else ""
                MaterialAlertDialogBuilder(this@SyncActivity)
                    .setTitle("Couldn't connect to Google Drive")
                    .setMessage(msg + hint)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun onConnected() {
        prefs.connected = true
        prefs.log("Connected to Google Drive")
        refresh()
        if (prefs.folderId == null) browseFolder("root", listOf("root" to "My Drive"))
    }

    private suspend fun tokenOrNull(): String? {
        val token = runCatching { DriveAuth.silentToken(this) }.getOrNull()
        if (token == null) {
            prefs.connected = false
            toast("Please connect Google Drive first")
            refresh()
        }
        return token
    }

    // ---------- Folder picker ----------

    /** trail = list of (folderId, folderName) from My Drive down to the folder being shown. */
    private fun browseFolder(folderId: String, trail: List<Pair<String, String>>, retried: Boolean = false) {
        lifecycleScope.launch {
            val token = tokenOrNull() ?: return@launch
            val folders = try {
                withContext(Dispatchers.IO) { DriveApi.listChildren(token, folderId, foldersOnly = true) }
            } catch (e: AuthExpiredException) {
                DriveAuth.invalidate(this@SyncActivity, token)
                if (!retried) browseFolder(folderId, trail, retried = true) else toast("Please reconnect Google Drive")
                return@launch
            } catch (e: Exception) {
                toast("Couldn't load folders: ${e.message}")
                return@launch
            }

            val path = trail.joinToString(" / ") { it.second }
            val atRoot = folderId == "root"
            val builder = MaterialAlertDialogBuilder(this@SyncActivity).setTitle(path)
            if (folders.isEmpty()) {
                builder.setMessage(if (atRoot) "No folders in My Drive yet. Create one (e.g. \"Music Sync\") on your computer first." else "No subfolders here.")
            } else {
                builder.setItems(folders.map { "📁  ${it.name}" }.toTypedArray()) { _, which ->
                    val f = folders[which]
                    browseFolder(f.id, trail + (f.id to f.name))
                }
            }
            if (!atRoot) {
                builder.setPositiveButton("Sync this folder") { _, _ -> chooseFolder(folderId, path) }
                builder.setNeutralButton("Back") { _, _ -> browseFolder(trail[trail.size - 2].first, trail.dropLast(1)) }
            }
            builder.setNegativeButton("Cancel", null).show()
        }
    }

    private fun chooseFolder(folderId: String, path: String) {
        val changed = prefs.folderId != null && prefs.folderId != folderId
        prefs.folderId = folderId
        prefs.folderName = path
        prefs.log("Syncing folder: $path")
        Scheduler.schedule(this)
        Scheduler.syncNow(this)
        if (changed) toast("Folder changed. Songs from the old folder will show up for review.")
        refresh()
    }

    // ---------- Settings ----------

    private fun chooseInterval() {
        val labels = INTERVALS.map { "Every $it hour${if (it == 1) "" else "s"}" }.toTypedArray()
        val current = INTERVALS.indexOf(prefs.intervalHours).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Check for new songs")
            .setSingleChoiceItems(labels, current) { dialog, which ->
                prefs.intervalHours = INTERVALS[which]
                Scheduler.schedule(this)
                refresh()
                dialog.dismiss()
            }
            .show()
    }

    private fun requestBatteryExemption() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
            )
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun askPermissions() {
        val wanted = if (Build.VERSION.SDK_INT >= 33) {
            listOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    // ---------- Songs removed from Drive ----------

    private fun showReview() {
        lifecycleScope.launch {
            val pending = withContext(Dispatchers.IO) {
                SyncState.load(this@SyncActivity).entries.filterValues { it.pendingRemoval }
            }
            if (pending.isEmpty()) {
                refresh()
                return@launch
            }
            val ids = pending.keys.toList()
            val labels = ids.map { id ->
                val e = pending.getValue(id)
                e.relPath.removePrefix(MediaFiles.ROOT) + e.name
            }.toTypedArray()
            val checked = BooleanArray(ids.size) { true }

            MaterialAlertDialogBuilder(this@SyncActivity)
                .setTitle("Removed from your Drive folder. Delete from phone too?")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                .setPositiveButton("Delete checked") { _, _ -> applyReview(ids, checked) }
                .setNegativeButton("Keep all") { _, _ -> applyReview(ids, BooleanArray(ids.size)) }
                .setNeutralButton("Decide later", null)
                .show()
        }
    }

    /** Checked songs get deleted from the phone; unchecked ones stay and won't be asked about again. */
    private fun applyReview(ids: List<String>, delete: BooleanArray) {
        lifecycleScope.launch {
            if (SyncEngine.mutex.isLocked) toast("Finishing the current sync first…")
            val needsPermission = ArrayList<Uri>()
            var deleted = 0
            var kept = 0
            SyncEngine.mutex.withLock {
                withContext(Dispatchers.IO) {
                    val state = SyncState.load(this@SyncActivity)
                    ids.forEachIndexed { i, id ->
                        val e = state.entries[id] ?: return@forEachIndexed
                        if (!e.pendingRemoval) return@forEachIndexed
                        if (delete[i]) {
                            val uri = Uri.parse(e.uri)
                            if (MediaFiles.delete(contentResolver, uri)) {
                                deleted++
                            } else if (MediaFiles.exists(contentResolver, uri)) {
                                needsPermission += uri
                            }
                        } else {
                            kept++
                        }
                        state.entries.remove(id)
                    }
                    state.save()
                }
            }
            Notifier.cancelRemovals(this@SyncActivity)
            if (needsPermission.isNotEmpty()) {
                // Files this app didn't create itself (e.g. after a reinstall): Android asks you to confirm.
                val pi = MediaStore.createDeleteRequest(contentResolver, needsPermission)
                deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            }
            prefs.log("Review: deleted ${deleted + needsPermission.size}, kept $kept")
            refresh()
        }
    }

    private fun restoreExcluded() {
        lifecycleScope.launch {
            SyncEngine.mutex.withLock {
                withContext(Dispatchers.IO) {
                    val state = SyncState.load(this@SyncActivity)
                    state.entries.entries.removeAll { it.value.excluded }
                    state.save()
                }
            }
            prefs.log("Will re-download songs deleted on the phone")
            Scheduler.syncNow(this@SyncActivity)
            refresh()
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
