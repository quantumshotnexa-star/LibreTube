package com.github.libretube.repo

import com.github.libretube.api.innertube.InnerTubeRepository
import com.github.libretube.api.innertube.YouTubeAuthException
import com.github.libretube.api.innertube.YouTubeAuthStore
import com.github.libretube.api.obj.Playlist
import com.github.libretube.api.obj.Playlists
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.Subscription
import com.github.libretube.api.obj.WatchHistoryEntry
import com.github.libretube.api.obj.WatchHistoryEntryMetadata
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.db.obj.PlaylistBookmark
import com.github.libretube.db.obj.SubscriptionGroup
import com.github.libretube.enums.SyncServerType
import com.github.libretube.enums.WatchHistoryStatus
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.PreferenceHelper

/**
 * [UserDataRepository] backed by the real YouTube account via InnerTube.
 *
 * Only used while a YouTube session exists. Every call falls back to the previously configured
 * Piped/LibreTube sync server (or the local database) if YouTube rejects the session with a
 * 401/403, and the session is cleared so that the next app start is anonymous again.
 */
class YouTubeUserDataRepository(
    private val fallback: UserDataRepository = defaultFallbackRepository()
) : UserDataRepository {
    override var requiresLogin: Boolean = true

    /**
     * setVideoId values from the playlist renderers, required to remove entries from a playlist.
     * Keyed by playlist ID, then video ID.
     */
    private val setVideoIds = mutableMapOf<String, MutableMap<String, String>>()

    private suspend fun <T> runWithFallback(
        block: suspend () -> T,
        fallbackBlock: suspend () -> T
    ): T {
        return try {
            block()
        } catch (e: YouTubeAuthException) {
            YouTubeAuthStore.handleExpiredSession()
            fallbackBlock()
        }
    }

    // region account

    override suspend fun login(username: String, password: String) = fallback.login(username, password)
    override suspend fun register(username: String, password: String) = fallback.register(username, password)
    override suspend fun deleteAccount(password: String) = fallback.deleteAccount(password)

    // endregion

    // region subscriptions

    override suspend fun subscribe(
        channelId: String,
        name: String,
        uploaderAvatar: String?,
        verified: Boolean
    ) = runWithFallback(
        { InnerTubeRepository.subscribe(channelId) },
        { fallback.subscribe(channelId, name, uploaderAvatar, verified) }
    )

    override suspend fun unsubscribe(channelId: String) = runWithFallback(
        { InnerTubeRepository.unsubscribe(channelId) },
        { fallback.unsubscribe(channelId) }
    )

    override suspend fun isSubscribed(channelId: String): Boolean? {
        return try {
            InnerTubeRepository.getSubscriptions().any {
                it.url.toID() == channelId
            }
        } catch (e: YouTubeAuthException) {
            YouTubeAuthStore.handleExpiredSession()
            fallback.isSubscribed(channelId)
        }
    }

    override suspend fun getSubscriptions(): List<Subscription> = runWithFallback(
        { InnerTubeRepository.getSubscriptions() },
        { fallback.getSubscriptions() }
    )

    override suspend fun getSubscriptionChannelIds(): List<String> =
        getSubscriptions().map { it.url.toID() }

    override suspend fun submitSubscriptionChannelInfosChanged(subscriptions: List<Subscription>) {
        // channel metadata is served by InnerTube itself, nothing to store locally
    }

    override suspend fun importSubscriptions(newChannels: List<String>) = runWithFallback(
        {
            for (channelId in newChannels) {
                InnerTubeRepository.subscribe(channelId)
            }
        },
        { fallback.importSubscriptions(newChannels) }
    )

    // endregion

    // region playlists

    override suspend fun getPlaylist(playlistId: String): Playlist = runWithFallback(
        {
            val parsed = InnerTubeRepository.getPlaylist(playlistId)
            val videoIds = mutableMapOf<String, String>()
            parsed.setVideoIds.forEach { (videoId, setVideoId) ->
                videoIds[videoId] = setVideoId
            }
            setVideoIds[playlistId] = videoIds
            parsed.playlist.copy(nextpage = parsed.nextPage)
        },
        { fallback.getPlaylist(playlistId) }
    )

    override suspend fun getPlaylists(): List<Playlists> = runWithFallback(
        { InnerTubeRepository.getLibraryPlaylists() },
        { fallback.getPlaylists() }
    )

    override suspend fun addToPlaylist(playlistId: String, vararg videos: StreamItem): Boolean =
        runWithFallback(
            {
                val videoIds = videos.mapNotNull { it.url?.toID()?.takeIf(String::isNotBlank) }
                InnerTubeRepository.addVideosToPlaylist(playlistId, videoIds)
                true
            },
            { fallback.addToPlaylist(playlistId, *videos) }
        )

    override suspend fun renamePlaylist(playlistId: String, newName: String): Boolean =
        runWithFallback(
            {
                InnerTubeRepository.renamePlaylist(playlistId, newName)
                true
            },
            { fallback.renamePlaylist(playlistId, newName) }
        )

    override suspend fun changePlaylistDescription(
        playlistId: String,
        newDescription: String
    ): Boolean = runWithFallback(
        {
            InnerTubeRepository.changePlaylistDescription(playlistId, newDescription)
            true
        },
        { fallback.changePlaylistDescription(playlistId, newDescription) }
    )

    override suspend fun removeFromPlaylist(
        playlistId: String,
        videoId: String,
        index: Int
    ): Boolean = runWithFallback(
        {
            val setVideoId = setVideoIds[playlistId]?.get(videoId)
                ?: loadSetVideoId(playlistId, videoId)
            InnerTubeRepository.removeVideoFromPlaylist(playlistId, videoId, setVideoId)
            setVideoIds[playlistId]?.remove(videoId)
            true
        },
        { fallback.removeFromPlaylist(playlistId, videoId, index) }
    )

    override suspend fun createPlaylist(playlistName: String): String? = try {
        InnerTubeRepository.createPlaylist(playlistName)
    } catch (e: YouTubeAuthException) {
        YouTubeAuthStore.handleExpiredSession()
        fallback.createPlaylist(playlistName)
    }

    override suspend fun deletePlaylist(playlistId: String): Boolean = runWithFallback(
        {
            InnerTubeRepository.deletePlaylist(playlistId)
            setVideoIds.remove(playlistId)
            true
        },
        { fallback.deletePlaylist(playlistId) }
    )

    private suspend fun loadSetVideoId(playlistId: String, videoId: String): String? {
        val parsed = InnerTubeRepository.getPlaylist(playlistId)
        setVideoIds[playlistId] = parsed.setVideoIds.toMutableMap()
        return parsed.setVideoIds[videoId]
    }

    // endregion

    // region subscription groups (local-only)

    override suspend fun createSubscriptionGroup(name: String) =
        fallback.createSubscriptionGroup(name)

    override suspend fun renameSubscriptionGroup(
        subscriptionGroupId: String,
        newName: String
    ) = fallback.renameSubscriptionGroup(subscriptionGroupId, newName)

    override suspend fun deleteSubscriptionGroup(subscriptionGroupId: String) =
        fallback.deleteSubscriptionGroup(subscriptionGroupId)

    override suspend fun getSubscriptionGroup(subscriptionGroupId: String): SubscriptionGroup =
        fallback.getSubscriptionGroup(subscriptionGroupId)

    override suspend fun getSubscriptionGroups() = fallback.getSubscriptionGroups()

    override suspend fun addToSubscriptionGroup(
        subscriptionGroupId: String,
        channelId: String
    ) = fallback.addToSubscriptionGroup(subscriptionGroupId, channelId)

    override suspend fun removeFromSubscriptionGroup(
        subscriptionGroupId: String,
        channelId: String
    ) = fallback.removeFromSubscriptionGroup(subscriptionGroupId, channelId)

    // endregion

    // region watch history

    override suspend fun addToWatchHistory(watchHistoryEntry: WatchHistoryEntry) =
        fallback.addToWatchHistory(watchHistoryEntry)

    override suspend fun updateWatchHistoryEntry(metadata: WatchHistoryEntryMetadata) =
        fallback.updateWatchHistoryEntry(metadata)

    override suspend fun removeFromWatchHistory(videoId: String) =
        fallback.removeFromWatchHistory(videoId)

    override suspend fun getWatchHistory(
        pageSize: Int,
        cursor: Any?,
        watchedState: WatchHistoryStatus
    ): Pair<List<WatchHistoryEntry>, Any?> = runWithFallback(
        { InnerTubeRepository.getHistory(pageSize, cursor as? String) },
        { fallback.getWatchHistory(pageSize, cursor, watchedState) }
    )

    override suspend fun getFromWatchHistory(videoId: String) =
        fallback.getFromWatchHistory(videoId)

    override suspend fun clearWatchHistory() = fallback.clearWatchHistory()

    // endregion

    // region bookmarks (local-only)

    override suspend fun getPlaylistBookmarks() = fallback.getPlaylistBookmarks()
    override suspend fun getPlaylistBookmark(playlistId: String) = fallback.getPlaylistBookmark(playlistId)
    override suspend fun createPlaylistBookmark(playlist: PlaylistBookmark) =
        fallback.createPlaylistBookmark(playlist)

    override suspend fun deletePlaylistBookmark(playlistId: String) =
        fallback.deletePlaylistBookmark(playlistId)

    // endregion

    companion object {
        /**
         * The repository used for anonymous data once YouTube isn't available (anymore).
         */
        fun defaultFallbackRepository(): UserDataRepository {
            val syncServerType = when (
                PreferenceHelper.getString(PreferenceKeys.SYNC_SERVER_TYPE, "none")
            ) {
                "piped" -> SyncServerType.PIPED
                "libretube" -> SyncServerType.LIBRETUBE
                else -> SyncServerType.NONE
            }
            val hasToken = PreferenceHelper.getToken().isNotBlank()

            return when (syncServerType) {
                SyncServerType.PIPED -> if (hasToken) {
                    PipedUserDataRepository()
                } else {
                    LocalUserDataRepository()
                }

                SyncServerType.LIBRETUBE -> if (hasToken) {
                    LibreTubeSyncServerUserDataRepository()
                } else {
                    LocalUserDataRepository()
                }

                SyncServerType.NONE -> LocalUserDataRepository()
            }
        }
    }
}
