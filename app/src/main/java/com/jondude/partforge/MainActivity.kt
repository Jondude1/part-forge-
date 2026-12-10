package com.jondude.partforge

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import android.view.PixelCopy
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.jondude.partforge.coach.Coach
import com.jondude.partforge.coach.Guide
import com.jondude.partforge.core.Designs
import com.jondude.partforge.core.Prefs
import com.jondude.partforge.engine.Bridge
import com.jondude.partforge.engine.Diag
import com.jondude.partforge.engine.TabletSetup
import com.jondude.partforge.engine.PenActions
import com.jondude.partforge.engine.Engine
import com.jondude.partforge.engine.EngineServer
import com.jondude.partforge.ui.AppScreen
import com.jondude.partforge.ui.PartForgeTheme
import com.jondude.partforge.update.Updater
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume

/**
 * One screen: SolidCraft in a WebView, with PartForge's coach, lessons, measuring and files around it.
 * The WebView lives in [container] for the whole life of the activity, so switching panels or
 * rotating the tablet never reloads the 230 MB engine.
 */
class MainActivity : ComponentActivity() {
    lateinit var container: FrameLayout
        private set
    private var web: WebView? = null
    val bridge = MutableStateFlow<Bridge?>(null)
    /** Set when the WebView's renderer died; the screen offers a reload. */
    val rendererGone = MutableStateFlow(false)
    /** The engine's own error that stopped it, shown with a reload button. */
    val engineCrash = MutableStateFlow<String?>(null)
    val restored = MutableStateFlow<String?>(null)
    val newFile = MutableStateFlow<File?>(null)
    lateinit var designs: Designs
        private set
    val exportDir by lazy { File(filesDir, "exports") }

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        fileCallback?.onReceiveValue(uris.toTypedArray())
        fileCallback = null
    }
    private var bridgeJobs = mutableListOf<Job>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container = FrameLayout(this)
        designs = Designs(File(filesDir, "designs"), File(filesDir, "autosave.json"))
        Coach.screenshot = { screenshot() }
        Coach.guide = { args -> showGuide(args) }
        Coach.hideGuideHook = { lifecycleScope.launch { showGuide(JSONObject().put("clear", true)) } }
        setContent { PartForgeTheme { AppScreen(this) } }

        Engine.refresh(this)
        lifecycleScope.launch {
            Engine.state.collect { s ->
                if (s is Engine.State.Ready && web == null) startEngine()
            }
        }
        // The first download starts by itself on Wi-Fi; on mobile data it waits for a tap.
        if (!Engine.isReady(this) && !isMetered()) installEngine()
        lifecycleScope.launch { Updater.check() }
    }

    private fun isMetered(): Boolean =
        (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    fun installEngine() {
        if (Engine.state.value is Engine.State.Downloading || Engine.state.value is Engine.State.Verifying || Engine.state.value is Engine.State.Unpacking) return
        lifecycleScope.launch { Engine.install(this@MainActivity) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun startEngine() {
        val dir = Engine.dir(this)
        Diag.reset()
        Diag.line("starting the modeler (renderer setting: ${Prefs.renderer})")
        startedAt.value = System.currentTimeMillis()
        val server = EngineServer(this, dir)
        val w = WebView(this)
        val b = Bridge(w, exportDir)
        w.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        w.setBackgroundColor(0xFF14171C.toInt())
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
        }
        w.isFocusable = true
        w.isFocusableInTouchMode = true

        // host.js bridges to Android; pen.js lets the S Pen draw sketch shapes on the part; guide.js
        // draws the coach's tap rings and ghost previews.
        val hostJs = listOf("pf/host.js", "pf/pen.js", "pf/guide.js").joinToString("\n") { f -> assets.open(f).bufferedReader().use { it.readText() } }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(w, "PFNative", setOf(EngineServer.ORIGIN)) { _, message, _, _, _ ->
                message.data?.let { b.onMessage(it) }
            }
        } else {
            w.addJavascriptInterface(LegacyNative { s -> runOnUiThread { b.onMessage(s) } }, "PFNative")
        }
        val docStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (docStart) WebViewCompat.addDocumentStartJavaScript(w, hostJs, setOf(EngineServer.ORIGIN))

        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                server.loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == EngineServer.HOST) return false
                openOutside(request.url)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                Diag.line("page started: " + (url?.substringAfter(EngineServer.HOST) ?: "?"))
                b.reset()
                if (!docStart) view.evaluateJavascript(hostJs, null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                Diag.line("page loaded: " + (url?.substringAfter(EngineServer.HOST) ?: "?"))
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                Diag.line("load error ${error.errorCode} ${error.description}: ${request.url.path}")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                Diag.line("HTTP ${errorResponse.statusCode}: ${request.url.path}")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Diag.line("the WebView process ended" + if (detail.didCrash()) " (crashed)" else " (killed for memory)")
                // The engine's process ran out of memory or crashed. Drop this WebView and offer a reload.
                b.reset()
                container.removeView(view)
                view.destroy()
                if (web === view) web = null
                bridge.value = null
                rendererGone.value = true
                return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR || m.messageLevel() == ConsoleMessage.MessageLevel.WARNING || consoleLines++ < 40) {
                    Diag.line("console ${m.messageLevel().name.lowercase()}: ${m.message()} (${m.sourceId().substringAfterLast('/')}:${m.lineNumber()})")
                }
                return true
            }

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    pickFiles.launch(arrayOf("*/*"))
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    false
                }
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                // Links that open a new window (Donate, Discord, docs) go to the browser, never into PartForge.
                val probe = WebView(this@MainActivity)
                probe.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        openOutside(request.url)
                        v.destroy()
                        return true
                    }
                }
                (resultMsg.obj as? WebView.WebViewTransport)?.webView = probe
                resultMsg.sendToTarget()
                return true
            }
        }

        container.removeAllViews()
        container.addView(w)
        web = w
        bridge.value = b
        rendererGone.value = false
        engineCrash.value = null
        watch(b)
        w.loadUrl(EngineServer.BOOT + "?r=" + Prefs.renderer)
    }

    private fun watch(b: Bridge) {
        bridgeJobs.forEach { it.cancel() }
        bridgeJobs.clear()
        bridgeJobs += lifecycleScope.launch {
            b.ready.collect { ready -> if (ready) onEngineReady(b) }
        }
        bridgeJobs += lifecycleScope.launch {
            b.files.collect { f -> newFile.value = f }
        }
        bridgeJobs += lifecycleScope.launch {
            b.pen.collect { m ->
                val error = m.optString("error")
                if (error.isNotBlank()) toolError.value = "The pen's ${m.optString("what")}: $error"
                else {
                    notice.value = m.optString("label")
                    lastPenShape.value = m.optString("label")
                }
            }
        }
        bridgeJobs += lifecycleScope.launch {
            b.guide.collect { m ->
                if (m.optString("cleared").isNotBlank() && guideRail.value.isEmpty()) Coach.guideOn.value = false
            }
        }
        bridgeJobs += lifecycleScope.launch {
            b.crashed.collect { msg ->
                // A crash before the engine ever started with WebGPU: fall back to WebGL from now on.
                if (msg == null) return@collect
                if (b.usedWebGpu.value == true && Prefs.renderer == "auto" && !everReady) {
                    Prefs.renderer = "webgl"
                    reloadEngine()
                } else {
                    engineCrash.value = msg
                }
            }
        }
        bridgeJobs += lifecycleScope.launch {
            var lastRevision = -1L
            while (true) {
                delay(15_000)
                if (b.ready.value) lastRevision = autosave(b, lastRevision)
            }
        }
    }

    private var everReady = false
    private var consoleLines = 0
    /** When the current engine page started loading, for the loading screen's timer. */
    val startedAt = MutableStateFlow(0L)

    /** Lets the loading screen be set aside to show what the modeler itself is showing. */
    val peek = MutableStateFlow(false)

    private suspend fun onEngineReady(b: Bridge) {
        everReady = true
        runCatching { b.request("ui.home", JSONObject().put("open", false)) }
        applyTablet(b)
        if (!Prefs.welcomed) showWelcome.value = true
        else if (!Prefs.gesturesSeen) showGestures.value = true
        // Bring back the design that was on screen when PartForge last stopped or crashed.
        val empty = runCatching { (b.inspect(false).optJSONArray("timeline")?.length() ?: 0) == 0 }.getOrDefault(false)
        val last = designs.lastAutosave()
        if (empty && last != null && designs.hasFeatures(last.second)) {
            runCatching { b.request("document.import", JSONObject().put("text", last.second).put("name", last.first)) }
                .onSuccess { restored.value = last.first }
        }
    }

    /** Sets SolidCraft's pen and touch preferences from PartForge's Settings. */
    suspend fun applyTablet(b: Bridge? = bridge.value) {
        b ?: return
        runCatching { b.request("ui.prefs", TabletSetup.prefs(Prefs.tablet)) }
            .onSuccess { Diag.line("tablet controls set") }
            .onFailure { Diag.line("tablet controls not set: ${it.message}") }
        web?.evaluateJavascript(TabletSetup.penScript(Prefs.penDraw, Prefs.uiScale.toDouble()), null)
    }

    /** Runs one of the tool rail's tools. */
    suspend fun runTool(t: TabletSetup.Tool) {
        val b = bridge.value ?: return
        runCatching { b.request("ui.start", JSONObject().put("command", t.id)) }
            .onSuccess { r ->
                // SolidCraft says in its status line why a tool can't run (no sketch open, nothing picked).
                val status = (r as? JSONObject)?.optJSONObject("status")
                if (status?.optBoolean("error") == true) toolError.value = status.optString("text")
            }
            .onFailure { toolError.value = "${t.label}: ${it.message}" }
    }

    /** Runs an S Pen Air Action or its keyboard shortcut, and says on screen what it did. */
    suspend fun runPenAction(a: PenActions.Action) {
        val b = bridge.value ?: return
        when (a.kind) {
            PenActions.Kind.TOOL -> { notice.value = a.label; runTool(TabletSetup.Tool(a.command, a.label)) }
            PenActions.Kind.CANCEL -> {
                notice.value = a.label
                runCatching { b.request("ui.cancel") }.onFailure { Diag.line("cancel failed: ${it.message}") }
            }
            PenActions.Kind.VIEW_NEXT, PenActions.Kind.VIEW_PREVIOUS -> {
                viewIndex = PenActions.stepView(viewIndex, if (a.kind == PenActions.Kind.VIEW_NEXT) 1 else -1)
                val (view, name) = PenActions.VIEWS[viewIndex]
                notice.value = name
                runCatching { b.execute("view.apply", JSONObject().put("view", view)) }
                    .onFailure { toolError.value = "$name: ${it.message}" }
            }
        }
    }
    private var viewIndex = 0

    // Lint flags any override of ComponentActivity.dispatchKeyEvent because androidx marks its own
    // override restricted; overriding the platform Activity method is ordinary and supported.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) notePenSignal(event)
        val a = PenActions.match(event.keyCode, event.isShiftPressed)
        if (a != null && bridge.value?.ready?.value == true) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) lifecycleScope.launch { runPenAction(a) }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Lists PartForge's keys on the keyboard shortcut screen (Search or Meta + / on a Samsung keyboard). */
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        val items = PenActions.ALL.map { a ->
            KeyboardShortcutInfo(a.label, a.keyCode, if (a.shift) KeyEvent.META_SHIFT_ON else 0)
        }
        data.add(KeyboardShortcutGroup(getString(R.string.app_name), items))
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
    }

    /**
     * The last few keys the tablet sent PartForge, newest first, shown in Settings so a missing
     * S Pen Air Action is easy to spot: if waving the pen adds nothing here, the tablet never sent it.
     */
    val penSignals = MutableStateFlow<List<String>>(emptyList())
    /** The last shape the S Pen drew, for Settings. */
    val lastPenShape = MutableStateFlow<String?>(null)

    private fun notePenSignal(event: KeyEvent) {
        val name = KeyEvent.keyCodeToString(event.keyCode).removePrefix("KEYCODE_")
        val key = (if (event.isShiftPressed) "Shift+" else "") + name
        val action = PenActions.match(event.keyCode, event.isShiftPressed)?.label
        val from = event.device?.name?.takeIf { it.isNotBlank() } ?: "unknown source"
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val line = "$time  $key from $from" + (action?.let { " → $it" } ?: "")
        Diag.line("key: $line")
        penSignals.value = (listOf(line) + penSignals.value).take(8)
    }

    /** A short note of what an S Pen action just did, shown for a moment. */
    val notice = MutableStateFlow<String?>(null)
    /** A plain-words explanation of a tool, shown while the S Pen hovers over it or after a long press. */
    val hint = MutableStateFlow<String?>(null)
    /** The first-run welcome for someone who has never used CAD. */
    val showWelcome = MutableStateFlow(false)

    /** The gesture guide, shown once when the modeler first opens and from Settings. */
    val showGestures = MutableStateFlow(false)
    /** Why the last tool rail tap did nothing, shown briefly. */
    val toolError = MutableStateFlow<String?>(null)

    /** Whether the large tool buttons show beside the modeler. */
    val toolRail = MutableStateFlow(Prefs.toolRail)
    /** Tool rail buttons the coach is pointing at (tool ids); they glow until tapped. */
    val guideRail = MutableStateFlow<Set<String>>(emptySet())

    /** Shows or takes down the coach's guide, and says what is showing, for the coach. */
    suspend fun showGuide(args: JSONObject): String {
        if (Guide.isClear(args)) {
            guideRail.value = emptySet()
            evalJs("window.__pfGuide && __pfGuide.clear()")
            Coach.guideOn.value = false
            return "cleared"
        }
        val labels = TabletSetup.TOOLS.associate { it.id to it.label }
        val split = Guide.split(args, labels, toolRail.value)
        guideRail.value = split.rail
        var page: JSONObject? = null
        if (split.page.length() > 0) {
            val shown = evalJs("window.__pfGuide ? JSON.stringify(__pfGuide.show(${split.page})) : null")?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (shown == null && split.rail.isEmpty()) return "the modeler isn't ready, so nothing could be shown"
            delay(900) // the page finds the buttons and projects the ghosts
            page = evalJs("window.__pfGuide ? JSON.stringify(__pfGuide.state()) : null")?.let { runCatching { JSONObject(it) }.getOrNull() }
            shown?.optJSONArray("errors")?.let { page?.put("errors", it) }
            if (shown?.optBoolean("ok") == false && shown.optString("error").isNotBlank()) page?.put("errors", org.json.JSONArray().put(shown.optString("error")))
        } else {
            evalJs("window.__pfGuide && __pfGuide.clear()")
        }
        Coach.guideOn.value = split.rail.isNotEmpty() || page?.optBoolean("on") == true
        Diag.line("coach guide: " + Guide.describe(page, split.rail, labels, split.notes))
        return Guide.describe(page, split.rail, labels, split.notes)
    }

    /** Runs a script in the modeler's page and returns its result as text (a JSON string's contents). */
    private suspend fun evalJs(script: String): String? {
        val v = web ?: return null
        val raw = suspendCancellableCoroutine<String?> { cont ->
            try { v.evaluateJavascript(script) { cont.resume(it) } } catch (e: Exception) { cont.resume(null) }
        }
        if (raw == null || raw == "null" || raw == "undefined") return null
        // evaluateJavascript hands back the value as JSON; a string comes quoted.
        return runCatching { org.json.JSONArray("[$raw]").get(0).toString() }.getOrNull()
    }

    /** Writes the design to the autosave file when it has changed. Returns the revision saved. */
    private suspend fun autosave(b: Bridge, lastRevision: Long): Long {
        val doc = runCatching { b.request("document.export") as? JSONObject }.getOrNull() ?: return lastRevision
        val rev = doc.optLong("revision", -1)
        val text = doc.optString("text")
        if (rev == lastRevision || text.isBlank()) return lastRevision
        if (designs.hasFeatures(text)) designs.autosave(doc.optString("name", "Untitled"), rev, text)
        return rev
    }

    fun reloadEngine() {
        web?.let { container.removeView(it); it.destroy() }
        web = null
        bridge.value = null
        everReady = false
        consoleLines = 0
        peek.value = false
        if (Engine.isReady(this)) startEngine()
    }

    fun openOutside(uri: Uri) {
        if (uri.scheme != "https" && uri.scheme != "http") return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(this, "No browser to open that link", Toast.LENGTH_SHORT).show()
        }
    }

    /** A JPEG of the modeling view, for the coach to look at. */
    suspend fun screenshot(): ByteArray? {
        val v = web ?: return null
        if (v.width <= 0 || v.height <= 0) return null
        val loc = IntArray(2)
        v.getLocationInWindow(loc)
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        val ok = suspendCancellableCoroutine { cont ->
            try {
                PixelCopy.request(window, Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height), bmp,
                    { result -> cont.resume(result == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
            } catch (e: Exception) {
                cont.resume(false)
            }
        }
        if (!ok) { bmp.recycle(); return null }
        val scale = minOf(1f, 1280f / maxOf(bmp.width, bmp.height))
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 80, out)
        if (small !== bmp) small.recycle()
        bmp.recycle()
        return out.toByteArray()
    }

    override fun onStop() {
        super.onStop()
        val b = bridge.value ?: return
        if (b.ready.value) lifecycleScope.launch { autosave(b, -2) }
    }

    override fun onDestroy() {
        Coach.screenshot = null
        Coach.guide = null
        Coach.hideGuideHook = null
        web?.destroy()
        web = null
        super.onDestroy()
    }

    /** Only for WebViews too old for message listeners. */
    private class LegacyNative(private val onMessage: (String) -> Unit) {
        @android.webkit.JavascriptInterface
        fun postMessage(s: String) = onMessage(s)
    }
}
