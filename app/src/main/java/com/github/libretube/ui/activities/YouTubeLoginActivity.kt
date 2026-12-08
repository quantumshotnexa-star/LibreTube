package com.github.libretube.ui.activities

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.addCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.github.libretube.R
import com.github.libretube.api.innertube.YouTubeAuthStore
import com.github.libretube.databinding.ActivityYoutubeLoginBinding
import com.github.libretube.extensions.toastFromMainThread
import com.github.libretube.ui.base.BaseActivity

/**
 * WebView based sign-in for the user's real YouTube account.
 *
 * After Google redirects back to youtube.com, the cookies (and therefore `SAPISID`) and the
 * `VISITOR_DATA` from the YouTube config are stored in [YouTubeAuthStore].
 */
class YouTubeLoginActivity : BaseActivity() {
    private lateinit var binding: ActivityYoutubeLoginBinding

    private var sessionSaved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityYoutubeLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.toolbar.updatePadding(
                left = systemBars.left,
                top = systemBars.top,
                right = systemBars.right
            )
            binding.webView.updatePadding(
                left = systemBars.left,
                right = systemBars.right,
                bottom = systemBars.bottom
            )
            insets
        }

        binding.toolbar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        onBackPressedDispatcher.addCallback {
            if (binding.webView.canGoBack()) {
                binding.webView.goBack()
            } else {
                finish()
            }
        }

        setupWebView()
        binding.webView.loadUrl(SIGN_IN_URL)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(binding.webView, true)

        binding.webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            // Google blocks the default WebView user agent during sign-in
            userAgentString = DESKTOP_USER_AGENT
        }

        binding.webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                binding.progress.isVisible = newProgress < 100
                binding.progress.progress = newProgress
            }
        }

        binding.webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                binding.progress.isVisible = true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                binding.progress.isVisible = false
                if (sessionSaved || view == null || url == null) return
                if (!url.contains(YOUTUBE_HOST)) return

                val cookies = cookieManager.getCookie(YouTubeAuthStore.YOUTUBE_COOKIE_URL) ?: return
                val sapisid = YouTubeAuthStore.extractSapisid(cookies) ?: return

                view.evaluateJavascript(VISITOR_DATA_SCRIPT) { result ->
                    val visitorData = result
                        ?.trim()
                        ?.trim('"')
                        ?.takeIf { it.isNotBlank() && it != "null" }
                    saveSession(cookies, sapisid, visitorData)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    binding.progress.isVisible = false
                }
            }
        }
    }

    private fun saveSession(cookies: String, sapisid: String, visitorData: String?) {
        if (sessionSaved) return
        sessionSaved = true
        YouTubeAuthStore.saveSession(cookies, sapisid, visitorData)
        toastFromMainThread(R.string.youtube_signed_in)
        setResult(Activity.RESULT_OK)
        finish()
    }

    companion object {
        private const val SIGN_IN_URL = "https://accounts.google.com"
        private const val YOUTUBE_HOST = "youtube.com"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private const val VISITOR_DATA_SCRIPT =
            "(function(){try{return window.ytcfg ? window.ytcfg.get('VISITOR_DATA') : ''}" +
                "catch(e){return ''}})()"
    }
}
