package com.github.libretube.ui.preferences

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.os.bundleOf
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import com.github.libretube.R
import com.github.libretube.api.RetrofitInstance
import com.github.libretube.api.innertube.InnerTubeClient
import com.github.libretube.api.innertube.YouTubeAuthStore
import com.github.libretube.constants.IntentData
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.enums.SyncServerType
import com.github.libretube.extensions.toastFromMainThread
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.activities.YouTubeLoginActivity
import com.github.libretube.ui.base.BasePreferenceFragment
import com.github.libretube.ui.dialogs.DeleteAccountDialog
import com.github.libretube.ui.dialogs.LoginDialog
import com.github.libretube.ui.dialogs.LogoutDialog
import com.github.libretube.ui.dialogs.SelectInstanceDialog
import com.github.libretube.ui.views.ButtonGroupPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class DataManagementSettings : BasePreferenceFragment() {
    private val youtubeLoginLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            InnerTubeClient.apiLazyMgr.reset()
        }
        updateYouTubeAccountUi()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.account_settings, rootKey)

        setupYouTubeAccountPreferences()

        val authInstance = findPreference<ListPreference>(PreferenceKeys.AUTH_INSTANCE)!!

        authInstance.summaryProvider = Preference.SummaryProvider<ListPreference> { preference ->
            preference.value
        }

        authInstance.setOnPreferenceChangeListener { _, _ ->
            RetrofitInstance.apiLazyMgr.reset()
            logoutAndUpdateUI(true)
            true
        }

        val login = findPreference<Preference>(PreferenceKeys.LOGIN_REGISTER)
        val logout = findPreference<Preference>(PreferenceKeys.LOGOUT)
        val deleteAccount = findPreference<Preference>(PreferenceKeys.DELETE_ACCOUNT)

        childFragmentManager.setFragmentResultListener(
            INSTANCE_DIALOG_REQUEST_KEY,
            this
        ) { _, resultBundle ->
            val isLoggedIn = resultBundle.getBoolean(IntentData.loginTask)
            val isLoggedOut = resultBundle.getBoolean(IntentData.logoutTask)
            if (isLoggedIn) {
                toggleAuthAccountActionsUI(true)
            } else if (isLoggedOut) {
                logoutAndUpdateUI(true)
            }
        }

        login?.setOnPreferenceClickListener {
            LoginDialog().show(childFragmentManager, LoginDialog::class.java.name)
            true
        }

        logout?.setOnPreferenceClickListener {
            LogoutDialog().show(childFragmentManager, LogoutDialog::class.java.name)
            true
        }

        deleteAccount?.setOnPreferenceClickListener {
            DeleteAccountDialog()
                .show(childFragmentManager, DeleteAccountDialog::class.java.name)
            true
        }

        val syncServerType = findPreference<ButtonGroupPreference>(PreferenceKeys.SYNC_SERVER_TYPE)!!
        val libretubeSyncServerInstance = findPreference<EditTextPreference>(PreferenceKeys.LIBRETUBE_SYNC_SERVER_URL)!!

        authInstance.isVisible = syncServerType.value == SyncServerType.PIPED.name.lowercase()
        libretubeSyncServerInstance.isVisible = syncServerType.value == SyncServerType.LIBRETUBE.name.lowercase()
        toggleAuthAccountActionsUI(syncServerType.value != SyncServerType.NONE.name.lowercase())
        syncServerType.setOnPreferenceChangeListener { _, newValue ->
            authInstance.isVisible = newValue == SyncServerType.PIPED.name.lowercase()
            libretubeSyncServerInstance.isVisible = newValue == SyncServerType.LIBRETUBE.name.lowercase()

            logoutAndUpdateUI(newValue != SyncServerType.NONE.name.lowercase())
            RetrofitInstance.apiLazyMgr.reset()
            true
        }

        libretubeSyncServerInstance.setOnPreferenceChangeListener { _, newValue ->
            // validate that the input is an actual URL
            if (newValue.toString().toHttpUrlOrNull() == null)  {
                context?.toastFromMainThread(R.string.invalid_url)
                return@setOnPreferenceChangeListener false
            }

            logoutAndUpdateUI(true)
            true
        }

        // clear search history when history is disabled
        val searchHistory = findPreference<Preference>(PreferenceKeys.SEARCH_HISTORY_TOGGLE)
        searchHistory?.onPreferenceChangeListener = { _, newValue ->
            if (!(newValue as Boolean)) {
                lifecycleScope.launch(Dispatchers.IO) { Database.searchHistoryDao().deleteAll() }
            }
            true
        }
    }

    override fun onDisplayPreferenceDialog(preference: Preference) {
        if (preference.key == PreferenceKeys.AUTH_INSTANCE) {
            showInstanceSelectionDialog(preference as ListPreference)
        } else {
            super.onDisplayPreferenceDialog(preference)
        }
    }

    override fun onDestroy() {
        @Suppress("DEPRECATION")
        if (UserDataRepositoryHelper.userDataRepository.requiresLogin &&
            PreferenceHelper.getToken().isEmpty() &&
            !YouTubeAuthStore.isLoggedIn()
        ) {
            context?.toastFromMainThread(R.string.missing_auth_falling_back)
            PreferenceHelper.putString(PreferenceKeys.SYNC_SERVER_TYPE, SyncServerType.NONE.name.lowercase())
        }

        super.onDestroy()
    }

    private fun showInstanceSelectionDialog(preference: ListPreference) {
        SelectInstanceDialog()
            .apply {
                arguments = bundleOf(
                    SelectInstanceDialog.SELECT_INSTANCE_TITLE_EXTRA to getString(R.string.auth_instance),
                    SelectInstanceDialog.SELECT_INSTANCE_CURRENT_INSTANCE_API_URL_EXTRA to preference.value
                )
            }
            .show(childFragmentManager, null)
        childFragmentManager.setFragmentResultListener(
            SelectInstanceDialog.SELECT_INSTANCE_RESULT_KEY,
            this
        ) { _, bundle ->
            val apiUrl =
                bundle.getString(SelectInstanceDialog.SELECT_INSTANCE_CURRENT_INSTANCE_API_URL_EXTRA)
            preference.value = apiUrl
            resetForNewInstance()
            childFragmentManager.clearFragmentResultListener(SelectInstanceDialog.SELECT_INSTANCE_RESULT_KEY)
        }
    }

    private fun setupYouTubeAccountPreferences() {
        findPreference<Preference>(PreferenceKeys.YOUTUBE_LOGIN)?.setOnPreferenceClickListener {
            youtubeLoginLauncher.launch(
                Intent(requireContext(), YouTubeLoginActivity::class.java)
            )
            true
        }

        findPreference<Preference>(PreferenceKeys.YOUTUBE_LOGOUT)?.setOnPreferenceClickListener {
            YouTubeAuthStore.clear()
            // also drop the WebView cookies, otherwise the next sign-in would be automatic
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            InnerTubeClient.apiLazyMgr.reset()
            context?.toastFromMainThread(R.string.youtube_signed_out)
            updateYouTubeAccountUi()
            true
        }

        updateYouTubeAccountUi()
    }

    private fun updateYouTubeAccountUi() {
        val loggedIn = YouTubeAuthStore.isLoggedIn()
        findPreference<Preference>(PreferenceKeys.YOUTUBE_ACCOUNT_STATUS)?.summary =
            getString(
                if (loggedIn) R.string.youtube_connected else R.string.youtube_not_connected
            )
        findPreference<Preference>(PreferenceKeys.YOUTUBE_LOGIN)?.isVisible = !loggedIn
        findPreference<Preference>(PreferenceKeys.YOUTUBE_LOGOUT)?.isVisible = loggedIn
    }

    fun toggleAuthAccountActionsUI(hasAuthSupport: Boolean) {
        val loggedIn = PreferenceHelper.getToken().isNotBlank()

        findPreference<Preference>(PreferenceKeys.LOGIN_REGISTER)?.isVisible = !loggedIn && hasAuthSupport
        findPreference<Preference>(PreferenceKeys.LOGOUT)?.isVisible = loggedIn && hasAuthSupport
        findPreference<Preference>(PreferenceKeys.DELETE_ACCOUNT)?.isVisible = loggedIn && hasAuthSupport
    }

    private fun logoutAndUpdateUI(hasAuthSupport: Boolean) {
        if (PreferenceHelper.getToken().isNotBlank()) {
            Toast.makeText(context, getString(R.string.loggedout), Toast.LENGTH_SHORT).show()
            PreferenceHelper.setToken("")
        }
        toggleAuthAccountActionsUI(hasAuthSupport)
    }

    private fun resetForNewInstance() {
        RetrofitInstance.apiLazyMgr.reset()
        ActivityCompat.recreate(requireActivity())
    }

    companion object {
        const val INSTANCE_DIALOG_REQUEST_KEY = "instance_dialog_request_key"
    }
}
