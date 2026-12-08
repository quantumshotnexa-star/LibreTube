package com.github.libretube.api.innertube

import okhttp3.Interceptor
import okhttp3.Response
import java.security.MessageDigest

/**
 * Injects the authenticated YouTube session into every InnerTube request.
 *
 * The authentication scheme is the same one the YouTube web client uses:
 * `Authorization: SAPISIDHASH <timestamp>_<sha1(timestamp sapisid origin)>`.
 */
class InnerTubeAuthInterceptor(
    private val store: YouTubeAuthStore = YouTubeAuthStore
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder()
            .header("Origin", InnerTubeClient.ORIGIN)
            .header("X-Origin", InnerTubeClient.ORIGIN)
            .header("User-Agent", InnerTubeClient.DESKTOP_USER_AGENT)
            .header("X-Goog-AuthUser", "0")

        store.getVisitorData()?.let { request.header("X-Goog-Visitor-Id", it) }

        val cookies = store.getCookies()
        if (cookies != null) request.header("Cookie", cookies)

        val sapisid = store.getSapisid()
        if (sapisid != null) {
            request.header(
                "Authorization",
                "SAPISIDHASH ${sapisidHash(sapisid, System.currentTimeMillis() / 1000)}"
            )
        }

        return chain.proceed(request.build())
    }

    companion object {
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        /**
         * Build the `SAPISIDHASH` authorization value for the given unix timestamp.
         */
        fun sapisidHash(sapisid: String, timestamp: Long = System.currentTimeMillis() / 1000): String {
            val input = "$timestamp $sapisid ${InnerTubeClient.ORIGIN}"
            val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
            val hex = buildString(digest.size * 2) {
                for (byte in digest) {
                    val value = byte.toInt() and 0xFF
                    append(HEX_CHARS[value ushr 4])
                    append(HEX_CHARS[value and 0x0F])
                }
            }
            return "${timestamp}_$hex"
        }
    }
}
