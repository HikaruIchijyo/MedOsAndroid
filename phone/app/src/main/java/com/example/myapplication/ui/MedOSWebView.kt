package com.example.myapplication.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.myapplication.data.ReaderPrefs
import com.example.myapplication.data.effectiveReaderTextZoom
import com.example.myapplication.data.clampReaderPosition
import com.example.myapplication.data.CalculatorCatalogRepository
import com.example.myapplication.data.ArticleHtmlProcessor
import com.example.myapplication.ui.theme.LocalDarkTheme
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * WebView used inside LazyColumn / scrollable parents (QBank explanation, drug
 * sections). Vertical drags must scroll the *outer* list; only horizontal
 * swipes (wide tables) are claimed by the WebView.
 */
private class EmbedWebView(context: Context) : WebView(context) {
    private var startX = 0f
    private var startY = 0f
    private var decided = false
    private var horizontal = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                decided = false
                horizontal = false
                // Never steal the gesture up front — that was the scroll bug.
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!decided) {
                    val dx = abs(event.x - startX)
                    val dy = abs(event.y - startY)
                    if (dx > 10f || dy > 10f) {
                        decided = true
                        // Prefer giving vertical drags to the outer LazyColumn.
                        horizontal = dx > dy * 1.15f
                    }
                }
                parent?.requestDisallowInterceptTouchEvent(decided && horizontal)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                decided = false
                horizontal = false
            }
        }
        return super.onTouchEvent(event)
    }

    override fun overScrollBy(
        deltaX: Int,
        deltaY: Int,
        scrollX: Int,
        scrollY: Int,
        scrollRangeX: Int,
        scrollRangeY: Int,
        maxOverScrollX: Int,
        maxOverScrollY: Int,
        isTouchEvent: Boolean
    ): Boolean {
        // Block vertical internal scrolling so the parent list always moves.
        return super.overScrollBy(
            deltaX,
            0,
            scrollX,
            0,
            scrollRangeX,
            0,
            maxOverScrollX,
            0,
            isTouchEvent
        )
    }

    override fun scrollTo(x: Int, y: Int) {
        super.scrollTo(x, 0)
    }

    override fun scrollBy(x: Int, y: Int) {
        super.scrollBy(x, 0)
    }
}

data class ReaderScrollPosition(
    val scrollY: Int,
    val maxScrollY: Int,
) {
    val progress: Float
        get() = if (maxScrollY <= 0) 1f else scrollY.toFloat() / maxScrollY.toFloat()
}

data class ReaderFindNextRequest(
    val forward: Boolean,
    val requestNonce: Long,
)

enum class ReaderHeightSettlementDecision { RETRY, SETTLE, IGNORE }

private const val READER_HEIGHT_PROBE_RETRY_DELAY_MS = 80L

class ReaderHeightProbeRetryScheduler(
    private val delayMs: Long = READER_HEIGHT_PROBE_RETRY_DELAY_MS,
) {
    private data class ScheduledProbe(
        val documentToken: String,
        val generation: Long,
        val runnable: Runnable,
    )

    private var nextGeneration = 0L
    private var scheduledProbe: ScheduledProbe? = null

    fun schedule(
        documentToken: String,
        postDelayed: (Runnable, Long) -> Unit,
        removeCallbacks: (Runnable) -> Unit,
        onProbe: (String) -> Unit,
    ) {
        val current = scheduledProbe
        if (current?.documentToken == documentToken) return
        current?.let { removeCallbacks(it.runnable) }

        val generation = ++nextGeneration
        val runnable = Runnable {
            if (scheduledProbe?.generation != generation) return@Runnable
            scheduledProbe = null
            onProbe(documentToken)
        }
        scheduledProbe = ScheduledProbe(documentToken, generation, runnable)
        postDelayed(runnable, delayMs)
    }

    fun cancel(removeCallbacks: (Runnable) -> Unit) {
        val current = scheduledProbe ?: return
        scheduledProbe = null
        removeCallbacks(current.runnable)
    }
}

/**
 * Accepts embedded-content heights for the current document only. The first report after a new
 * document (or a deliberate relayout such as a text-zoom change) sets the height, so moving to a
 * shorter question can shrink. Later reports may grow, and may shrink only when the drop is large
 * (a quarter or more): a small shrink is still reflow (a scrollbar, rounding) that would snap back
 * and loop, while a large one means the earlier report measured content that is gone — a blocked
 * image placeholder that was then hidden, for instance.
 */
class EmbeddedHeightTracker(private val tolerancePx: Int = 1) {
    private var documentToken: String? = null
    private var acceptedHeightPx: Int? = null

    init {
        require(tolerancePx >= 0) { "tolerancePx must not be negative" }
    }

    /** Starts a fresh measurement window; the next report for [token] may shrink or grow. */
    fun beginDocument(token: String) {
        documentToken = token
        acceptedHeightPx = null
    }

    fun reset() {
        documentToken = null
        acceptedHeightPx = null
    }

    /** Returns true when the caller should apply [heightPx]. */
    fun accept(heightPx: Int, token: String): Boolean {
        if (heightPx <= 0) return false
        if (documentToken != token) return false
        val previous = acceptedHeightPx
        if (previous == null || heightPx > previous + tolerancePx) {
            acceptedHeightPx = heightPx
            return true
        }
        if (heightPx < previous - (previous / 4).coerceAtLeast(tolerancePx)) {
            acceptedHeightPx = heightPx
            return true
        }
        return false
    }
}

/** Bounds layout probes while still requiring two equal media-free heights normally. */
class ReaderHeightSettlementPolicy(
    private val startedAtMs: Long,
    private val minForcedSettleElapsedMs: Long = 1_200L,
    private val maxProbes: Int = 12,
) {
    private var probes = 0
    private var previousHeightPx: Int? = null
    private var settled = false

    init {
        require(minForcedSettleElapsedMs >= 0L) { "minForcedSettleElapsedMs must not be negative" }
        require(maxProbes > 0) { "maxProbes must be positive" }
    }

    fun observe(
        heightPx: Int,
        mediaPending: Boolean,
        nowMs: Long,
    ): ReaderHeightSettlementDecision {
        if (settled) return ReaderHeightSettlementDecision.IGNORE
        val currentHeight = heightPx.coerceAtLeast(0)
        probes += 1
        val heightStable = previousHeightPx == currentHeight
        previousHeightPx = currentHeight
        val forcedSettleReady = probes >= maxProbes &&
            (nowMs - startedAtMs).coerceAtLeast(0L) >= minForcedSettleElapsedMs
        return if ((heightStable && !mediaPending) || forcedSettleReady) {
            settled = true
            ReaderHeightSettlementDecision.SETTLE
        } else {
            ReaderHeightSettlementDecision.RETRY
        }
    }
}

/**
 * A late page callback cannot consume another document's pending restore.
 * Growing ranges wait unless the saved offset is already reachable; a settled
 * range may clamp the offset for a genuinely short document.
 */
class ReaderPositionRestoreQueue {
    private var pending: Pair<String, Int>? = null

    fun arm(documentToken: String, savedPosition: Int) {
        pending = documentToken to savedPosition
    }

    fun clear() {
        pending = null
    }

    fun hasPending(documentToken: String): Boolean = pending?.first == documentToken

    fun consumeWhenReady(
        documentToken: String,
        maxScrollY: Int,
        rangeStable: Boolean,
    ): Int? {
        val current = pending ?: return null
        if (current.first != documentToken) return null
        val safeMaximum = maxScrollY.coerceAtLeast(0)
        if (!rangeStable && current.second > safeMaximum) return null
        pending = null
        return clampReaderPosition(current.second, safeMaximum)
    }
}

private class FullPageWebView(context: Context) : WebView(context) {
    var onReaderPositionChanged: (ReaderScrollPosition) -> Unit = {}
    private var positionTrackingEnabled = false

    fun suspendPositionTracking() {
        positionTrackingEnabled = false
    }

    fun enablePositionTracking() {
        positionTrackingEnabled = true
        reportPosition()
    }

    fun maximumScrollY(): Int =
        (computeVerticalScrollRange() - computeVerticalScrollExtent()).coerceAtLeast(0)

    fun reportPosition() {
        if (!positionTrackingEnabled) return
        val maximum = maximumScrollY()
        onReaderPositionChanged(
            ReaderScrollPosition(
                scrollY = clampReaderPosition(scrollY, maximum),
                maxScrollY = maximum,
            ),
        )
    }

    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        reportPosition()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        reportPosition()
    }
}

