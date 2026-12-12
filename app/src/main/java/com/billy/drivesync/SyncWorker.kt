package com.billy.drivesync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/** Runs a sync in the background, scheduled by WorkManager. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val prefs = Prefs(applicationContext)
        val folderId = prefs.folderId ?: return Result.success()
        return try {
            SyncEngine.run(applicationContext, folderId, { isStopped }) { text ->
                // Keeps long downloads alive. Newer Android sometimes refuses this from the
                // background; then we just carry on and resume next time if we get cut off.
                try {
                    setForeground(Notifier.foregroundInfo(applicationContext, text))
                } catch (e: Exception) {
                }
            }
            Result.success()
        } catch (e: SyncEngine.SignInNeeded) {
            prefs.connected = false
            prefs.log("Google sign-in expired. Open the app and tap Connect Google Drive.")
            Notifier.signInNeeded(applicationContext)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            prefs.log("Sync failed: ${e.message}")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        } finally {
            Notifier.clearProgress(applicationContext)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        Notifier.foregroundInfo(applicationContext, "Checking Google Drive…")
}
