package com.billy.drivesync

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo

object Notifier {
    private const val CH_SYNC = "sync"
    private const val CH_ALERT = "alerts"
    const val PROGRESS_ID = 1
    private const val REMOVALS_ID = 2
    private const val SIGN_IN_ID = 3
    private const val NEW_SONGS_ID = 4

    fun channels(ctx: Context) {
        val nm = NotificationManagerCompat.from(ctx)
        nm.createNotificationChannel(NotificationChannel(CH_SYNC, "Sync progress", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Sync alerts", NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** review/sign-in alerts open the Sync screen; everything else opens the player. */
    private fun openApp(ctx: Context, review: Boolean, syncScreen: Boolean = review): PendingIntent {
        val target = if (syncScreen) SyncActivity::class.java else PlayerActivity::class.java
        val intent = Intent(ctx, target)
            .putExtra(SyncActivity.EXTRA_REVIEW, review)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val code = (if (review) 1 else 0) + (if (syncScreen) 2 else 0)
        return PendingIntent.getActivity(
            ctx, code, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun post(ctx: Context, id: Int, n: Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(ctx).notify(id, n)
    }

    private fun progressNotification(ctx: Context, text: String, done: Int, total: Int): Notification {
        channels(ctx)
        return NotificationCompat.Builder(ctx, CH_SYNC)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Syncing music from Google Drive")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(total, done, total == 0)
            .setContentIntent(openApp(ctx, review = false, syncScreen = true))
            .build()
    }

    fun foregroundInfo(ctx: Context, text: String) =
        ForegroundInfo(PROGRESS_ID, progressNotification(ctx, text, 0, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    fun progress(ctx: Context, index: Int, total: Int, songName: String) =
        post(ctx, PROGRESS_ID, progressNotification(ctx, "${index + 1} of $total · $songName", index, total))

    fun clearProgress(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(PROGRESS_ID)

    private fun alert(ctx: Context, id: Int, title: String, text: String, review: Boolean, syncScreen: Boolean = review) {
        channels(ctx)
        post(
            ctx, id,
            NotificationCompat.Builder(ctx, CH_ALERT)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openApp(ctx, review, syncScreen))
                .build(),
        )
    }

    fun removalsPending(ctx: Context, count: Int) = alert(
        ctx, REMOVALS_ID,
        "$count song${if (count == 1) "" else "s"} removed from your Drive folder",
        "Tap to choose whether to delete them from your phone too.",
        review = true,
    )

    fun cancelRemovals(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(REMOVALS_ID)

    fun signInNeeded(ctx: Context) = alert(
        ctx, SIGN_IN_ID,
        "Drive Music Sync needs you to sign in again",
        "Open the app and tap “Connect Google Drive” so syncing can continue.",
        review = false,
        syncScreen = true,
    )

    fun newSongs(ctx: Context, count: Int) = alert(
        ctx, NEW_SONGS_ID,
        "$count new song${if (count == 1) "" else "s"} on your phone",
        "They're in your library now.",
        review = false,
    )
}
