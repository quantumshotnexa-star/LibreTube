package com.github.libretube.repo

import com.github.libretube.api.innertube.YouTubeAuthStore
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.enums.SyncServerType
import com.github.libretube.helpers.PreferenceHelper

object UserDataRepositoryHelper {
    private val loggedIn get() = PreferenceHelper.getToken().isNotBlank()
    val syncServerType: SyncServerType
        get() = when (PreferenceHelper.getString(PreferenceKeys.SYNC_SERVER_TYPE, "none")) {
            "piped" -> SyncServerType.PIPED
            "libretube" -> SyncServerType.LIBRETUBE
            else -> SyncServerType.NONE
        }

    /**
     * Whether an explicit YouTube account session is available. Takes precedence over the
     * configured Piped/LibreTube sync server, because those write actions then need to land on the
     * real YouTube account.
     */
    val isYouTubeLoggedIn: Boolean get() = YouTubeAuthStore.isLoggedIn()

    @Deprecated("DO NOT use this directly, use the wrappers from PlaylistHelper and SubscriptionHelper instead!")
    val userDataRepository: UserDataRepository
        get() = when {
            isYouTubeLoggedIn -> YouTubeUserDataRepository()
            syncServerType == SyncServerType.PIPED -> PipedUserDataRepository()
            syncServerType == SyncServerType.LIBRETUBE -> LibreTubeSyncServerUserDataRepository()
            else -> LocalUserDataRepository()
        }

    @Deprecated("DO NOT use this directly, use the wrappers from SubscriptionHelper instead!")
    val feedRepository: FeedRepository
        get() = when (syncServerType to loggedIn) {
            SyncServerType.PIPED to true -> PipedAccountFeedRepository()
            else -> LocalFeedRepository()
        }
}
