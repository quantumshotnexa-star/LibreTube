package com.github.libretube.api.innertube

import kotlinx.serialization.json.JsonObject
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Query

/**
 * Raw InnerTube endpoints. Responses are intentionally untyped JSON, because YouTube changes its
 * renderers frequently. The mapping to LibreTube models happens in [InnerTubeParser].
 */
interface InnerTubeApi {
    @POST("youtubei/v1/browse")
    suspend fun browse(
        @Query("prettyPrint") prettyPrint: Boolean = false,
        @Body body: JsonObject
    ): JsonObject

    @POST("youtubei/v1/like/like")
    suspend fun like(
        @Query("prettyPrint") prettyPrint: Boolean = false,
        @Body body: JsonObject
    ): JsonObject

    @POST("youtubei/v1/like/dislike")
    suspend fun dislike(
        @Query("prettyPrint") prettyPrint: Boolean = false,
        @Body body: JsonObject
    ): JsonObject

    @POST("youtubei/v1/like/removelike")
    suspend fun removeLike(
        @Query("prettyPrint") prettyPrint: Boolean = false,
        @Body body: JsonObject
    ): JsonObject

    @POST("youtubei/v1/subscription/subscribe")
    suspend fun subscribe(
        @Query("prettyPrint") prettyPrint: Boolean = false,
        @Body body: JsonObject
    ): JsonObject

    @POST("youtubei/v1/subscription/unsubscribe")
    suspend fun unsubscribe(
        @Query("prettyPrint") prettyPrint: Boolean = false,
        @Body body: JsonObject
    ): JsonObject

    @POST("youtubei/v1/playlist/create")
    suspend fun createPlaylist(
        @Query("prettyPrint") prettyPrint: Boolean = false,
        @Body body: JsonObject
    ): JsonObject

    @POST("youtubei/v1/browse/edit_playlist")
    suspend fun editPlaylist(
        @Query("prettyPrint") prettyPrint: Boolean = false,
        @Body body: JsonObject
    ): JsonObject

    @POST("youtubei/v1/playlist/delete")
    suspend fun deletePlaylist(
        @Query("prettyPrint") prettyPrint: Boolean = false,
        @Body body: JsonObject
    ): JsonObject
}
