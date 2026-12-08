package com.github.libretube.api.innertube

import com.github.libretube.api.obj.Playlist
import com.github.libretube.api.obj.Playlists
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.Subscription
import com.github.libretube.api.obj.WatchHistoryEntry
import com.github.libretube.api.obj.WatchHistoryEntryMetadata
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Defensive mapping of InnerTube renderers to LibreTube's models.
 *
 * Nothing here uses strict serialization models on purpose: YouTube adds, renames and nests
 * renderers all the time, so unknown keys are simply ignored and missing keys fall back to
 * sensible defaults.
 */
object InnerTubeParser {
    const val YOUTUBE_URL = "https://www.youtube.com"

    data class ParsedPlaylist(
        val playlist: Playlist,
        val setVideoIds: Map<String, String>,
        val nextPage: String?
    )

    // region subscriptions

    fun parseSubscriptions(root: JsonObject): List<Subscription> {
        val renderers = deepObjects(root, "channelRenderer") +
            deepObjects(root, "gridChannelRenderer")

        return renderers.mapNotNull { renderer ->
            val channelId = renderer.str("channelId")
                ?: renderer.browseId()
                ?: return@mapNotNull null

            Subscription(
                url = "$YOUTUBE_URL/channel/$channelId",
                name = renderer.text("title").orEmpty(),
                avatar = renderer.bestThumbnail("thumbnail"),
                verified = renderer.isVerified()
            )
        }.distinctBy { it.url }
    }

    // endregion

    // region playlists

    fun parseLibraryPlaylists(root: JsonObject): List<Playlists> {
        val playlistRenderers = deepObjects(root, "playlistRenderer") +
            deepObjects(root, "gridPlaylistRenderer")
        val fromRenderers = playlistRenderers.mapNotNull(::parsePlaylistRenderer)

        val fromLockups = deepObjects(root, "lockupViewModel").mapNotNull(::parseLockupPlaylist)

        return (fromRenderers + fromLockups).distinctBy { it.id }
    }

    private fun parsePlaylistRenderer(renderer: JsonObject): Playlists? {
        val playlistId = renderer.str("playlistId") ?: return null
        val thumbnail = renderer.bestThumbnail("thumbnail")
            ?: renderer.bestThumbnail("thumbnails")

        return Playlists(
            id = playlistId,
            name = renderer.text("title"),
            thumbnail = thumbnail,
            videos = parseCount(
                renderer.text("videoCountText") ?: renderer.text("videoCountShortText")
            ) ?: 0
        )
    }

    /**
     * Newer YouTube pages wrap playlists and videos in a `lockupViewModel`.
     */
    private fun parseLockupPlaylist(lockup: JsonObject): Playlists? {
        val contentId = lockup.str("contentId") ?: return null
        val playlistId = contentId.removePrefix("VL")
        if (playlistId == contentId && !playlistId.startsWith("PL") &&
            !playlistId.startsWith("LL") && !playlistId.startsWith("WL") &&
            !playlistId.startsWith("FL")
        ) {
            return null
        }

        val metadata = lockup.obj("metadata")?.obj("lockupMetadataViewModel")
        val title = metadata?.obj("title")?.str("content")
            ?: metadata?.obj("title")?.text("content")
        if (title == null) return null

        val metadataText = metadata?.obj("metadata")
            ?.obj("contentMetadataViewModel")
            ?.arr("metadataRows")
            ?.firstOrNull()
            ?.jsonObject
            ?.arr("metadataParts")
            ?.firstOrNull()
            ?.jsonObject
            ?.obj("text")
            ?.str("content")

        val thumbnail = lockup.obj("contentImage")
            ?.obj("thumbnailViewModel")
            ?.arr("image")
            ?.firstOrNull()
            ?.jsonObject
            ?.arr("sources")
            ?.lastOrNull()
            ?.jsonObject
            ?.str("url")

        return Playlists(
            id = playlistId,
            name = title,
            thumbnail = thumbnail,
            videos = parseCount(metadataText) ?: 0
        )
    }

    fun parsePlaylist(playlistId: String, root: JsonObject): ParsedPlaylist {
        val header = deepObjects(root, "playlistHeaderRenderer").firstOrNull()
        val videoRenderers = deepObjects(root, "playlistVideoRenderer") +
            deepObjects(root, "playlistPanelVideoRenderer")

        // videoId -> setVideoId, required for removing an entry from a YouTube playlist
        val setVideoIds = mutableMapOf<String, String>()
        val streams = mutableListOf<StreamItem>()

        for (renderer in videoRenderers) {
            val videoId = renderer.str("videoId") ?: continue
            renderer.str("setVideoId")?.let { setVideoIds[videoId] = it }

            val title = renderer.text("title")
            val duration = parseDurationText(renderer.text("lengthText"))
            val uploaderId = renderer.browseId()
            val uploaderName = renderer.text("shortBylineText")
                ?: renderer.text("longBylineText")

            streams += StreamItem(
                url = "$YOUTUBE_URL/watch?v=$videoId",
                type = StreamItem.TYPE_STREAM,
                title = title,
                thumbnail = renderer.bestThumbnail("thumbnail"),
                uploaderName = uploaderName,
                uploaderUrl = uploaderId?.let { "$YOUTUBE_URL/channel/$it" },
                duration = duration,
                views = parseCount(renderer.text("videoInfo")),
                uploaderVerified = renderer.isVerified()
            )
        }

        val videoCount = parseCount(
            header?.text("numVideosText") ?: header?.text("videoCountText")
        )?.toInt() ?: streams.size

        val playlist = Playlist(
            name = header?.text("title"),
            description = header?.text("descriptionText")
                ?: header?.text("description"),
            thumbnailUrl = streams.firstOrNull()?.thumbnail,
            uploader = header?.text("ownerText") ?: header?.text("ownerChannelName"),
            uploaderUrl = header?.browseId()?.let { "$YOUTUBE_URL/channel/$it" },
            videos = videoCount,
            relatedStreams = streams
        )

        return ParsedPlaylist(
            playlist = playlist,
            setVideoIds = setVideoIds,
            nextPage = firstContinuation(root)
        )
    }

