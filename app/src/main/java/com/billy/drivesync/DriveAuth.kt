package com.billy.drivesync

import android.content.Context
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Google sign-in for Google Drive. Reads the music folder, and writes only the app's own
 * shared-playlist files (in the "Drive Music Playlists" folder).
 */
object DriveAuth {
    private val DRIVE = Scope("https://www.googleapis.com/auth/drive")

    private fun request(): AuthorizationRequest =
        AuthorizationRequest.builder().setRequestedScopes(listOf(DRIVE)).build()

    /** May need UI: check [AuthorizationResult.hasResolution] and launch its pendingIntent. */
    suspend fun authorize(ctx: Context): AuthorizationResult =
        Identity.getAuthorizationClient(ctx).authorize(request()).await()

    /** A fresh access token without showing anything, or null if the user has to sign in again. */
    suspend fun silentToken(ctx: Context): String? {
        val result = authorize(ctx.applicationContext)
        return if (result.hasResolution()) null else result.accessToken
    }

    /** Throws away a token Google rejected so the next request gets a new one. */
    suspend fun invalidate(ctx: Context, token: String) {
        withContext(Dispatchers.IO) {
            runCatching { GoogleAuthUtil.clearToken(ctx.applicationContext, token) }
        }
    }
}
