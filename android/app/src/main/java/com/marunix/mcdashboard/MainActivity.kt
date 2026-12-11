package com.marunix.mcdashboard

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

/**
 * Full-screen dashboard: http://<server>/mc-dashboard?tv=1 in a WebView.
 * The screen stays on while this activity is open. Layout for phone / tablet,
 * portrait / landscape comes from the page's own CSS (it reflows on rotation, no reload).
 */
class MainActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var errorView: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var retryText: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var loadedUrl = ""
    private var mainFrameFailed = false
    private var retryLeft = 0
    private var menuOpen = false

    private val retryTick = object : Runnable {
        override fun run() {
            if (errorView.visibility != View.VISIBLE) return
            retryLeft--
            if (retryLeft <= 0) { loadDashboard(); return }
            retryText.text = "Retrying in $retryLeft s"
            handler.postDelayed(this, 1000)
        }
    }
    private val updateTick = object : Runnable {
        override fun run() {
            Updater.check(this@MainActivity, manual = false)
            handler.postDelayed(this, UPDATE_EVERY_MS)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)   // screen stays on while the app is open
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val root = FrameLayout(this)
        root.setBackgroundColor(BG)

        web = WebView(this)
        web.setBackgroundColor(BG)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true            // the page remembers the selected machine in localStorage
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            textZoom = 100                      // ignore the system font size, the page scales itself
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = false
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        web.webViewClient = DashClient()
        root.addView(web, FrameLayout.LayoutParams(-1, -1))

        errorView = buildErrorView()
        errorView.visibility = View.GONE
        root.addView(errorView, FrameLayout.LayoutParams(-1, -1))

        // keep the dashboard clear of a camera notch / cut-out
        root.setOnApplyWindowInsetsListener { v, insets ->
            var l = 0; var t = 0; var r = 0; var b = 0
            if (Build.VERSION.SDK_INT >= 30) {
                val c = insets.getInsets(WindowInsets.Type.displayCutout())
                l = c.left; t = c.top; r = c.right; b = c.bottom
            } else if (Build.VERSION.SDK_INT >= 28) {
                insets.displayCutout?.let { l = it.safeInsetLeft; t = it.safeInsetTop; r = it.safeInsetRight; b = it.safeInsetBottom }
            }
            v.setPadding(l, t, r, b)
            insets
        }
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }

        hideSystemBars()
        loadDashboard()
        handler.postDelayed(updateTick, 8_000)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        web.onResume()
        // settings changed -> open the new address
        if (Prefs.dashboardUrl(this) != loadedUrl) loadDashboard()
        Updater.onResume(this)
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        web.destroy()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Deprecated("Back on Android 12 and older")
    override fun onBackPressed() = handleBack()

    // ------------------------------------------------------------------ loading
    private fun loadDashboard() {
        handler.removeCallbacks(retryTick)
        mainFrameFailed = false
        loadedUrl = Prefs.dashboardUrl(this)
        web.loadUrl(loadedUrl)
    }

    private inner class DashClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val target = request.url
            val home = Uri.parse(Prefs.baseUrl(this@MainActivity))
            if (target.host == home.host && target.port == home.port) return false   // pages on the server stay in the app
            try { startActivity(Intent(Intent.ACTION_VIEW, target)) } catch (_: Exception) {}
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) showError(error.description?.toString() ?: "Connection error")
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode >= 400) showError("Server answered HTTP ${response.statusCode}")
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (!mainFrameFailed) errorView.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------------ error screen (server not reachable)
    private fun showError(detail: String) {
        mainFrameFailed = true
        errorText.text = "Cannot open the dashboard on\n${Prefs.baseUrl(this)}\n\n$detail"
        errorView.visibility = View.VISIBLE
        retryLeft = RETRY_SECONDS
        retryText.text = "Retrying in $retryLeft s"
        handler.removeCallbacks(retryTick)
        handler.postDelayed(retryTick, 1000)
    }

    private fun buildErrorView(): LinearLayout {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(BG)
            setPadding((24 * d).toInt(), (24 * d).toInt(), (24 * d).toInt(), (24 * d).toInt())
            isClickable = true
        }
        val title = TextView(this).apply {
            text = "SERVER NOT REACHABLE"
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            letterSpacing = 0.05f
        }
        errorText = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, (12 * d).toInt(), 0, (20 * d).toInt())
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        buttons.addView(darkButton("RETRY") { loadDashboard() })
        buttons.addView(View(this), LinearLayout.LayoutParams((12 * d).toInt(), 1))
        buttons.addView(darkButton("SETTINGS") { openSettings() })
        retryText = TextView(this).apply {
            setTextColor(Color.parseColor("#7C93B3"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, (16 * d).toInt(), 0, 0)
        }
        box.addView(title)
        box.addView(errorText)
        box.addView(buttons)
        box.addView(retryText)
        return box
    }

    private fun darkButton(label: String, onClick: () -> Unit): Button {
        val d = resources.displayMetrics.density
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#142341"))
                setStroke((1.5f * d).toInt(), Color.parseColor("#2A437E"))
                cornerRadius = 8 * d
            }
            setPadding((22 * d).toInt(), (10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt())
            setOnClickListener { onClick() }
        }
    }

    // ------------------------------------------------------------------ menu (Back button / gesture)
    private fun handleBack() {
        if (errorView.visibility != View.VISIBLE && web.canGoBack()) { web.goBack(); return }
        showMenu()
    }

    private fun showMenu() {
        if (menuOpen) return
        menuOpen = true
        val items = arrayOf("Reload", "Settings", "Check for update", "Exit")
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("MC Dashboard  v${BuildConfig.VERSION_NAME}")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> loadDashboard()
                    1 -> openSettings()
                    2 -> Updater.check(this, manual = true)
                    3 -> finishAndRemoveTask()
                }
            }
            .setOnDismissListener { menuOpen = false; hideSystemBars() }
            .show()
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    // ------------------------------------------------------------------ immersive full screen
    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN)
        }
    }

    companion object {
        private val BG = Color.parseColor("#030A13")
        private const val RETRY_SECONDS = 10
        private const val UPDATE_EVERY_MS = 30 * 60 * 1000L
    }
}