class MedOSWebInterface(
    private val onTermClicked: (String) -> Unit,
    private val onLinkClicked: (String) -> Unit,
    private val onImageOpened: (url: String, title: String, caption: String) -> Unit = { url, _, _ ->
        onLinkClicked("medos-image:$url")
    },
    private val onLocalUtdLinkClicked: (String, String?) -> Unit = { url, _ -> onLinkClicked(url) },
    private val onContentHeightChanged: (heightPx: Int, documentToken: String) -> Unit = { _, _ -> },
    private val onContentHeightProbe: (heightPx: Int, documentToken: String, mediaPending: Boolean) -> Unit =
        { _, _, _ -> },
    private val onSectionChanged: (String, String, String) -> Unit = { _, _, _ -> },
    private val onReaderSelectionChanged: (Boolean) -> Unit = {},
    private val onHighlightTapped: (String) -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onTermClick(term: String) {
        val clean = term.trim()
        if (clean.isNotEmpty()) mainHandler.post { onTermClicked(clean) }
    }

    @JavascriptInterface
    fun onLinkClick(url: String) {
        val clean = url.trim()
        if (clean.isNotEmpty()) mainHandler.post { onLinkClicked(clean) }
    }

    @JavascriptInterface
    fun onLocalUtdLink(url: String, title: String?) {
        val clean = url.trim()
        if (clean.isNotEmpty()) {
            val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            mainHandler.post { onLocalUtdLinkClicked(clean, cleanTitle) }
        }
    }

    /** Fullscreen figure: url + clinical name / caption from surrounding HTML. */
    @JavascriptInterface
    fun onImageOpen(url: String, title: String, caption: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        mainHandler.post {
            onImageOpened(clean, title.trim(), caption.trim())
        }
    }

    @JavascriptInterface
    fun onContentHeight(px: Int, documentToken: String) {
        val token = documentToken.trim()
        if (px > 0 && token.isNotEmpty()) {
            mainHandler.post { onContentHeightChanged(px, token) }
        }
    }

    @JavascriptInterface
    fun onContentHeightProbe(px: Int, documentToken: String, mediaPending: Boolean) {
        val token = documentToken.trim()
        if (px > 0 && token.isNotEmpty()) {
            // Explicit invoke is essential: the bridge method has the same name.
            // Calling it unqualified recursively posts this method forever.
            mainHandler.post { onContentHeightProbe.invoke(px, token, mediaPending) }
        }
    }

    @JavascriptInterface
    fun onSectionChanged(anchorId: String, title: String, documentToken: String) {
        mainHandler.post { onSectionChanged.invoke(anchorId, title, documentToken) }
    }

    @JavascriptInterface
    fun onReaderSelection(hasSelection: Boolean) {
        mainHandler.post { onReaderSelectionChanged.invoke(hasSelection) }
    }

    @JavascriptInterface
    fun onHighlightTap(highlightId: String) {
        val clean = highlightId.trim()
        if (clean.isNotEmpty()) mainHandler.post { onHighlightTapped.invoke(clean) }
    }
}

/** A nonce lets the same outline item be selected repeatedly. */
data class OutlineTarget(
    val anchorId: String,
    val requestNonce: Long,
)

/** Delivers the latest target at most once for each loaded document and nonce. */
class OutlineNavigationQueue {
    private var latest: OutlineTarget? = null
    private var delivered: Pair<String, OutlineTarget>? = null

    fun request(target: OutlineTarget) {
        latest = target
    }

    fun consume(documentToken: String): OutlineTarget? {
        val target = latest ?: return null
        val key = documentToken to target
        if (delivered == key) return null
        delivered = key
        return target
    }
}

private data class WebContentKey(
    val documentIdentity: String?,
    val baseUrl: String,
    val wrappedHtml: String,
)

private data class WebDocumentLoad(
    val contentKey: WebContentKey,
    val token: String,
)

