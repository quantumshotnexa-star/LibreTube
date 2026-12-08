package com.github.libretube.api.innertube

import com.github.libretube.api.JsonHelper
import com.github.libretube.api.resettableLazy
import com.github.libretube.api.resettableManager
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.create
import java.util.concurrent.TimeUnit

object InnerTubeClient {
    const val BASE_URL = "https://www.youtube.com/"
    const val ORIGIN = "https://www.youtube.com"

    const val CLIENT_VERSION = "2.20251208.00.00"

    const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    val apiLazyMgr = resettableManager()

    val api: InnerTubeApi by resettableLazy(apiLazyMgr) {
        val httpClient = OkHttpClient.Builder()
            .addInterceptor(InnerTubeAuthInterceptor())
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(httpClient)
            .addConverterFactory(
                JsonHelper.json.asConverterFactory("application/json".toMediaType())
            )
            .build()
            .create<InnerTubeApi>()
    }

    fun context(): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "WEB")
            put("clientVersion", CLIENT_VERSION)
            put("hl", "en")
            put("gl", "US")
            YouTubeAuthStore.getVisitorData()?.let { put("visitorData", it) }
        })
        put("user", buildJsonObject {
            put("lockedSafetyMode", false)
        })
        put("request", buildJsonObject {
            put("useSsl", true)
        })
    }

    fun contextBody(build: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
        put("context", context())
        build()
    }
}
