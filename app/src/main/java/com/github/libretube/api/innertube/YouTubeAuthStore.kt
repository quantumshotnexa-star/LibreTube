package com.github.libretube.api.innertube

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.github.libretube.LibreTubeApp
import com.github.libretube.R
import com.github.libretube.extensions.toastFromMainThread

/**
 * Stores the YouTube (InnerTube) session tokens in an encrypted shared preferences file.
 *
 * The values are only accessible after the user explicitly signed in via [com.github.libretube.ui.activities.YouTubeLoginActivity].
 * Anonymous mode is and stays the default: if this store has no session, every request keeps using
 * the existing Piped/NewPipeExtractor pipelines.
 */
object YouTubeAuthStore {
    private const val TAG = "YouTubeAuthStore"
    private const val PREF_FILE = "youtube_auth"
    private const val KEY_COOKIES = "yt_cookies"
    private const val KEY_SAPISID = "yt_sapisid"
    private const val KEY_VISITOR_DATA = "yt_visitor_data"

    const val YOUTUBE_COOKIE_URL = "https://www.youtube.com"

    @Volatile
    private var prefs: SharedPreferences? = null

    /**
     * Whether the session expired toast was already shown during this process lifetime.
     */
    @Volatile
    private var sessionExpiredNotified = false

    private fun preferences(context: Context = LibreTubeApp.instance): SharedPreferences? {
        prefs?.let { return it }
        synchronized(this) {
            prefs?.let { return it }
            return runCatching {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()

                EncryptedSharedPreferences.create(
                    context,
                    PREF_FILE,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            }.onFailure {
                Log.e(TAG, "Unable to open encrypted YouTube session storage", it)
            }.getOrNull()?.also {
                prefs = it
            }
        }
    }

    fun saveSession(cookies: String, sapisid: String, visitorData: String?) {
        val preferences = preferences() ?: return
        preferences.edit()
            .putString(KEY_COOKIES, cookies)
            .putString(KEY_SAPISID, sapisid)
            .putString(KEY_VISITOR_DATA, visitorData.orEmpty())
            .apply()
        sessionExpiredNotified = false
        InnerTubeClient.apiLazyMgr.reset()
    }

    fun getCookies(): String? = preferences()?.getString(KEY_COOKIES, null)?.takeIf { it.isNotBlank() }

    fun getSapisid(): String? = preferences()?.getString(KEY_SAPISID, null)?.takeIf { it.isNotBlank() }

    fun getVisitorData(): String? =
        preferences()?.getString(KEY_VISITOR_DATA, null)?.takeIf { it.isNotBlank() }

    fun isLoggedIn(): Boolean = getCookies() != null && getSapisid() != null

    fun clear() {
        preferences()?.edit()?.clear()?.apply()
        sessionExpiredNotified = false
        InnerTubeClient.apiLazyMgr.reset()
    }

    /**
     * Called while handling a 401/403 from the InnerTube API. Drops the stored session so that all
     * following calls (and the next app start) use the anonymous Piped/local implementation again.
     */
    fun handleExpiredSession() {
        clear()
        if (sessionExpiredNotified) return
        sessionExpiredNotified = true
        runCatching {
            LibreTubeApp.instance.toastFromMainThread(R.string.youtube_session_expired)
        }
    }

    /**
     * Extract the SAPISID (or __Secure-3PAPISID) value from a raw `Cookie` header.
     */
    fun extractSapisid(cookieHeader: String?): String? {
        if (cookieHeader.isNullOrBlank()) return null
        val cookies = cookieHeader.split(';').mapNotNull { part ->
            val separator = part.indexOf('=')
            if (separator <= 0) null else part.substring(0, separator).trim() to
                part.substring(separator + 1).trim()
        }
        return cookies.firstOrNull { it.first == "__Secure-3PAPISID" }?.second
            ?: cookies.firstOrNull { it.first == "SAPISID" }?.second
    }
}
