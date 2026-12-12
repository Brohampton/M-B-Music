package com.billy.drivesync

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small settings store plus a rolling activity log shown in the app. */
class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var folderId: String?
        get() = sp.getString("folderId", null)
        set(v) = sp.edit().putString("folderId", v).apply()

    var folderName: String?
        get() = sp.getString("folderName", null)
        set(v) = sp.edit().putString("folderName", v).apply()

    var connected: Boolean
        get() = sp.getBoolean("connected", false)
        set(v) = sp.edit().putBoolean("connected", v).apply()

    var chargingOnly: Boolean
        get() = sp.getBoolean("chargingOnly", false)
        set(v) = sp.edit().putBoolean("chargingOnly", v).apply()

    var intervalHours: Int
        get() = sp.getInt("intervalHours", 6)
        set(v) = sp.edit().putInt("intervalHours", v).apply()

    var lastSync: Long
        get() = sp.getLong("lastSync", 0L)
        set(v) = sp.edit().putLong("lastSync", v).apply()

    var lastSummary: String?
        get() = sp.getString("lastSummary", null)
        set(v) = sp.edit().putString("lastSummary", v).apply()

    // ---- Playlist sharing ----
    var shareAll: Boolean
        get() = sp.getBoolean("shareAll", false)
        set(v) = sp.edit().putBoolean("shareAll", v).apply()

    /** Friends (by email) whose shared playlists are added automatically. */
    var autoAdd: Set<String>
        get() = sp.getStringSet("autoAdd", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("autoAdd", v).apply()

    var myEmail: String?
        get() = sp.getString("myEmail", null)
        set(v) = sp.edit().putString("myEmail", v).apply()

    var myName: String?
        get() = sp.getString("myName", null)
        set(v) = sp.edit().putString("myName", v).apply()

    var shareStatus: String?
        get() = sp.getString("shareStatus", null)
        set(v) = sp.edit().putString("shareStatus", v).apply()

    var lastShareHash: String?
        get() = sp.getString("lastShareHash", null)
        set(v) = sp.edit().putString("lastShareHash", v).apply()

    val logText: String
        get() = (sp.getString("log", "") ?: "").lines().filter { it.isNotBlank() }.reversed().joinToString("\n")

    @Synchronized
    fun log(message: String) {
        val stamp = SimpleDateFormat("MMM d  h:mm a", Locale.US).format(Date())
        val lines = (sp.getString("log", "") ?: "").lines().filter { it.isNotBlank() }.takeLast(60) + "$stamp  $message"
        sp.edit().putString("log", lines.joinToString("\n")).apply()
    }
}