private fun WebView.scrollToOutlineTarget(target: OutlineTarget) {
    val encoded = java.net.URLEncoder.encode(target.anchorId.trim(), "UTF-8").replace("+", "%20")
    if (encoded.isEmpty()) return
    evaluateJavascript("window.__medosScrollToAnchor && window.__medosScrollToAnchor(decodeURIComponent('$encoded'));", null)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MedOSWebView(
    htmlContent: String,
    modifier: Modifier = Modifier,
    baseUrl: String = "file:///android_asset/",
    accentColor: String = "#38BDF8",
    sourceClass: String = "reader",
    /** Stable source-qualified identity for article readers; null keeps legacy content identity. */
    documentIdentity: String? = null,
    /** Opt-in supplied only for calculator metadata in the local UTD pack. */
    localUtdCalculator: Boolean = false,
    autoHeight: Boolean = false,
    minAutoHeight: Dp = 80.dp,
    maxAutoHeight: Dp = 6000.dp,
    /** When set, scrolls the WebView to the element with this id (article outline). */
    scrollToId: String? = null,
    /** Preferred outline navigation API; [OutlineTarget.requestNonce] replays duplicate jumps. */
    outlineTarget: OutlineTarget? = null,
    /** Full-page readers restore this only after the current DOM token is verified. */
    initialScrollPosition: Int? = null,
    onScrollPositionChanged: (ReaderScrollPosition) -> Unit = {},
    onChromeVisibilityChanged: (Boolean) -> Unit = {},
    onSectionChanged: (ReaderSection) -> Unit = {},
    findQuery: String? = null,
    findNextRequest: ReaderFindNextRequest? = null,
    onFindResultChanged: (activeMatch: Int, totalMatches: Int) -> Unit = { _, _ -> },
    onTermClicked: (String) -> Unit,
    onLinkClicked: (String) -> Unit,
    /** Fullscreen figure open with clinical title/caption when available. */
    onImageClicked: ((url: String, title: String, caption: String) -> Unit)? = null,
    /** Enables local highlights/notes overlays for this reader document. */
    readerNotesDocument: ReaderNotesDocument? = null,
) {
    val qbankLease = LocalQbankLease.current
    val guardedMedia = qbankLease != null || sourceClass.startsWith("qbank")
    val currentOnTermClicked by rememberUpdatedState(onTermClicked)
    val currentOnLinkClicked by rememberUpdatedState(onLinkClicked)
    val currentOnImageClicked by rememberUpdatedState(onImageClicked)
    val currentInitialScrollPosition by rememberUpdatedState(initialScrollPosition)
    val currentOnScrollPositionChanged by rememberUpdatedState(onScrollPositionChanged)
    val currentOnChromeVisibilityChanged by rememberUpdatedState(onChromeVisibilityChanged)
    val currentOnSectionChanged by rememberUpdatedState(onSectionChanged)
    val currentOnFindResultChanged by rememberUpdatedState(onFindResultChanged)
    val currentFindQuery by rememberUpdatedState(findQuery)
    val density = LocalDensity.current
    val isDark = LocalDarkTheme.current
    val textZoom = effectiveReaderTextZoom(
        userZoomPercent = ReaderPrefs.textZoom,
        systemFontScale = density.fontScale,
    )
    var measuredHeight by remember { mutableStateOf(minAutoHeight) }
    val embeddedHeightTracker = remember {
        EmbeddedHeightTracker(tolerancePx = with(density) { 2.dp.roundToPx() }.coerceAtLeast(1))
    }
    val preparedArticle = remember(htmlContent) { ArticleHtmlProcessor().prepare(htmlContent) }
    val wrappedHtml = remember(preparedArticle.html, accentColor, sourceClass, isDark, autoHeight, localUtdCalculator) {
        wrapHtml(preparedArticle.html, accentColor, sourceClass, isDark, embedInScrollParent = autoHeight, localUtdCalculator = localUtdCalculator)
    }
    val contentKey = remember(documentIdentity, baseUrl, wrappedHtml) {
        WebContentKey(documentIdentity, baseUrl, wrappedHtml)
    }
    // The native view survives document changes. Its listener must use the same holder;
    // reset the holder on a new load instead of capturing the first document's holder.
    val chromeScrollState = remember { AtomicReference(ReaderChromeScrollState()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var readerSelectionAvailable by remember { mutableStateOf(false) }
    var readerHighlightTapId by remember { mutableStateOf<String?>(null) }
    // The source evaluator uses alert() to explain rejected inputs. A chrome
    // client lets WebView display those original messages instead of suppressing them.
    val calculatorChromeClient = remember { WebChromeClient() }
    val outlineQueue = remember { OutlineNavigationQueue() }
    val positionRestoreQueue = remember { ReaderPositionRestoreQueue() }
    val heightSettlementPolicies = remember {
        mutableMapOf<String, ReaderHeightSettlementPolicy>()
    }
    val heightProbeRetryScheduler = remember { ReaderHeightProbeRetryScheduler() }
    var loadSequence by remember { mutableStateOf(0L) }
    var expectedLoad by remember { mutableStateOf<WebDocumentLoad?>(null) }
    val currentExpectedLoad by rememberUpdatedState(expectedLoad)
    var loadedDocumentToken by remember { mutableStateOf<String?>(null) }
    var loadedContentKey by remember { mutableStateOf<WebContentKey?>(null) }
    val requestedOutlineTarget = outlineTarget ?: scrollToId?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { OutlineTarget(it, requestNonce = 0L) }

    fun attemptReaderPositionRestore(
        view: FullPageWebView,
        documentToken: String,
        rangeStable: Boolean,
    ) {
        view.post {
            if (currentExpectedLoad?.token != documentToken ||
                loadedDocumentToken != documentToken
            ) return@post
            val restored = positionRestoreQueue.consumeWhenReady(
                documentToken = documentToken,
                maxScrollY = view.maximumScrollY(),
                rangeStable = rangeStable,
            ) ?: return@post
            heightSettlementPolicies.remove(documentToken)
            heightProbeRetryScheduler.cancel(view::removeCallbacks)
            view.scrollTo(0, restored)
            view.enablePositionTracking()
            outlineQueue.consume(documentToken)?.let(view::scrollToOutlineTarget)
            val query = currentFindQuery?.trim().orEmpty()
            if (query.isNotEmpty()) view.findAllAsync(query)
        }
    }

    fun scheduleReaderHeightProbe(view: FullPageWebView, documentToken: String) {
        heightProbeRetryScheduler.schedule(
            documentToken = documentToken,
            postDelayed = view::postDelayed,
            removeCallbacks = view::removeCallbacks,
            onProbe = probe@{ scheduledToken ->
                if (currentExpectedLoad?.token != scheduledToken ||
                    loadedDocumentToken != scheduledToken ||
                    heightSettlementPolicies[scheduledToken] == null
                ) return@probe
                view.evaluateJavascript(
                    "window.__medosReportSettledHeight && window.__medosReportSettledHeight();",
                    null,
                )
            },
        )
    }

    fun handleReaderHeightProbe(
        view: FullPageWebView,
        documentToken: String,
        heightPx: Int,
        mediaPending: Boolean,
    ) {
        view.post {
            if (currentExpectedLoad?.token != documentToken ||
                loadedDocumentToken != documentToken
            ) return@post
            val policy = heightSettlementPolicies[documentToken] ?: return@post
            when (policy.observe(heightPx, mediaPending, SystemClock.elapsedRealtime())) {
                ReaderHeightSettlementDecision.RETRY ->
                    scheduleReaderHeightProbe(view, documentToken)
                ReaderHeightSettlementDecision.SETTLE -> {
                    heightSettlementPolicies.remove(documentToken)
                    heightProbeRetryScheduler.cancel(view::removeCallbacks)
                    attemptReaderPositionRestore(view, documentToken, rangeStable = true)
                }
                ReaderHeightSettlementDecision.IGNORE -> Unit
            }
        }
    }

    LaunchedEffect(requestedOutlineTarget, contentKey, loadedContentKey) {
        requestedOutlineTarget?.let(outlineQueue::request)
        if (loadedContentKey == contentKey) {
            loadedDocumentToken?.let { token ->
                if (!positionRestoreQueue.hasPending(token)) {
                    outlineQueue.consume(token)?.let { target -> webViewRef?.scrollToOutlineTarget(target) }
                }
            }
        }
    }

    LaunchedEffect(findQuery, contentKey, loadedContentKey) {
        if (autoHeight || loadedContentKey != contentKey) return@LaunchedEffect
        val query = findQuery?.trim().orEmpty()
        webViewRef?.let { view ->
            if (query.isEmpty()) {
                view.clearMatches()
                currentOnFindResultChanged(0, 0)
            } else {
                view.findAllAsync(query)
            }
        }
    }

    LaunchedEffect(findNextRequest, contentKey, loadedContentKey) {
        if (autoHeight || loadedContentKey != contentKey) return@LaunchedEffect
        findNextRequest?.let { webViewRef?.findNext(it.forward) }
    }

    DisposableEffect(Unit) {
        onDispose {
            val disposedView = webViewRef
            heightProbeRetryScheduler.cancel { runnable -> disposedView?.removeCallbacks(runnable) }
            heightSettlementPolicies.clear()
            embeddedHeightTracker.reset()
            positionRestoreQueue.clear()
            expectedLoad = null
            loadedDocumentToken = null
            loadedContentKey = null
            disposedView?.apply {
                removeJavascriptInterface("AndroidBridge")
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
            webViewRef = null
        }
    }

    val appliedModifier = if (autoHeight) {
        modifier.height(measuredHeight.coerceIn(minAutoHeight, maxAutoHeight))
    } else {
        modifier
    }

    val readerNotes = readerNotesDocument
    val webViewContent: @Composable () -> Unit = {
    AndroidView(
        modifier = if (readerNotes == null) appliedModifier else Modifier.fillMaxSize(),
        factory = { context ->
            val webView: WebView = if (autoHeight) EmbedWebView(context) else FullPageWebView(context)
            webView.apply {
                webViewRef = this
                if (this is FullPageWebView) {
                    onReaderPositionChanged = { position ->
                        currentOnScrollPositionChanged(position)
                        val previous = chromeScrollState.get()
                        val next = reduceReaderChromeVisibility(previous, position.scrollY)
                        chromeScrollState.set(next)
                        if (previous.visible != next.visible) {
                            currentOnChromeVisibilityChanged(next.visible)
                        }
                    }
                    setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
                        if (isDoneCounting) {
                            currentOnFindResultChanged(activeMatchOrdinal, numberOfMatches)
                        }
                    }
                }
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                isVerticalScrollBarEnabled = !autoHeight
                isHorizontalScrollBarEnabled = false
                overScrollMode = if (autoHeight) View.OVER_SCROLL_NEVER else View.OVER_SCROLL_IF_CONTENT_SCROLLS
                isNestedScrollingEnabled = !autoHeight
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                if (guardedMedia) settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                settings.allowFileAccess = true
                settings.allowContentAccess = true
                settings.allowFileAccessFromFileURLs = !guardedMedia
                settings.allowUniversalAccessFromFileURLs = false
                // Pinch-to-zoom for full-page readers (dense tables); off for the
                // inline auto-height snippets so they don't fight the outer scroll.
                settings.builtInZoomControls = !autoHeight
                settings.displayZoomControls = false
                // useWideViewPort honors the device-width viewport meta wrapHtml
                // injects, so the article lays out at screen width and only wide
                // tables overflow into their scrollable .table-container.
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = false
                settings.defaultFontSize = 16
                settings.textZoom = textZoom
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

                addJavascriptInterface(
                    MedOSWebInterface(
                        onTermClicked = { term -> currentOnTermClicked(term) },
                        onLinkClicked = { url -> currentOnLinkClicked(url) },
                        onLocalUtdLinkClicked = { url, title ->
                            currentOnLinkClicked(CalculatorCatalogRepository.routeLocalUtdCalculatorLink(url, title) ?: url)
                        },
                        onImageOpened = { url, title, caption ->
                            currentOnImageClicked?.invoke(url, title, caption)
                                ?: currentOnLinkClicked("medos-image:$url")
                        },
                        onContentHeightChanged = { px, documentToken ->
                            if (autoHeight) {
                                // Only the current document may resize the view, and it may only
                                // grow after its first report; otherwise late or stale reports from
                                // the previous document make the list jump.
                                if (currentExpectedLoad?.token == documentToken &&
                                    embeddedHeightTracker.accept(px, documentToken)
                                ) {
                                    // The intrinsic body box already includes its padding.
                                    val next = with(density) { px.toDp() }
                                        .coerceIn(minAutoHeight, maxAutoHeight)
                                    if (abs(next.value - measuredHeight.value) > 2f) {
                                        measuredHeight = next
                                    }
                                }
                            } else {
                                (webViewRef as? FullPageWebView)?.let { view ->
                                    attemptReaderPositionRestore(view, documentToken, rangeStable = false)
                                    view.reportPosition()
                                }
                            }
                        },
                        onContentHeightProbe = { px, documentToken, mediaPending ->
                            if (!autoHeight) {
                                (webViewRef as? FullPageWebView)?.let { view ->
                                    handleReaderHeightProbe(view, documentToken, px, mediaPending)
                                }
                            }
                        },
                        onSectionChanged = { anchor, title, token ->
                            if (!autoHeight && currentExpectedLoad?.token == token) {
                                currentOnSectionChanged(ReaderSection(anchor, title))
                            }
                        },
                        onReaderSelectionChanged = { hasSelection ->
                            readerSelectionAvailable = hasSelection
                        },
                        onHighlightTapped = { id -> readerHighlightTapId = id },
                    ),
                    "AndroidBridge"
                )

                // Full-page readers keep their own vertical scroll; embeds use EmbedWebView.
                if (!autoHeight) {
                    var startX = 0f
                    var startY = 0f
                    var decided = false
                    var horizontal = false
                    setOnTouchListener { view, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                startX = event.x; startY = event.y
                                decided = false; horizontal = false
                                view.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                            MotionEvent.ACTION_MOVE -> {
                                if (!decided) {
                                    val dx = abs(event.x - startX)
                                    val dy = abs(event.y - startY)
                                    if (dx > 12f || dy > 12f) {
                                        decided = true
                                        horizontal = dx > dy
                                    }
                                }
                                view.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                                view.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                        false
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                        val url = request?.url ?: return null
                        if (guardedMedia) return blockedQbankResponse(url.toString(), qbankLease)
                        if (url.scheme == "file") {
                            val file = java.io.File(url.path.orEmpty()).canonicalFile
                            val cache = context.cacheDir.canonicalFile
                            if (file.toPath().startsWith(java.io.File(cache, "qbank-media-v2").toPath()) ||
                                file.toPath().startsWith(java.io.File(cache, "qbank-content").toPath()))
                                return blockedQbankResponse(url.toString(), null)
                        }
                        return null
                    }

                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val url = request?.url?.toString() ?: return false
                        return dispatchUrl(url)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                        return dispatchUrl(url ?: return false)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        val callbackToken = loadTokenFromUrl(url) ?: return
                        val expected = currentExpectedLoad
                        if (expected?.token != callbackToken) return
                        view?.let { finishedView ->
                            finishedView.evaluateJavascript(readerJavascript(autoHeight), null)
                            finishedView.evaluateJavascript(
                                "(function(){var meta=document.querySelector('meta[name=\"medos-content-token\"]');return meta?meta.getAttribute('content'):'';})()",
                            ) { domToken ->
                                if (domToken.removeSurrounding("\"") != callbackToken ||
                                    currentExpectedLoad?.token != callbackToken
                                ) return@evaluateJavascript
                                loadedDocumentToken = callbackToken
                                loadedContentKey = expected.contentKey
                                finishedView.evaluateJavascript(
                                    "window.__medosReportSettledHeight && window.__medosReportSettledHeight();",
                                    null,
                                )
                                val fullPageView = finishedView as? FullPageWebView
                                val savedPosition = currentInitialScrollPosition
                                if (fullPageView != null && savedPosition != null) {
                                    attemptReaderPositionRestore(
                                        fullPageView,
                                        callbackToken,
                                        rangeStable = false,
                                    )
                                } else {
                                    fullPageView?.enablePositionTracking()
                                    outlineQueue.consume(callbackToken)?.let(finishedView::scrollToOutlineTarget)
                                }
                            }
                        }
                    }

                    private fun dispatchUrl(url: String): Boolean {
                        when (readerNavigationDisposition(url)) {
                            ReaderNavigationDisposition.STAY_IN_DOCUMENT -> return false
                            ReaderNavigationDisposition.BLOCK -> return true
                            ReaderNavigationDisposition.ROUTE_TO_APP -> Unit
                        }

                        // Preserve the original local URL for callers that still route by URL,
                        // while offering typed topic/anchor navigation to newer callers.
                        CalculatorCatalogRepository.routeLocalUtdCalculatorLink(url, null)?.let { route ->
                            currentOnLinkClicked(route)
                            return true
                        }
                        
                        currentOnLinkClicked(url)
                        return true
                    }
                }
            }
        },
        update = { webView ->
            webViewRef = webView
            webView.webChromeClient = if (localUtdCalculator) calculatorChromeClient else null
            if (webView.settings.textZoom != textZoom) {
                webView.settings.textZoom = textZoom
                if (autoHeight) {
                    // A deliberate relayout may shrink the content, so start a fresh window
                    // and report after the reflow settles instead of immediately.
                    (webView.tag as? WebDocumentLoad)?.token?.let(embeddedHeightTracker::beginDocument)
                    webView.postDelayed(
                        { webView.evaluateJavascript("window.__medosReportHeight && window.__medosReportHeight();", null) },
                        120L,
                    )
                } else {
                    webView.post { (webView as? FullPageWebView)?.reportPosition() }
                }
            }
            val activeLoad = webView.tag as? WebDocumentLoad
            if (activeLoad?.contentKey != contentKey) {
                val nextLoad = WebDocumentLoad(contentKey, "medos-${contentKey.hashCode()}-${loadSequence + 1}")
                loadSequence += 1
                expectedLoad = nextLoad
                loadedDocumentToken = null
                loadedContentKey = null
                readerSelectionAvailable = false
                readerHighlightTapId = null
                embeddedHeightTracker.beginDocument(nextLoad.token)
                chromeScrollState.set(ReaderChromeScrollState())
                currentOnChromeVisibilityChanged(true)
                (webView as? FullPageWebView)?.suspendPositionTracking()
                heightProbeRetryScheduler.cancel(webView::removeCallbacks)
                heightSettlementPolicies.clear()
                currentInitialScrollPosition?.let { savedPosition ->
                    positionRestoreQueue.arm(nextLoad.token, savedPosition)
                    heightSettlementPolicies[nextLoad.token] = ReaderHeightSettlementPolicy(
                        startedAtMs = SystemClock.elapsedRealtime(),
                    )
                } ?: positionRestoreQueue.clear()
                webView.tag = nextLoad
                webView.loadDataWithBaseURL(
                    baseUrlForLoad(baseUrl, nextLoad.token),
                    withMedosDocumentToken(wrappedHtml, nextLoad.token),
                    "text/html",
                    "UTF-8",
                    null
                )
            } else if (autoHeight) {
                webView.evaluateJavascript("window.__medosReportHeight && window.__medosReportHeight();", null)
            }
        }
    )
    }
    if (readerNotes == null) {
        webViewContent()
    } else {
        Box(modifier = appliedModifier) {
            webViewContent()
            ReaderNotesHost(
                source = readerNotes.source,
                documentId = readerNotes.documentId,
                documentToken = loadedDocumentToken,
                webView = webViewRef,
                selectionAvailable = readerSelectionAvailable,
                tappedHighlightId = readerHighlightTapId,
                onHighlightTapConsumed = { readerHighlightTapId = null },
            )
        }
    }
}

/** Lets a late WebView callback prove which DOM it actually finished. */
private fun withMedosDocumentToken(html: String, token: String): String {
    val meta = "<meta name=\"medos-content-token\" content=\"$token\">"
    return when {
        html.contains("<head", ignoreCase = true) ->
            Regex("(?is)<head[^>]*>").find(html)?.let { html.replaceRange(it.range.last + 1, it.range.last + 1, meta) } ?: html
        html.contains("<html", ignoreCase = true) ->
            Regex("(?is)<html[^>]*>").find(html)?.let { html.replaceRange(it.range.last + 1, it.range.last + 1, "<head>$meta</head>") } ?: html
        else -> "$meta$html"
    }
}

private fun baseUrlForLoad(baseUrl: String, token: String): String =
    "${baseUrl.substringBefore('#')}#medos-load-$token"

private fun loadTokenFromUrl(url: String?): String? =
    url?.substringAfter("#medos-load-", missingDelimiterValue = "")?.takeIf { it.isNotBlank() }

internal enum class ReaderNavigationDisposition { STAY_IN_DOCUMENT, ROUTE_TO_APP, BLOCK }

/** Top-level navigation policy for the bridge-enabled reader WebView. */
internal fun readerNavigationDisposition(rawUrl: String): ReaderNavigationDisposition {
    val url = rawUrl.trim()
    if (url.startsWith('#')) return ReaderNavigationDisposition.STAY_IN_DOCUMENT
    if (com.example.myapplication.data.SearchService.localContentLocator(url) != null) {
        return ReaderNavigationDisposition.ROUTE_TO_APP
    }
    val scheme = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(url)?.groupValues?.getOrNull(1)?.lowercase()
        ?: return ReaderNavigationDisposition.BLOCK
    return if (scheme in readerRoutedSchemes) ReaderNavigationDisposition.ROUTE_TO_APP
    else ReaderNavigationDisposition.BLOCK
}

private val readerRoutedSchemes = setOf(
    "http", "https", "amboss", "uptodate", "drugs", "firstaid", "calc", "calculator",
    "medos-image", "medos-utd", "medos-utd-resource", "uptodateappaction", "uptodatewebaction",
)

private fun wrapHtml(
    htmlContent: String,
    accentColor: String,
    sourceClass: String,
    isDark: Boolean,
    embedInScrollParent: Boolean = false,
    localUtdCalculator: Boolean = false,
): String {
    val style = readerStyle(accentColor, isDark, embedInScrollParent)
    val script = "<script>${readerJavascript(embedInScrollParent)}</script>"
    // Force a device-width viewport so the page lays out at the phone's width
    // (text wraps to screen, only wide tables overflow into their scrollable
    // .table-container). Source HTML (e.g. AMBOSS) ships its own desktop-width
    // viewport meta; strip it so ours wins — otherwise everything renders wide
    // and the whole article needs horizontal scrolling.
    val viewport = """<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0">"""
    val normalized = prepareReaderSourceScripts(htmlContent, localUtdCalculator)
        .replace(Regex("<meta[^>]*name=[\"']viewport[\"'][^>]*>", RegexOption.IGNORE_CASE), "")
        .trim()
    val head = "$viewport$style$script"
    val bodyClass = if (embedInScrollParent) "$sourceClass medos-embed" else sourceClass

    return when {
        normalized.contains("<html", ignoreCase = true) && normalized.contains("</head>", ignoreCase = true) ->
            normalized.replace(Regex("</head>", RegexOption.IGNORE_CASE)) { "$head</head>" }
        normalized.contains("<html", ignoreCase = true) ->
            "$head$normalized"
        else ->
            """
            <!doctype html>
            <html>
              <head>
                $head
              </head>
              <body class="$bodyClass">$normalized</body>
            </html>
            """.trimIndent()
    }
}

// The bright accents used across the app are tuned for dark backgrounds; on a
// light page they fail contrast, so each maps to a darker sibling of the same hue.
private fun lightAccentFor(accent: String): String = when (accent.uppercase()) {
    "#4ADE80" -> "#15803D"   // green
    "#38BDF8" -> "#0369A1"   // sky/cyan
    "#2DD4BF" -> "#0F766E"   // teal
    "#A78BFA" -> "#6D28D9"   // violet
    "#F472B6" -> "#BE185D"   // pink
    "#F59E0B" -> "#B45309"   // amber
    "#FB7185" -> "#BE123C"   // rose
    else      -> accent
}

private fun readerStyle(accentColor: String, isDark: Boolean, embedInScrollParent: Boolean = false): String {
    val accent = if (isDark) accentColor else lightAccentFor(accentColor)
    val vars = if (isDark) """
                color-scheme: dark;
                --accent: $accent;
                --bg: #070B12;
                --surface: #111827;
                --surface-2: #1B2637;
                --text: #E5EDF7;
                --muted: #A6B3C5;
                --border: #2B3A4F;
                --table-bg: rgba(17, 24, 39, 0.82);
                --callout-bg: rgba(27, 38, 55, 0.72);
                --term: #F472B6;
                --amboss-term: #2DD4BF;
    """ else """
                color-scheme: light;
                --accent: $accent;
                --bg: #FAFAF7;
                --surface: #FFFFFF;
                --surface-2: #E8EEF7;
                --text: #0F172A;
                --muted: #5A6A80;
                --border: #CDD5E0;
                --table-bg: #FFFFFF;
                --callout-bg: #EEF2F9;
                --term: #BE185D;
                --amboss-term: #0F766E;
    """
    // Embeds sit inside LazyColumn — body must not create its own vertical scroller.
    val bodyOverflowY = if (embedInScrollParent) "hidden" else "auto"
    val bodyPadding = if (embedInScrollParent) "10px 12px 14px" else "20px clamp(16px, 3vw, 32px) 40px"
    val bodyFontSize = if (embedInScrollParent) "16px" else "18px"
    return """
        <style>
            :root {
$vars
            }
            * {
                box-sizing: border-box !important;
            }
            html {
                width: 100% !important;
                font-size: $bodyFontSize !important;
                /* FIXED: overflow-x only on html, NOT on body — body must allow
                   children (like .table-container) to overflow and scroll */
                overflow-x: hidden !important;
                background: var(--bg) !important;
            }
            body {
                width: 100% !important;
                min-height: 100% !important;
                max-width: 84ch !important;
                margin: 0 auto !important;
                padding: $bodyPadding !important;
                /* FIXED: visible so .table-container can scroll horizontally */
                overflow-x: visible !important;
                overflow-y: $bodyOverflowY !important;
                background: var(--bg) !important;
                color: var(--text) !important;
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif !important;
                font-size: $bodyFontSize !important;
                line-height: 1.68 !important;
                word-break: normal !important;
                overflow-wrap: anywhere !important;
            }
            ${if (embedInScrollParent) "html, html body { height: auto !important; min-height: 0 !important; } html body { display: flow-root !important; }" else ""}
            p, li, td, th, div {
                color: var(--text) !important;
                line-height: 1.68 !important;
            }
            p, li, dd, dt { font-size: 1rem !important; }
            h1, h2, h3, h4, h5, h6 {
                color: var(--accent) !important;
                line-height: 1.24 !important;
                letter-spacing: 0 !important;
                text-transform: none !important;
                margin: 1.2em 0 0.48em !important;
            }
            h1 { font-size: 1.42rem !important; }
            h2 { font-size: 1.26rem !important; }
            h3 { font-size: 1.12rem !important; }
            ${readerClinicalLayoutCss()}
            /* UWorld/AMBOSS reference-library articles use <span class="article-body-header">
               for headings and ship light-mode CSS; force readable dark-theme colors. */
            .article-body-header, .article-body-headers, .article-body-subheader {
                color: var(--accent) !important;
                display: block !important;
                font-weight: 800 !important;
                font-size: 1.2rem !important;
                margin: 1.3em 0 0.5em !important;
                text-transform: none !important;
                background: transparent !important;
            }
            .article-body-subheader { font-size: 1.06rem !important; }
            /* High-specificity (html body …) so it beats the article's own
               light-mode text rules (e.g. body{color:#000}) which otherwise win. */
            html body, html body p, html body li, html body dd, html body dt,
            html body td, html body th, html body .article-body, html body .article-content {
                color: var(--text) !important;
            }
            /* Local reader highlights: translucent amber that reads on both themes;
               the text color is inherited so contrast never drops below the article's. */
            mark.medos-user-highlight {
                background: rgba(250, 204, 21, 0.34) !important;
                color: inherit !important;
                border-radius: 3px !important;
                padding: 0 !important;
                -webkit-box-decoration-break: clone;
                box-decoration-break: clone;
            }
            mark.medos-user-highlight:active {
                background: rgba(250, 204, 21, 0.52) !important;
            }
            a {
                color: var(--accent) !important;
                text-decoration: none !important;
                border-bottom: 1px solid color-mix(in srgb, var(--accent), transparent 45%) !important;
            }
            img, picture, video, canvas, svg {
                width: auto !important;
                height: auto !important;
                max-width: 100% !important;
                border-radius: 8px !important;
            }
            figure, .figure, .graphic, .cntnt {
                width: 100% !important;
                margin-left: 0 !important;
                margin-right: 0 !important;
            }
            /* FIXED: .table-container scrolls horizontally;
               table itself expands to content width */
            .table-container {
                display: block !important;
                width: 100% !important;
                overflow-x: auto !important;
                -webkit-overflow-scrolling: touch !important;
                margin: 16px 0 !important;
                /* keep the scrollbar visible so user knows table is scrollable */
                scrollbar-width: thin !important;
                border-radius: 8px !important;
            }
            table {
                width: max-content !important;
                min-width: 100% !important;
                max-width: none !important;
                border-collapse: collapse !important;
                background: var(--table-bg) !important;
                border: 1px solid var(--border) !important;
                border-radius: 8px !important;
                table-layout: auto !important;
            }
            
            /* UpToDate specific table styles */
            .utd-reader table, .utd-graphic table {
                font-size: 14px !important;
                line-height: 1.4 !important;
            }
            .utd-reader th, .utd-reader td {
                padding: 6px 8px !important;
                min-width: 80px !important;
            }
            
            /* AMBOSS specific styles */
            .amboss-reader .amboss-term {
                color: var(--amboss-term) !important;
                border-bottom: 1px dotted var(--amboss-term) !important;
                cursor: pointer;
            }
            th, td {
                border: 1px solid var(--border) !important;
                padding: 9px 12px !important;
                vertical-align: top !important;
                min-width: 110px !important;
                white-space: normal !important;
                word-break: normal !important;
                word-wrap: normal !important;
                overflow-wrap: normal !important;
            }
            th, thead td {
                color: var(--accent) !important;
                background: var(--surface-2) !important;
                font-weight: 700 !important;
                white-space: nowrap !important;
            }
            blockquote, .box, .callout, .warning, .pearl {
                background: var(--callout-bg) !important;
                border-left: 3px solid var(--accent) !important;
                border-radius: 8px !important;
                margin: 14px 0 !important;
                padding: 12px 14px !important;
            }
            .amboss-term, .glossary, abbr {
                color: var(--term) !important;
                border-bottom: 1px dotted var(--term) !important;
            }
            .medos-ref-term {
                cursor: pointer !important;
                text-decoration: none !important;
            }
            .ref, sup, .citation {
                color: var(--muted) !important;
            }
            .medos-media-unavailable {
                padding: 16px !important;
                color: var(--muted) !important;
                background: var(--surface-2) !important;
                border: 1px solid var(--border) !important;
                border-radius: 8px !important;
            }
        </style>
    """.trimIndent()
}

internal fun readerPendingMediaJavascript(): String = """
    function hasPendingMedia() {
        return Array.prototype.some.call(
            document.querySelectorAll('img, video, audio'),
            function(media) {
                if (media.tagName === 'IMG') return !media.complete;
                return !media.error && media.readyState < 1;
            }
        );
    }
""".trimIndent()

/** Phone-first clinical article layout shared by UTD topics and graphic dialogs. */
internal fun readerClinicalLayoutCss(): String = """
            html body p {
                margin-block: 0 0.9em !important;
            }
            html body p:empty {
                display: none !important;
            }
            .utd-reader .medos-section-heading {
                margin: 1.75em 0 0.85em !important;
                padding: 0 0 0.48em !important;
                border-bottom: 2px solid color-mix(in srgb, var(--accent), transparent 42%) !important;
            }
            .utd-reader .medos-section-heading > .medos-heading-label {
                display: block !important;
                color: var(--accent) !important;
                font-size: 1.3rem !important;
                font-weight: 850 !important;
                line-height: 1.22 !important;
                letter-spacing: 0.01em !important;
                text-transform: none !important;
            }
            .utd-reader .medos-section-heading > .headingEndMark {
                display: none !important;
            }
            .utd-reader .medos-section-heading.medos-heading-level-3,
            .utd-reader .medos-section-heading.medos-heading-level-4,
            .utd-reader .medos-section-heading.medos-heading-level-5,
            .utd-reader .medos-section-heading.medos-heading-level-6 {
                border-bottom-width: 1px !important;
                margin-top: 1.4em !important;
            }
            .utd-reader .medos-section-heading.medos-heading-level-3 > .medos-heading-label,
            .utd-reader .medos-section-heading.medos-heading-level-4 > .medos-heading-label,
            .utd-reader .medos-section-heading.medos-heading-level-5 > .medos-heading-label,
            .utd-reader .medos-section-heading.medos-heading-level-6 > .medos-heading-label {
                font-size: 1.12rem !important;
            }
            .utd-reader .medos-lead-paragraph {
                margin: 1.25em 0 1em !important;
                padding: 0.15em 0 0.15em 0.85em !important;
                border-left: 3px solid color-mix(in srgb, var(--accent), transparent 24%) !important;
            }
            .utd-reader .medos-lead-paragraph > .medos-heading-label {
                display: block !important;
                color: var(--accent) !important;
                font-size: 1.08rem !important;
                font-weight: 800 !important;
                line-height: 1.3 !important;
                margin-bottom: 0.38em !important;
            }
            .utd-reader .medos-lead-paragraph > .headingEndMark {
                display: none !important;
            }
            .utd-reader p[class*="bulletIndent"] {
                position: relative !important;
                margin-block: 0.62em !important;
                padding-left: 1.42em !important;
            }
            .utd-reader .bulletIndent2 { margin-left: 0.9em !important; }
            .utd-reader .bulletIndent3 { margin-left: 1.8em !important; }
            .utd-reader .bulletIndent4,
            .utd-reader .bulletIndent5 { margin-left: 2.35em !important; }
            .utd-reader p[class*="bulletIndent"] > .glyph {
                position: absolute !important;
                left: 0.08em !important;
                top: 0 !important;
                width: 1em !important;
                color: var(--accent) !important;
                font-weight: 800 !important;
                text-align: center !important;
            }
            .utd-reader ul, .utd-reader ol {
                margin: 0.65em 0 1em !important;
                padding-inline-start: 1.45em !important;
            }
            .utd-reader li + li { margin-top: 0.48em !important; }
            .utd-reader li::marker { color: var(--accent) !important; font-weight: 800 !important; }
            .table-container.medos-scrollable::before {
                content: "Swipe table horizontally";
                display: block !important;
                padding: 7px 10px !important;
                color: var(--muted) !important;
                background: var(--surface-2) !important;
                border: 1px solid var(--border) !important;
                border-bottom: 0 !important;
                font-size: 0.78rem !important;
                font-weight: 650 !important;
            }
            .table-container:focus-visible {
                outline: 3px solid color-mix(in srgb, var(--accent), transparent 40%) !important;
                outline-offset: 2px !important;
            }
            table caption {
                caption-side: top !important;
                padding: 10px 12px !important;
                color: var(--text) !important;
                background: var(--surface) !important;
                font-weight: 750 !important;
                text-align: start !important;
            }
            table thead th, table thead td {
                position: sticky !important;
                top: 0 !important;
                z-index: 1 !important;
            }
            table tbody tr:nth-child(even) td {
                background: color-mix(in srgb, var(--surface-2), transparent 55%) !important;
            }
            figure, .figure, .media-container, .image-container {
                max-width: 100% !important;
                margin: 1.25em 0 !important;
                padding: 10px !important;
                overflow: hidden !important;
                background: var(--surface) !important;
                border: 1px solid var(--border) !important;
                border-radius: 12px !important;
            }
            .utd-reader img, .utd-graphic img, figure img, .figure img {
                display: block !important;
                max-width: 100% !important;
                max-height: 72vh !important;
                margin-inline: auto !important;
                object-fit: contain !important;
                background: var(--surface) !important;
            }
            figcaption, .caption, .figcaption, [class*="caption" i] {
                display: block !important;
                margin-top: 0.7em !important;
                color: var(--muted) !important;
                font-size: 0.9rem !important;
                line-height: 1.45 !important;
            }
""".trimIndent()

/** Idempotent DOM enhancement for responsive tables and clinically captioned media. */
internal fun readerArticleEnhancementJavascript(): String = """
            function enhanceArticleMedia() {
                document.querySelectorAll('table').forEach(function(table) {
                    var wrapper = table.parentElement;
                    if (!wrapper || !wrapper.classList.contains('table-container')) {
                        wrapper = document.createElement('div');
                        wrapper.className = 'table-container';
                        table.parentNode.insertBefore(wrapper, table);
                        wrapper.appendChild(table);
                    }
                    var caption = table.querySelector('caption');
                    var label = caption ? cleanFigureText(caption.textContent) : 'Scrollable clinical table';
                    wrapper.setAttribute('role', 'region');
                    wrapper.setAttribute('tabindex', '0');
                    wrapper.setAttribute('aria-label', label || 'Scrollable clinical table');
                    window.requestAnimationFrame(function() {
                        wrapper.classList.toggle('medos-scrollable', table.scrollWidth > wrapper.clientWidth + 1);
                    });
                });
                document.querySelectorAll('img').forEach(function(image) {
                    if (!image.hasAttribute('loading')) image.setAttribute('loading', 'lazy');
                    if (!image.hasAttribute('decoding')) image.setAttribute('decoding', 'async');
                    if (!image.__medosErrorBound) {
                        image.__medosErrorBound = true;
                        var unavailable = function() {
                            if (image.__medosUnavailable) return;
                            image.__medosUnavailable = true;
                            var notice = document.createElement('div');
                            notice.className = 'medos-media-unavailable';
                            notice.setAttribute('role', 'status');
                            var label = cleanFigureText(image.getAttribute('alt'));
                            notice.textContent = (label ? label + ': ' : '') +
                                'Image unavailable in the installed pack. Re-import the source media to view it.';
                            image.insertAdjacentElement('afterend', notice);
                            image.style.display = 'none';
                            // Hiding the placeholder changes the intrinsic height; report it now
                            // so an embedded reader can shrink instead of keeping the gap.
                            if (typeof window.__medosReportHeight === 'function') {
                                window.__medosReportHeight();
                                window.requestAnimationFrame(window.__medosReportHeight);
                            }
                        };
                        image.addEventListener('error', unavailable, { once: true });
                        if (image.complete && image.naturalWidth === 0 && image.getAttribute('src')) unavailable();
                    }
                });
                document.querySelectorAll('figure').forEach(function(figure) {
                    if (!figure.hasAttribute('role')) figure.setAttribute('role', 'group');
                    var caption = figure.querySelector('figcaption');
                    if (caption && !figure.hasAttribute('aria-label')) {
                        figure.setAttribute('aria-label', cleanFigureText(caption.textContent));
                    }
                });
            }
""".trimIndent()

/** Embedded readers measure intrinsic content; a viewport floor would create a resize loop. */
internal fun readerMeasuredHeightJavascript(embedInScrollParent: Boolean): String = if (embedInScrollParent) """
    function measuredHeight() {
        var body = document.body;
        if (!body) return 0;
        return Math.ceil(Math.max(body.getBoundingClientRect().height || 0, body.offsetHeight || 0));
    }
""".trimIndent() else """
    function measuredHeight() {
        var body = document.body;
        var doc = document.documentElement;
        if (!body || !doc) return 0;
        return Math.max(body.scrollHeight || 0, body.offsetHeight || 0,
            doc.clientHeight || 0, doc.scrollHeight || 0, doc.offsetHeight || 0);
    }
""".trimIndent()

private fun readerJavascript(embedInScrollParent: Boolean = false): String {
    // Embeds sit inside another scroll surface; only full-page readers report selections.
    val selectionListeners = if (embedInScrollParent) "" else
        "document.addEventListener('selectionchange', scheduleMedosSelectionReport);" +
            "document.addEventListener('touchend', scheduleMedosSelectionReport, { passive: true });" +
            "document.addEventListener('mouseup', scheduleMedosSelectionReport);"
    return """
        (function() {
            function installMedosReader() {
            if (window.__medosReaderInstalled === true) return;
            if (!document.body) {
                document.addEventListener('DOMContentLoaded', installMedosReader, { once: true });
                return;
            }
            window.__medosReaderInstalled = true;

            function contentToken() {
                var meta = document.querySelector('meta[name="medos-content-token"]');
                return meta ? String(meta.getAttribute('content') || '') : '';
            }
            ${readerMeasuredHeightJavascript(embedInScrollParent)}
            var readerInstalledAt = Date.now();
            function reportHeight() {
                try {
                    if (!window.AndroidBridge || !AndroidBridge.onContentHeight) return;
                    // A still-loading document can measure a blocked image at its placeholder
                    // size, which would leave a long empty card. Wait for load, but never hold
                    // the layout hostage to a stalled subresource.
                    if (document.readyState !== 'complete' && Date.now() - readerInstalledAt < 1500) return;
                    var height = measuredHeight();
                    var token = contentToken();
                    if (height > 0 && token) {
                        var px = Math.ceil(height * (window.devicePixelRatio || 1));
                        AndroidBridge.onContentHeight(px, token);
                    }
                } catch (err) {}
            }
            window.__medosReportHeight = reportHeight;

            var settleGeneration = 0;
            ${readerPendingMediaJavascript()}
            function reportSettledHeight() {
                var generation = ++settleGeneration;
                window.requestAnimationFrame(function() {
                    window.requestAnimationFrame(function() {
                        if (generation !== settleGeneration) return;
                        var after = measuredHeight();
                        reportHeight();
                        var token = contentToken();
                        if (after > 0 && token && window.AndroidBridge && AndroidBridge.onContentHeightProbe) {
                            AndroidBridge.onContentHeightProbe(
                                Math.ceil(after * (window.devicePixelRatio || 1)),
                                token,
                                hasPendingMedia()
                            );
                        }
                    });
                });
            }
            window.__medosReportSettledHeight = reportSettledHeight;

            ${readerArticleEnhancementJavascript()}
            enhanceArticleMedia();
            ${readerSectionTrackingJavascript()}

            // Also catch dynamically injected tables
            if (window.MutationObserver) {
                var obs = new MutationObserver(function() {
                    enhanceArticleMedia();
                    rebuildReaderSections();
                    reportHeight();
                });
                obs.observe(document.body, { childList: true, subtree: true });
            }
            window.addEventListener('resize', enhanceArticleMedia);

            document.querySelectorAll('img, video, audio').forEach(function(media) {
                var onMediaReady = function() {
                    rebuildReaderSections();
                    reportHeight();
                    reportSettledHeight();
                };
                media.addEventListener('load', onMediaReady, { once: false });
                media.addEventListener('error', onMediaReady, { once: false });
                media.addEventListener('loadedmetadata', onMediaReady, { once: false });
            });
            reportHeight();
            setTimeout(reportHeight, 100);
            setTimeout(reportHeight, 350);
            // Past the still-loading grace in reportHeight, so a stalled subresource that keeps
            // readyState below complete still gets measured.
            setTimeout(reportHeight, 1600);
            setTimeout(reportSettledHeight, 900);
            window.addEventListener('load', reportSettledHeight, { once: true });

            window.__medosScrollToAnchor = function(rawId) {
                var id = String(rawId || '').replace(/^#/, '');
                try { id = decodeURIComponent(id); } catch (err) {}
                var el = document.getElementById(id) || document.getElementsByName(id)[0];
                if (!el) return false;
                var body = el.nextElementSibling;
                if (body && body.classList && body.classList.contains('medos-closed')) {
                    if (window.medosOpenAccordion) window.medosOpenAccordion(el, true);
                    else { body.classList.remove('medos-closed'); el.classList.remove('medos-closed'); }
                }
                el.scrollIntoView({ behavior: 'smooth', block: 'start' });
                return true;
            };

            function findAnchor(node) {
                while (node && node !== document.body) {
                    if (node.tagName === 'A') return node;
                    node = node.parentElement;
                }
                return null;
            }

            function findMedia(node) {
                while (node && node !== document.body) {
                    if (node.tagName === 'IMG' || node.tagName === 'VIDEO' || node.tagName === 'AUDIO') return node;
                    node = node.parentElement;
                }
                return null;
            }

            function findTerm(node) {
                while (node && node !== document.body) {
                    if ((node.classList &&
                         (node.classList.contains('amboss-term') ||
                          node.classList.contains('glossary'))) ||
                        node.tagName === 'ABBR') {
                        return node.getAttribute('title') || node.textContent || '';
                    }
                    node = node.parentElement;
                }
                return '';
            }

            // Desktop amboss_reader workflow: data-source → Images/<file>, prefer big_.
            function upgradeToBig(path) {
                return String(path || '')
                    .replace(/(^|\/)thumb_/ig, '$1big_')
                    .replace(/(^|\/)small_/ig, '$1big_');
            }
            function normalizeAmbossImageSource(raw) {
                if (!raw) return '';
                var value = String(raw).trim();
                if (!value || value.indexOf('data:') === 0) return '';
                if (/^L[0-9a-fA-F]{8,}$/.test(value)) return ''; // internal token, not a file
                var match = value.match(/(?:^|\/)([^\/?#]+\.(?:jpe?g|png|gif|webp))(?:\?[^#]*)?$/i);
                if (!match) return '';
                var name = upgradeToBig(match[1]);
                if (/\/(?:Media|media)\//.test(value) || /^(?:Media|media)\//.test(value)) {
                    return 'Media/' + name;
                }
                // Default AMBOSS / UWorld library folder (desktop → /amboss/image/<name>).
                return 'Images/' + name;
            }
            // Keep inline thumbs for reading. On click, resolve data-source → Images/big_*.
            function bestImageUrl(media) {
                var node = media;
                while (node && node !== document.body) {
                    var ds = node.getAttribute && (node.getAttribute('data-source') || node.getAttribute('data-src'));
                    var fromDs = normalizeAmbossImageSource(ds || '');
                    if (fromDs) return fromDs;
                    node = node.parentElement;
                }
                var attrSrc = media.getAttribute('src') || '';
                // Prefer file path on the attribute (not the rendered data: thumb).
                var fromAttr = normalizeAmbossImageSource(attrSrc);
                if (fromAttr) return fromAttr;
                var parentA = findAnchor(media);
                var parentHref = parentA ? (parentA.getAttribute('href') || '') : '';
                var fromHref = normalizeAmbossImageSource(parentHref);
                if (fromHref) return fromHref;
                // Last resort only: embedded data URI thumb.
                return media.currentSrc || media.src || attrSrc || parentHref || '';
            }
            function cleanFigureText(value) {
                return String(value || '').replace(/\s+/g, ' ').trim();
            }
            /** Clinical name / explanation from alt, title, figcaption, nearby caption. */
            function figureMeta(media) {
                var alt = cleanFigureText(media.getAttribute('alt'));
                var titleAttr = cleanFigureText(media.getAttribute('title'));
                var aria = cleanFigureText(media.getAttribute('aria-label'));
                var figCap = '';
                var figure = media.closest && media.closest('figure');
                if (figure) {
                    var fc = figure.querySelector('figcaption');
                    if (fc) figCap = cleanFigureText(fc.textContent);
                }
                var nearCap = '';
                var host = media.closest && media.closest(
                    '[data-source], .media, .figure, .image, .media-container, .image-container, li, td, div'
                );
                if (host) {
                    var capEl = host.querySelector(
                        'figcaption, .caption, .figcaption, [class*="caption"], [class*="Caption"]'
                    );
                    if (capEl && !media.contains(capEl)) {
                        nearCap = cleanFigureText(capEl.textContent);
                    }
                }
                if (!nearCap) {
                    var sib = media.nextElementSibling;
                    var hops = 0;
                    while (sib && hops < 3) {
                        var tag = (sib.tagName || '').toUpperCase();
                        var cls = sib.className || '';
                        if (tag === 'FIGCAPTION' || tag === 'P' || tag === 'SPAN' ||
                            /caption/i.test(cls) || /legend/i.test(cls)) {
                            var t = cleanFigureText(sib.textContent);
                            if (t.length >= 3 && t.length <= 800) { nearCap = t; break; }
                        }
                        sib = sib.nextElementSibling;
                        hops += 1;
                    }
                }
                var caption = figCap || nearCap || '';
                var name = alt || titleAttr || aria || '';
                var title = name || caption || 'Figure';
                if (!name && caption) caption = '';
                if (caption && caption === title) caption = '';
                return {
                    title: title.slice(0, 220),
                    caption: caption.slice(0, 900)
                };
            }

            // UpToDate offline bridge — mirrors desktop utd_reader._NAV_BRIDGE.
            window.appAction = window.appAction || function(payload) {
                try {
                    var data = typeof payload === 'string' ? JSON.parse(payload) : payload;
                    AndroidBridge.onLinkClick('medos-utd://' + encodeURIComponent(JSON.stringify(data)));
                } catch (err) {}
            };
            window.onBodyLoad = window.onBodyLoad || function() {};
            window.getResource = window.getResource || function(r) {
                AndroidBridge.onLinkClick('medos-utd-resource://' + encodeURIComponent(String(r || '')));
            };

            function isImageHref(href) {
                if (!href) return false;
                var h = String(href).trim();
                if (h.indexOf('data:image') === 0) return true;
                if (/^medos-image:/i.test(h)) return true;
                // Strip query/hash for extension checks.
                var path = h.split('#')[0].split('?')[0];
                if (/\.(png|jpe?g|gif|webp|svg|bmp)$/i.test(path)) return true;
                // AMBOSS / UWorld offline media folders.
                if (/\/(?:images|Images|media|Media|figures|Figures)\//i.test(path)) return true;
                return false;
            }

            document.addEventListener('click', function(e) {
                // Prefer image/figure open over parent <a> navigation (AMBOSS lightboxes).
                var media = findMedia(e.target);
                if (media) {
                    var parentA = findAnchor(media);
                    var parentHref = parentA ? (parentA.getAttribute('href') || '') : '';
                    // UpToDate graphic actions (not plain Images/ file links).
                    if (parentHref.indexOf('uptodateappaction') === 0 ||
                        parentHref.indexOf('graphicRef') >= 0 ||
                        (parentHref.indexOf('javascript:') === 0 && parentHref.indexOf('appAction') >= 0)) {
                        e.preventDefault();
                        AndroidBridge.onLinkClick(parentHref);
                        return;
                    }
                    var imageUrl = bestImageUrl(media);
                    if (imageUrl) {
                        e.preventDefault();
                        e.stopPropagation();
                        var meta = figureMeta(media);
                        if (window.AndroidBridge && AndroidBridge.onImageOpen) {
                            AndroidBridge.onImageOpen(imageUrl, meta.title, meta.caption);
                        } else {
                            AndroidBridge.onLinkClick('medos-image:' + imageUrl);
                        }
                        return;
                    }
                }

                var anchor = findAnchor(e.target);
                if (anchor) {
                    var href = anchor.getAttribute('href') || '';
                    if (href.indexOf('#') === 0) {
                        e.preventDefault();
                        window.__medosScrollToAnchor(href);
                        return;
                    }
                    if (isImageHref(href)) {
                        e.preventDefault();
                        var imgInA = anchor.querySelector && anchor.querySelector('img');
                        var metaA = imgInA ? figureMeta(imgInA) : { title: cleanFigureText(anchor.textContent) || 'Figure', caption: '' };
                        var openUrl = imgInA ? (bestImageUrl(imgInA) || href) : href;
                        if (window.AndroidBridge && AndroidBridge.onImageOpen) {
                            AndroidBridge.onImageOpen(openUrl, metaA.title || 'Figure', metaA.caption || '');
                        } else {
                            AndroidBridge.onLinkClick('medos-image:' + openUrl);
                        }
                        return;
                    }
                    if (href.indexOf('uptodateappaction') === 0 ||
                        href.indexOf('javascript:') === 0 ||
                        href.indexOf('medos-utd://') === 0) {
                        e.preventDefault();
                        if (href.indexOf('javascript:') === 0) {
                            var m = href.match(/appAction\s*\((.+)\)/);
                            if (m) {
                                try {
                                    var d = JSON.parse(m[1]);
                                    AndroidBridge.onLinkClick('medos-utd://' + encodeURIComponent(JSON.stringify(d)));
                                } catch (err) {}
                                return;
                            }
                        }
                        AndroidBridge.onLinkClick(href);
                        return;
                    }
                    e.preventDefault();
                    var localHref = anchor.href || href;
                    if (/^file:/i.test(localHref) && /(?:uptodate|topic|article)/i.test(localHref) &&
                        window.AndroidBridge && AndroidBridge.onLocalUtdLink) {
                        AndroidBridge.onLocalUtdLink(localHref, cleanFigureText(anchor.getAttribute('title') || anchor.textContent));
                        return;
                    }
                    AndroidBridge.onLinkClick(href);
                    return;
                }
                var term = findTerm(e.target);
                if (term) {
                    e.preventDefault();
                    AndroidBridge.onTermClick(term);
                }
            }, true);

            // NOTE: free-text selection intentionally does NOT auto-trigger a glossary
            // lookup any more. Selecting a word/phrase now shows the native Android
            // text-selection menu (Copy, Share, Web search, and "Search MedOS" via the
            // PROCESS_TEXT action) so the user chooses what to do. Tapping an underlined
            // term still opens its concept card via the click handler above.

            // ---- Local highlights and notes -------------------------------------
            // Highlights are stored by the app as element-path + character offsets.
            // Element paths survive text-node splitting (marks) and normalization,
            // and the page text itself is never mutated: marks wrap the existing text.
            var MEDOS_HIGHLIGHT_CLASS = 'medos-user-highlight';
            var MEDOS_HIGHLIGHT_ATTR = 'data-medos-highlight-id';
            var medosSelectionFrame = 0;
            var medosLastSelectionState = false;

            function medosTextNodes(root) {
                var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
                var nodes = [];
                var node;
                while ((node = walker.nextNode())) {
                    var parent = node.parentNode;
                    if (parent && parent.closest && parent.closest('script,style,noscript')) continue;
                    nodes.push(node);
                }
                return nodes;
            }

            function medosElementPath(element) {
                var parts = [];
                var node = element;
                while (node && node !== document.body) {
                    var parent = node.parentElement;
                    if (!parent) return '';
                    var index = Array.prototype.indexOf.call(parent.children, node);
                    if (index < 0) return '';
                    parts.unshift(index);
                    node = parent;
                }
                return node === document.body ? (parts.join('/') || '.') : '';
            }

            function medosElementAtPath(path) {
                var raw = String(path || '');
                if (raw === '.' || raw === '') return document.body;
                var parts = raw.split('/');
                var node = document.body;
                for (var i = 0; i < parts.length; i++) {
                    if (parts[i] === '') continue;
                    var index = parseInt(parts[i], 10);
                    if (!node || !node.children || isNaN(index)) return null;
                    node = node.children[index];
                }
                return node;
            }

            function medosOffsetInElement(element, textNode, offset) {
                var total = 0;
                var nodes = medosTextNodes(element);
                for (var i = 0; i < nodes.length; i++) {
                    if (nodes[i] === textNode) return total + offset;
                    total += nodes[i].nodeValue.length;
                }
                return -1;
            }

            function medosSelectionSegments() {
                var selection = window.getSelection && window.getSelection();
                if (!selection || selection.rangeCount === 0 || selection.isCollapsed) return [];
                var range = selection.getRangeAt(0);
                if (!document.body || !document.body.contains(range.commonAncestorContainer)) return [];
                var segments = [];
                var nodes = medosTextNodes(document.body);
                for (var i = 0; i < nodes.length; i++) {
                    var node = nodes[i];
                    if (!range.intersectsNode || !range.intersectsNode(node)) continue;
                    var start = (node === range.startContainer) ? range.startOffset : 0;
                    var end = (node === range.endContainer) ? range.endOffset : node.nodeValue.length;
                    if (end <= start) continue;
                    var element = node.parentElement;
                    if (!element) continue;
                    // Text inside an applied highlight belongs to the outermost mark's host
                    // element; using the mark itself would record an unstable path.
                    var host = element;
                    while (host && host !== document.body && host.closest &&
                        host.closest('mark.' + MEDOS_HIGHLIGHT_CLASS)) {
                        host = host.closest('mark.' + MEDOS_HIGHLIGHT_CLASS).parentElement;
                    }
                    if (!host) continue;
                    var path = medosElementPath(host);
                    if (!path) continue;
                    var offset = medosOffsetInElement(host, node, start);
                    if (offset < 0) continue;
                    segments.push({ path: path, start: offset, length: end - start });
                }
                return segments;
            }

            window.__medosGetSelection = function() {
                try {
                    var selection = window.getSelection && window.getSelection();
                    var text = selection ? String(selection.toString() || '').replace(/\s+/g, ' ').trim() : '';
                    if (!text) return null;
                    var segments = medosSelectionSegments();
                    if (!segments.length) return null;
                    return { text: text, segments: segments };
                } catch (err) {
                    return null;
                }
            };

            function medosClearHighlights() {
                var marks = document.querySelectorAll('mark.' + MEDOS_HIGHLIGHT_CLASS);
                for (var i = marks.length - 1; i >= 0; i--) {
                    var mark = marks[i];
                    var parent = mark.parentNode;
                    if (!parent) continue;
                    while (mark.firstChild) parent.insertBefore(mark.firstChild, mark);
                    parent.removeChild(mark);
                }
                if (document.body) document.body.normalize();
            }

            function medosWrapRange(element, start, length, id) {
                var nodes = medosTextNodes(element);
                var range = document.createRange();
                var cursor = 0;
                var started = false;
                for (var i = 0; i < nodes.length; i++) {
                    var node = nodes[i];
                    var nodeLength = node.nodeValue.length;
                    var nodeStart = cursor;
                    var nodeEnd = cursor + nodeLength;
                    cursor = nodeEnd;
                    if (nodeEnd <= start) continue;
                    if (nodeStart >= start + length) break;
                    var from = Math.max(start, nodeStart) - nodeStart;
                    var to = Math.min(start + length, nodeEnd) - nodeStart;
                    if (to <= from) continue;
                    if (!started) {
                        range.setStart(node, from);
                        started = true;
                    }
                    range.setEnd(node, to);
                }
                if (!started) return;
                var mark = document.createElement('mark');
                mark.className = MEDOS_HIGHLIGHT_CLASS;
                mark.setAttribute(MEDOS_HIGHLIGHT_ATTR, String(id));
                try {
                    range.surroundContents(mark);
                } catch (err) {
                    // A range that spans inline elements cannot be surrounded directly.
                    try {
                        mark.appendChild(range.extractContents());
                        range.insertNode(mark);
                    } catch (err2) {}
                }
            }

            window.__medosApplyHighlights = function(raw) {
                try {
                    medosClearHighlights();
                    if (!document.body) return;
                    var list = JSON.parse(String(raw || '[]')) || [];
                    if (!Array.isArray(list)) return;
                    var byPath = {};
                    list.forEach(function(highlight) {
                        if (!highlight || !highlight.id || !Array.isArray(highlight.segments)) return;
                        highlight.segments.forEach(function(segment) {
                            if (!segment || !segment.path || !segment.length) return;
                            var key = String(segment.path);
                            if (!byPath[key]) byPath[key] = [];
                            byPath[key].push({
                                id: String(highlight.id),
                                start: segment.start | 0,
                                length: segment.length | 0
                            });
                        });
                    });
                    // Resolve every path against the cleaned DOM first. Wrapping a
                    // range inserts a <mark> element, which would shift the child
                    // indices of later element paths if resolved lazily.
                    var elements = {};
                    Object.keys(byPath).forEach(function(path) {
                        elements[path] = medosElementAtPath(path);
                    });
                    Object.keys(byPath).forEach(function(path) {
                        var element = elements[path];
                        if (!element) return;
                        byPath[path]
                            .sort(function(a, b) { return b.start - a.start; })
                            .forEach(function(entry) {
                                if (entry.start < 0 || entry.length <= 0) return;
                                medosWrapRange(element, entry.start, entry.length, entry.id);
                            });
                    });
                } catch (err) {}
            };

            window.__medosScrollToHighlight = function(rawId) {
                try {
                    var id = String(rawId || '');
                    if (!id) return false;
                    var marks = document.querySelectorAll('mark.' + MEDOS_HIGHLIGHT_CLASS);
                    for (var i = 0; i < marks.length; i++) {
                        if (marks[i].getAttribute(MEDOS_HIGHLIGHT_ATTR) === id) {
                            marks[i].scrollIntoView({ behavior: 'smooth', block: 'center' });
                            return true;
                        }
                    }
                } catch (err) {}
                return false;
            };

            function medosReportSelection() {
                try {
                    var selection = window.getSelection && window.getSelection();
                    var has = !!(selection && !selection.isCollapsed &&
                        String(selection.toString() || '').trim().length > 0);
                    if (has === medosLastSelectionState) return;
                    medosLastSelectionState = has;
                    if (window.AndroidBridge && AndroidBridge.onReaderSelection) {
                        AndroidBridge.onReaderSelection(has);
                    }
                } catch (err) {}
            }
            function scheduleMedosSelectionReport() {
                if (medosSelectionFrame) return;
                medosSelectionFrame = window.requestAnimationFrame(function() {
                    medosSelectionFrame = 0;
                    medosReportSelection();
                });
            }
            $selectionListeners
            // Tapping a saved highlight opens its note editor in the app.
            document.addEventListener('click', function(e) {
                var mark = e.target && e.target.closest
                    ? e.target.closest('mark.' + MEDOS_HIGHLIGHT_CLASS)
                    : null;
                if (!mark) return;
                var id = mark.getAttribute(MEDOS_HIGHLIGHT_ATTR) || '';
                if (!id) return;
                e.preventDefault();
                e.stopPropagation();
                if (window.AndroidBridge && AndroidBridge.onHighlightTap) {
                    AndroidBridge.onHighlightTap(id);
                }
            }, true);

            // Stable text-node boundaries for captured offsets; no selection exists yet.
            if (document.body) document.body.normalize();
            }
            installMedosReader();
        })();
    """.trimIndent()
}
