package com.sibaqalmaalumat.app

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * One deep-link request delivered to the UI. [nonce] grows on every link,
 * so re-tapping the same invite code is a new request even when the code
 * itself is unchanged.
 */
data class DeepLinkRequest(
    val nonce: Long,
    val joinCode: String? = null,
    val ghostData: String? = null,
)

/**
 * Observable deep-link inbox (Konan defect 2026-12-16).
 *
 * MainActivity is singleTask: a link tapped while the app is already
 * running arrives via onNewIntent, never a second onCreate. Both paths
 * feed this inbox, and the NavGraph observes [request], so a warm invite
 * link joins the room exactly like a cold-start one.
 */
class DeepLinkInbox {

    var request by mutableStateOf<DeepLinkRequest?>(null)
        private set

    private var nonce = 0L

    /**
     * Handle one deep link. Room/ghost links publish a [request] for the
     * UI; an auth-callback returns its URL for the caller to finish
     * sign-in (also on the warm path). Unknown links are ignored.
     */
    fun handle(uri: Uri?): String? {
        if (uri == null) return null
        return when (uri.host) {
            "room" -> {
                request = DeepLinkRequest(
                    nonce = ++nonce,
                    joinCode = uri.getQueryParameter("code"),
                )
                null
            }
            "ghost" -> {
                request = DeepLinkRequest(
                    nonce = ++nonce,
                    ghostData = uri.getQueryParameter("d"),
                )
                null
            }
            // Registered Supabase redirect: sibaqalmaalumat://auth/callback
            // (host "auth", path "/callback"). The legacy host form
            // sibaqalmaalumat://auth-callback stays accepted too.
            "auth-callback" -> uri.toString()
            "auth" -> if (uri.path == "/callback") uri.toString() else null
            else -> null
        }
    }
}
