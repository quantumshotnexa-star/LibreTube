package com.github.libretube.api.innertube

import android.util.Log
import com.github.libretube.api.obj.Playlist
import com.github.libretube.api.obj.Playlists
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.Subscription
import com.github.libretube.api.obj.WatchHistoryEntry
import com.github.libretube.extensions.TAG
import com.github.libretube.extensions.toID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import retrofit2.HttpException

/**
 * Thrown whenever YouTube rejects the stored session (HTTP 401/403 or an UNAUTHENTICATED error
 * inside an otherwise successful response).
 */
class YouTubeAuthException : Exception("YouTube session expired")

/**
 * Reads and writes against the real YouTube account using InnerTube.
 *
 * Every method throws [YouTubeAuthException] if the session is no longer valid, so callers can fall
 * back to the anonymous implementation (see [com.github.libretube.repo.YouTubeUserDataRepository]).
 */
object InnerTubeRepository {
    suspend fun getSubscriptions(): List<Subscription> {
        val body = InnerTubeClient.contextBody {
            put("browseId", "FEsubscriptions")
        }
        return InnerTubeParser.parseSubscriptions(request { browse(body = body) })
    }

    suspend fun getLibraryPlaylists(): List<Playlists> {
        val body = InnerTubeClient.contextBody {
            put("browseId", "FElibrary")
        }
        return InnerTubeParser.parseLibraryPlaylists(request { browse(body = body) })
    }

    suspend fun getPlaylist(playlistId: String): InnerTubeParser.ParsedPlaylist {
        val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
        val body = InnerTubeClient.contextBody {
            put("browseId", browseId)
        }
        val response = request { browse(body = body) }
        return InnerTubeParser.parsePlaylist(playlistId, response)
    }

    suspend fun getHistory(pageSize: Int, continuation: String?): Pair<List<WatchHistoryEntry>, String?> {
        if (continuation == null && pageSize <= 0) return emptyList<WatchHistoryEntry>() to null

        val body = InnerTubeClient.contextBody {
            if (continuation != null) {
                put("continuation", continuation)
            } else {
                put("browseId", "FEhistory")
            }
        }
        val response = request { browse(body = body) }
        return InnerTubeParser.parseHistory(response) to InnerTubeParser.firstContinuation(response)
    }

    suspend fun setRating(videoId: String, rating: Int) {
        val body = InnerTubeClient.contextBody {
            putJsonObject("target") {
                put("videoId", videoId)
            }
        }
        request {
            when (rating) {
                1 -> like(body = body)
                -1 -> dislike(body = body)
                else -> removeLike(body = body)
            }
        }
    }

    suspend fun subscribe(channelId: String) {
        val body = channelIdsBody(channelId)
        request { subscribe(body = body) }
    }

    suspend fun unsubscribe(channelId: String) {
        val body = channelIdsBody(channelId)
        request { unsubscribe(body = body) }
    }

    suspend fun createPlaylist(
        title: String,
        privacyStatus: String = "PRIVATE",
        videoIds: List<String> = emptyList()
    ): String? {
        val body = InnerTubeClient.contextBody {
            put("title", title)
            put("privacyStatus", privacyStatus)
            if (videoIds.isNotEmpty()) {
                putJsonArray("videoIds") { videoIds.forEach { add(it) } }
            }
        }
        val response = request { createPlaylist(body = body) }
        return response.str("playlistId") ?: response.str("playlistEditResults")
    }

    suspend fun addVideosToPlaylist(playlistId: String, videoIds: List<String>) {
        if (videoIds.isEmpty()) return
        val body = InnerTubeClient.contextBody {
            put("playlistId", playlistId)
            putJsonArray("actions") {
                videoIds.forEach { videoId ->
                    add(buildJsonObject {
                        put("action", "ACTION_ADD_VIDEO")
                        put("addedVideoId", videoId)
                    })
                }
            }
        }
        request { editPlaylist(body = body) }
    }

    suspend fun removeVideoFromPlaylist(playlistId: String, videoId: String, setVideoId: String?) {
        val body = InnerTubeClient.contextBody {
            put("playlistId", playlistId)
            putJsonArray("actions") {
                add(buildJsonObject {
                    put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID")
                    put("removedVideoId", videoId)
                    setVideoId?.let { put("setVideoId", it) }
                })
            }
        }
        request { editPlaylist(body = body) }
    }

    suspend fun renamePlaylist(playlistId: String, newName: String) {
        val body = InnerTubeClient.contextBody {
            put("playlistId", playlistId)
            putJsonArray("actions") {
                add(buildJsonObject {
                    put("action", "ACTION_SET_PLAYLIST_NAME")
                    put("playlistName", newName)
                })
            }
        }
        request { editPlaylist(body = body) }
    }

    suspend fun changePlaylistDescription(playlistId: String, newDescription: String) {
        val body = InnerTubeClient.contextBody {
            put("playlistId", playlistId)
            putJsonArray("actions") {
                add(buildJsonObject {
                    put("action", "ACTION_SET_PLAYLIST_DESCRIPTION")
                    put("playlistDescription", newDescription)
                })
            }
        }
        request { editPlaylist(body = body) }
    }

    suspend fun deletePlaylist(playlistId: String) {
        val body = InnerTubeClient.contextBody {
            put("playlistId", playlistId)
        }
        request { deletePlaylist(body = body) }
    }

    /**
     * Map a list of LibreTube stream items to video IDs without touching the playback pipeline.
     */
    fun StreamItem.toVideoId(): String? = url?.toID()?.takeIf { it.isNotBlank() }

    private fun channelIdsBody(channelId: String) = InnerTubeClient.contextBody {
        putJsonArray("channelIds") { add(channelId) }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private suspend fun request(block: suspend InnerTubeApi.() -> JsonObject): JsonObject {
        val response = try {
            InnerTubeClient.api.block()
        } catch (e: HttpException) {
            if (e.code() == 401 || e.code() == 403) throw YouTubeAuthException()
            Log.e(TAG(), "InnerTube request failed: ${e.code()}", e)
            throw e
        } catch (e: YouTubeAuthException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG(), "InnerTube request failed", e)
            throw e
        }

        val status = (response["error"] as? JsonObject)?.str("status")
        val code = (response["error"] as? JsonObject)?.str("code")?.toIntOrNull()
        if (code == 401 || code == 403 || status == "UNAUTHENTICATED" ||
            status == "PERMISSION_DENIED"
        ) {
            throw YouTubeAuthException()
        }

        return response
    }
}
