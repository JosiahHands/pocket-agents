package dev.pocketagents.app

import android.Manifest
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The phone shell around the T3 Code web client.
 *
 * Like the desktop app, which pairs that client with a server it starts itself, this activity
 * starts the agent server inside Termux (or reaches one on another machine), pairs with it, and
 * shows the web client full screen with phone-friendly glue: insets and keyboard, back button,
 * file picker, microphone, downloads and external links.
 */
class MainActivity : ComponentActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var root: View
    private lateinit var web: WebView
    private lateinit var panel: View
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var progress: ProgressBar
    private lateinit var serverLabel: TextView
    private lateinit var btnContinue: Button
    private lateinit var btnStart: Button
    private lateinit var btnPair: Button
    private lateinit var btnTermux: Button
    private lateinit var btnStop: Button

    private var job: Job? = null
    private var webLoaded = false
    private var revealOnLoad = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermission: PermissionRequest? = null
    private var afterTermuxPermission: (() -> Unit)? = null

    private val origin: String
        get() = prefs.getString(PREF_ORIGIN, null) ?: Server.DEFAULT_URL

    private val isLocal: Boolean
        get() = Server.isLocal(origin)

    private val pickFiles =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = fileCallback
            fileCallback = null
            val data = result.data
            if (callback == null) return@registerForActivityResult
            if (result.resultCode != RESULT_OK || data == null) {
                callback.onReceiveValue(null)
                return@registerForActivityResult
            }
            val clip = data.clipData
            val uris =
                if (clip != null) Array(clip.itemCount) { clip.getItemAt(it).uri }
                else listOfNotNull(data.data).toTypedArray()
            callback.onReceiveValue(uris)
        }

    private val requestTermux =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val next = afterTermuxPermission
            afterTermuxPermission = null
            if (granted) {
                next?.invoke()
            } else {
                showPanel(getString(R.string.status_not_running), getString(R.string.detail_permission_denied))
            }
        }

    private val requestMic =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val request = pendingWebPermission
            pendingWebPermission = null
            if (request != null) {
                if (granted) request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else request.deny()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences("pocket", MODE_PRIVATE)

        root = findViewById(R.id.root)
        web = findViewById(R.id.web)
        panel = findViewById(R.id.panel)
        status = findViewById(R.id.status)
        detail = findViewById(R.id.detail)
        progress = findViewById(R.id.progress)
        serverLabel = findViewById(R.id.server_url)
        btnContinue = findViewById(R.id.btn_continue)
        btnStart = findViewById(R.id.btn_start)
        btnPair = findViewById(R.id.btn_pair)
        btnTermux = findViewById(R.id.btn_termux)
        btnStop = findViewById(R.id.btn_stop)

        applyInsets()
        setupWebView()
        setupButtons()
        setupBack()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // Android may have killed the server while the app was in the background.
        if (webLoaded && job?.isActive != true) {
            job = lifecycleScope.launch {
                if (!Server.isUp(origin)) {
                    webLoaded = false
                    boot()
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_SERVER_PANEL -> {
                showPanel(getString(R.string.status_probing), null, busy = true)
                job?.cancel()
                job = lifecycleScope.launch {
                    val up = Server.isUp(origin)
                    showPanel(
                        if (up) getString(R.string.status_ready) else getString(R.string.status_not_running),
                        null,
                    )
                }
            }
            ACTION_PAIR -> startBoot(forcePair = true)
            ACTION_RESTART -> restartServer()
            else -> if (!webLoaded) startBoot()
        }
    }

    // ---- Boot: find or start the server, pair, show the web client ----

    private fun startBoot(forcePair: Boolean = false) {
        job?.cancel()
        job = lifecycleScope.launch { boot(forcePair) }
    }

    private suspend fun boot(forcePair: Boolean = false) {
        val origin = origin
        showPanel(getString(R.string.status_probing), null, busy = true)

        if (!Server.isUp(origin)) {
            if (!Server.isLocal(origin)) {
                showPanel(getString(R.string.status_remote_down, origin), null)
                return
            }
            if (!ensureTermux { startBoot(forcePair) }) return

            showPanel(getString(R.string.status_starting), null, busy = true)
            try {
                Termux.run(this, Termux.script("start.sh"), arrayOf(Server.port(origin).toString()), "Pocket Agents server")
            } catch (error: Exception) {
                showPanel(getString(R.string.status_not_running), error.message ?: error.toString())
                return
            }
            val up = Server.waitUntilUp(origin, START_TIMEOUT_MS) { elapsed ->
                if (elapsed > 20_000 && detail.visibility != View.VISIBLE) {
                    detail.text = getString(R.string.detail_external_apps)
                    detail.visibility = View.VISIBLE
                }
            }
            if (!up) {
                showPanel(
                    getString(R.string.status_start_failed),
                    getString(R.string.detail_start_failed) + "\n\n" + getString(R.string.detail_external_apps),
                )
                return
            }
        }

        if (forcePair || !prefs.getBoolean(PREF_PAIRED, false)) {
            pair()
        } else {
            openWeb(origin)
        }
    }

    private suspend fun pair() {
        val origin = origin
        if (!Server.isLocal(origin)) {
            showPanel(getString(R.string.paste_title), getString(R.string.paste_help))
            return
        }
        if (!ensureTermux { startBoot(forcePair = true) }) return

        showPanel(getString(R.string.status_pairing), null, busy = true)
        val result = Termux.runForResult(
            this,
            Termux.script("pair.sh"),
            arrayOf(Server.port(origin).toString()),
            "Pocket Agents pairing",
            PAIR_TIMEOUT_MS,
        )
        val pairing = result?.let { Server.parsePairing(it.stdout) }
        if (pairing == null) {
            val why = listOfNotNull(result?.error, result?.stderr?.trim()?.takeLast(800)?.takeIf { it.isNotEmpty() })
                .joinToString("\n")
                .ifBlank { getString(R.string.detail_external_apps) }
            showPanel(getString(R.string.status_pair_failed), why)
            return
        }
        loadPairing(origin, pairing.token)
    }

    private fun loadPairing(origin: String, token: String) {
        prefs.edit().putString(PREF_ORIGIN, origin).putBoolean(PREF_PAIRED, true).apply()
        openWeb(Server.pairingUrl(origin, token))
    }

    /** Returns true when Termux can take commands; otherwise explains why and returns false. */
    private fun ensureTermux(retry: () -> Unit): Boolean {
        if (!Termux.isInstalled(this)) {
            showPanel(getString(R.string.status_not_running), getString(R.string.detail_no_termux))
            return false
        }
        if (!Termux.hasPermission(this)) {
            showPanel(getString(R.string.status_not_running), getString(R.string.detail_permission))
            afterTermuxPermission = retry
            requestTermux.launch(Termux.PERMISSION)
            return false
        }
        return true
    }

    private fun stopServer(then: (() -> Unit)? = null) {
        if (!isLocal || !Termux.isInstalled(this)) return
        if (!ensureTermux { stopServer(then) }) return
        job?.cancel()
        job = lifecycleScope.launch {
            showPanel(getString(R.string.action_stop) + "…", null, busy = true)
            Termux.runForResult(this@MainActivity, Termux.script("stop.sh"), emptyArray(), "Pocket Agents stop", 30_000)
            webLoaded = false
            web.loadUrl("about:blank")
            if (then != null) then() else showPanel(getString(R.string.status_stopped), null)
        }
    }

    private fun restartServer() = stopServer { startBoot() }

    // ---- Web client ----

    private fun openWeb(url: String) {
        revealOnLoad = true
        webLoaded = true
        web.loadUrl(url)
    }

    private fun setupWebView() {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            useWideViewPort = true
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            userAgentString = "$userAgentString PocketAgents/${BuildConfig.VERSION_NAME}"
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                val scheme = url.scheme?.lowercase()
                if (scheme == "about" || scheme == "blob" || scheme == "data" || scheme == "javascript") return false
                if (Server.sameOrigin(url, origin)) return false
                openExternal(url)
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (revealOnLoad && url != "about:blank") {
                    revealOnLoad = false
                    hidePanel()
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                webLoaded = false
                revealOnLoad = false
                showPanel(getString(R.string.status_lost), error.description?.toString())
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // The renderer crashed or was reclaimed; rebuild the activity with a fresh WebView.
                recreate()
                return true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                return try {
                    val chooser = fileChooserParams.createIntent()
                    if (fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        chooser.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    pickFiles.launch(chooser)
                    true
                } catch (_: ActivityNotFoundException) {
                    fileCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val wantsAudio = PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources
                    if (!wantsAudio || !Server.sameOrigin(request.origin, origin)) {
                        request.deny()
                        return@runOnUiThread
                    }
                    val granted = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    } else {
                        pendingWebPermission?.deny()
                        pendingWebPermission = request
                        requestMic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }
        }

        web.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            val uri = Uri.parse(url)
            if (uri.scheme != "http" && uri.scheme != "https") return@setDownloadListener
            try {
                val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
                val request = DownloadManager.Request(uri)
                    .setMimeType(mimeType)
                    .setTitle(name)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            } catch (_: Exception) {
                openExternal(uri)
            }
        }
    }

    private fun setupBack() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (panel.visibility == View.VISIBLE) {
                    if (webLoaded) hidePanel() else moveTaskToBack(true)
                    return
                }
                // Close an open sheet, dialog or menu first, the way Escape does on desktop.
                web.evaluateJavascript(CLOSE_OVERLAY_JS) { result ->
                    if (result?.contains("closed") == true) {
                        web.postDelayed({
                            web.evaluateJavascript(OVERLAY_STILL_OPEN_JS) { stillOpen ->
                                if (stillOpen?.contains("true") == true) navigateBack()
                            }
                        }, 250)
                    } else {
                        navigateBack()
                    }
                }
            }
        })
    }

    private fun navigateBack() {
        if (web.canGoBack()) web.goBack() else moveTaskToBack(true)
    }

    // ---- Native panel ----

    private fun setupButtons() {
        btnContinue.setOnClickListener { hidePanel() }
        btnStart.setOnClickListener { startBoot() }
        btnPair.setOnClickListener { startBoot(forcePair = true) }
        btnStop.setOnClickListener { stopServer() }
        findViewById<Button>(R.id.btn_paste).setOnClickListener { showPasteDialog() }
        findViewById<Button>(R.id.btn_address).setOnClickListener { showAddressDialog() }
        findViewById<Button>(R.id.btn_guide).setOnClickListener { openExternal(Uri.parse(BuildConfig.SETUP_GUIDE_URL)) }
        btnTermux.setOnClickListener {
            val launch = Termux.launchIntent(this)
            if (launch != null) startActivity(launch) else openExternal(Uri.parse(BuildConfig.SETUP_GUIDE_URL))
        }
    }

    private fun showPanel(statusText: String, detailText: String?, busy: Boolean = false) {
        panel.visibility = View.VISIBLE
        web.visibility = View.INVISIBLE
        status.text = statusText
        detail.text = detailText.orEmpty()
        detail.visibility = if (detailText.isNullOrBlank()) View.GONE else View.VISIBLE
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        serverLabel.text = origin

        val local = isLocal
        btnContinue.visibility = if (webLoaded && !busy) View.VISIBLE else View.GONE
        btnStart.visibility = if (busy || (webLoaded && !local)) View.GONE else View.VISIBLE
        btnStart.setText(if (local) R.string.action_start else R.string.action_continue)
        btnPair.visibility = if (local) View.VISIBLE else View.GONE
        btnTermux.visibility = if (local) View.VISIBLE else View.GONE
        btnStop.visibility = if (local && Termux.isInstalled(this)) View.VISIBLE else View.GONE
    }

    private fun hidePanel() {
        panel.visibility = View.GONE
        web.visibility = View.VISIBLE
        web.requestFocus()
    }

    private fun showPasteDialog() {
        val input = dialogInput(getString(R.string.paste_hint))
        val clip = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        val clipText = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (clipText != null && Server.parsePairing(clipText) != null) input.setText(clipText)

        AlertDialog.Builder(this)
            .setTitle(R.string.paste_title)
            .setMessage(R.string.paste_help)
            .setView(padded(input))
            .setPositiveButton(R.string.ok) { _, _ ->
                val pairing = Server.parsePairing(input.text.toString())
                if (pairing == null) {
                    toast(getString(R.string.paste_invalid))
                } else {
                    job?.cancel()
                    loadPairing(pairing.origin ?: origin, pairing.token)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAddressDialog() {
        val input = dialogInput(Server.DEFAULT_URL).apply { setText(origin) }
        AlertDialog.Builder(this)
            .setTitle(R.string.address_title)
            .setMessage(R.string.address_help)
            .setView(padded(input))
            .setPositiveButton(R.string.ok) { _, _ ->
                val next = Server.normalizeOrigin(input.text.toString())
                if (next == null) {
                    toast(getString(R.string.address_invalid))
                    return@setPositiveButton
                }
                if (next != origin) {
                    prefs.edit().putString(PREF_ORIGIN, next).putBoolean(PREF_PAIRED, false).apply()
                    webLoaded = false
                }
                startBoot()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun dialogInput(hintText: String) = EditText(this).apply {
        hint = hintText
        maxLines = 4
        textSize = 14f
    }

    private fun padded(view: View): View {
        val pad = (20 * resources.displayMetrics.density).toInt()
        return FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(view)
        }
    }

    // ---- Helpers ----

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.no_app_for_link))
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        const val ACTION_SERVER_PANEL = "dev.pocketagents.app.action.SERVER_PANEL"
        const val ACTION_PAIR = "dev.pocketagents.app.action.PAIR"
        const val ACTION_RESTART = "dev.pocketagents.app.action.RESTART"

        private const val PREF_ORIGIN = "origin"
        private const val PREF_PAIRED = "paired"
        private const val START_TIMEOUT_MS = 180_000L
        private const val PAIR_TIMEOUT_MS = 90_000L

        private const val OVERLAY_SELECTOR =
            "[role=dialog]:not([data-state=closed]),[role=alertdialog]:not([data-state=closed]),[role=menu],[role=listbox]"

        private const val CLOSE_OVERLAY_JS = """
            (function () {
              var open = document.querySelector('$OVERLAY_SELECTOR');
              if (!open) return 'none';
              window.__pocketBackTarget = open;
              var target = document.activeElement || document.body;
              var init = { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true };
              target.dispatchEvent(new KeyboardEvent('keydown', init));
              target.dispatchEvent(new KeyboardEvent('keyup', init));
              return 'closed';
            })()
        """

        private const val OVERLAY_STILL_OPEN_JS = """
            (function () {
              var el = window.__pocketBackTarget;
              window.__pocketBackTarget = null;
              return !!(el && document.contains(el) && el.getClientRects().length > 0);
            })()
        """
    }
}