    // endregion

    // region videos / history

    fun parseVideoItems(root: JsonObject): List<StreamItem> {
        val videoRenderers = deepObjects(root, "videoRenderer") +
            deepObjects(root, "gridVideoRenderer") +
            deepObjects(root, "compactVideoRenderer")
        val fromRenderers = videoRenderers.mapNotNull(::parseVideoRenderer)

        return fromRenderers.distinctBy { it.url }
    }

    fun parseVideoRenderer(renderer: JsonObject): StreamItem? {
        val videoId = renderer.str("videoId") ?: return null
        val uploaderId = renderer.browseId()
        val uploaderName = renderer.text("ownerText")
            ?: renderer.text("longBylineText")
            ?: renderer.text("shortBylineText")

        return StreamItem(
            url = "$YOUTUBE_URL/watch?v=$videoId",
            type = StreamItem.TYPE_STREAM,
            title = renderer.text("title"),
            thumbnail = renderer.bestThumbnail("thumbnail"),
            uploaderName = uploaderName,
            uploaderUrl = uploaderId?.let { "$YOUTUBE_URL/channel/$it" },
            uploadedDate = renderer.text("publishedTimeText"),
            duration = parseDurationText(renderer.text("lengthText")),
            views = parseCount(
                renderer.text("viewCountText") ?: renderer.text("shortViewCountText")
            ),
            uploaderVerified = renderer.isVerified(),
            shortDescription = renderer.text("descriptionSnippet")
        )
    }

    fun parseHistory(root: JsonObject): List<WatchHistoryEntry> {
        val now = System.currentTimeMillis()
        return parseVideoItems(root).map { streamItem ->
            WatchHistoryEntry(
                metadata = WatchHistoryEntryMetadata(
                    videoId = streamItem.url!!.substringAfter("v="),
                    addedDate = now,
                    finished = false,
                    positionMillis = null
                ),
                video = streamItem
            )
        }
    }

    // endregion

    // region helpers

    fun firstContinuation(root: JsonElement): String? {
        val commands = deepObjects(root, "continuationCommand")
        return commands.firstNotNullOfOrNull { it.str("token") }
    }

    fun deepObjects(
        element: JsonElement,
        key: String,
        out: MutableList<JsonObject> = mutableListOf()
    ): List<JsonObject> {
        when (element) {
            is JsonObject -> {
                (element[key] as? JsonObject)?.let { out += it }
                element.values.forEach { deepObjects(it, key, out) }
            }

            is JsonArray -> element.forEach { deepObjects(it, key, out) }
            else -> Unit
        }
        return out
    }

    fun parseDurationText(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        var seconds = 0L
        for (part in text.trim().split(":")) {
            val value = part.trim().toLongOrNull() ?: return null
            seconds = seconds * 60 + value
        }
        return seconds
    }

    fun parseCount(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val match = COUNT_REGEX.find(text.replace(",", "")) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2].uppercase()) {
            "K" -> 1_000L
            "M" -> 1_000_000L
            "B" -> 1_000_000_000L
            else -> 1L
        }
        return (value * multiplier).toLong()
    }

    private val COUNT_REGEX = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*([KMB])?")

    fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    fun JsonObject.arr(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

    /**
     * Read a YouTube text object, which is either a `simpleText`, `runs` or a plain string.
     */
    fun JsonObject.text(key: String): String? {
        return when (val element = this[key]) {
            is JsonObject -> element.str("simpleText")
                ?: element.arr("runs").firstOrNull()?.jsonObject?.str("text")
                ?: element.str("content")

            is JsonPrimitive -> element.contentOrNull
            else -> null
        }
    }

    fun JsonObject.bestThumbnail(key: String): String? {
        val thumbnails = (this[key] as? JsonObject)?.arr("thumbnails").orEmpty()
        return thumbnails.lastOrNull()?.jsonObject?.str("url")
    }

    fun JsonObject.browseId(): String? {
        this.browseEndpoint()?.let { return it }
        // byline / owner text carries the channel id in its navigation endpoint
        for (key in listOf("longBylineText", "shortBylineText", "ownerText", "title")) {
            val runs = (this[key] as? JsonObject)?.arr("runs").orEmpty()
            runs.firstNotNullOfOrNull { run ->
                run.jsonObject.obj("navigationEndpoint")?.browseEndpoint()
            }?.let { return it }
        }
        return null
    }

    private fun JsonObject.browseEndpoint(): String? =
        obj("navigationEndpoint")
            ?.obj("browseEndpoint")
            ?.str("browseId")
            ?: obj("browseEndpoint")?.str("browseId")

    fun JsonObject.isVerified(): Boolean {
        val badges = arr("ownerBadges") + arr("badges")
        return badges.any { badge ->
            val renderer = badge.jsonObject.obj("metadataBadgeRenderer")
                ?: badge.jsonObject
            renderer.str("style") == "BADGE_STYLE_TYPE_VERIFIED" ||
                renderer.str("icon")?.contains("VERIFIED") == true
        }
    }

    // endregion
}
