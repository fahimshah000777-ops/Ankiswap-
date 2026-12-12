package com.example.ui.study.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.ankidroid.AnkiFieldMediaParser
import com.example.data.ankidroid.AnkiMediaResolver
import com.example.data.ankidroid.ParsedFieldContent
import kotlinx.coroutines.delay
import kotlin.math.abs

private enum class SwipeGestureAxis {
    UNDECIDED,
    HORIZONTAL,
    VERTICAL
}

class SwipeAwareWebView(context: Context) : WebView(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var gestureAxis = SwipeGestureAxis.UNDECIDED
    private var velocityTracker: VelocityTracker? = null

    var onHorizontalDragStart: (() -> Unit)? = null
    var onHorizontalDrag: ((deltaX: Float) -> Unit)? = null
    var onHorizontalDragEnd: ((velocityX: Float) -> Unit)? = null
    var onHorizontalDragCancel: (() -> Unit)? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                gestureAxis = SwipeGestureAxis.UNDECIDED
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()
                addRawMovementToTracker(event)
                parent?.requestDisallowInterceptTouchEvent(true)
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_MOVE -> {
                addRawMovementToTracker(event)
                val rawDx = event.rawX - downRawX
                val rawDy = event.rawY - downRawY

                if (gestureAxis == SwipeGestureAxis.UNDECIDED) {
                    if (abs(rawDx) > touchSlop || abs(rawDy) > touchSlop) {
                        val canScrollWebHorizontally = canScrollHorizontally(if (rawDx > 0f) -1 else 1)
                        if (abs(rawDx) > abs(rawDy) * 1.2f && !canScrollWebHorizontally) {
                            gestureAxis = SwipeGestureAxis.HORIZONTAL
                            val cancelEvent = MotionEvent.obtain(event).apply {
                                action = MotionEvent.ACTION_CANCEL
                            }
                            super.onTouchEvent(cancelEvent)
                            cancelEvent.recycle()
                            onHorizontalDragStart?.invoke()
                            lastRawX = event.rawX
                            return true
                        } else {
                            gestureAxis = SwipeGestureAxis.VERTICAL
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                }

                if (gestureAxis == SwipeGestureAxis.HORIZONTAL) {
                    val deltaX = event.rawX - lastRawX
                    lastRawX = event.rawX
                    onHorizontalDrag?.invoke(deltaX)
                    return true
                }

                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_UP -> {
                if (gestureAxis == SwipeGestureAxis.HORIZONTAL) {
                    addRawMovementToTracker(event)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val velX = velocityTracker?.xVelocity ?: 0f
                    recycleTracker()
                    gestureAxis = SwipeGestureAxis.UNDECIDED
                    onHorizontalDragEnd?.invoke(velX)
                    return true
                }
                recycleTracker()
                gestureAxis = SwipeGestureAxis.UNDECIDED
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_CANCEL -> {
                if (gestureAxis == SwipeGestureAxis.HORIZONTAL) {
                    recycleTracker()
                    gestureAxis = SwipeGestureAxis.UNDECIDED
                    onHorizontalDragCancel?.invoke()
                    return true
                }
                recycleTracker()
                gestureAxis = SwipeGestureAxis.UNDECIDED
                return super.onTouchEvent(event)
            }
        }

        return super.onTouchEvent(event)
    }

    private fun addRawMovementToTracker(event: MotionEvent) {
        val rawEvent = MotionEvent.obtain(
            event.downTime,
            event.eventTime,
            event.action,
            event.rawX,
            event.rawY,
            event.metaState
        )
        velocityTracker?.addMovement(rawEvent)
        rawEvent.recycle()
    }

    private fun recycleTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }
}

private data class LoadedWebPayload(
    val cardKey: String,
    val fieldIndex: Int,
    val rawValue: String,
    val permissionGrantVersion: Int,
    val mediaFolderTreeUri: String?,
    val surfaceHex: String,
    val textHex: String
)

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RichFieldWebView(
    cardKey: String,
    fieldIndex: Int,
    rawFieldValue: String,
    isFirstField: Boolean,
    mediaPermissionGrantVersion: Int,
    mediaFolderTreeUri: String? = null,
    hasAllFilesAccess: Boolean = true,
    onOpenAllFilesAccess: (() -> Unit)? = null,
    onPickMediaFolder: (() -> Unit)? = null,
    onHorizontalDragStart: () -> Unit,
    onHorizontalDrag: (Float) -> Unit,
    onHorizontalDragEnd: (Float) -> Unit,
    onHorizontalDragCancel: () -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp
) {
    val colorScheme = MaterialTheme.colorScheme
    val surfaceColorInt = colorScheme.surface.toArgb()
    val surfaceHex = colorScheme.surface.toHexString()
    val textHex = colorScheme.onSurface.toHexString()
    val secondaryTextHex = colorScheme.onSurfaceVariant.toHexString()
    val accentHex = colorScheme.primary.toHexString()

    val parsed: ParsedFieldContent = remember(
        rawFieldValue,
        surfaceHex,
        textHex,
        secondaryTextHex,
        accentHex,
        isFirstField
    ) {
        AnkiFieldMediaParser.parse(
            rawField = rawFieldValue,
            textColorHex = textHex,
            secondaryTextColorHex = secondaryTextHex,
            surfaceColorHex = surfaceHex,
            accentColorHex = accentHex,
            isFirstField = isFirstField
        )
    }

    val parsedTreeUri = remember(mediaFolderTreeUri) {
        mediaFolderTreeUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }

    val latestDragStart by rememberUpdatedState(onHorizontalDragStart)
    val latestDrag by rememberUpdatedState(onHorizontalDrag)
    val latestDragEnd by rememberUpdatedState(onHorizontalDragEnd)
    val latestDragCancel by rememberUpdatedState(onHorizontalDragCancel)
    val latestParsed by rememberUpdatedState(parsed)
    val latestTreeUri by rememberUpdatedState(parsedTreeUri)

    var isLoadingPage by remember { mutableStateOf(false) }
    var canGoBackInWebView by remember { mutableStateOf(false) }
    var pageFinishedVersion by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<SwipeAwareWebView?>(null) }
    var lastLoadedPayload by remember { mutableStateOf<LoadedWebPayload?>(null) }
    var fullscreenVideoView by remember { mutableStateOf<View?>(null) }
    var fullscreenCustomViewCallback by remember {
        mutableStateOf<WebChromeClient.CustomViewCallback?>(null)
    }

    val context = LocalContext.current
    val mediaResolver = remember(context) { AnkiMediaResolver(context) }
    val oggAudioPlayer = remember(context, mediaResolver) { OggAudioPlayer(context, mediaResolver) }
    val oggPlaybackState by oggAudioPlayer.playbackState.collectAsStateWithLifecycle()

    LaunchedEffect(mediaPermissionGrantVersion, parsedTreeUri) {
        mediaResolver.clearCache()
    }

    LaunchedEffect(
        cardKey,
        fieldIndex,
        parsed.audioSources,
        mediaPermissionGrantVersion,
        parsedTreeUri
    ) {
        // Stop any previous card/field audio immediately on transition
        oggAudioPlayer.stopAndRelease()
        if (parsed.audioSources.isNotEmpty()) {
            // Wait 350ms so card/field transition and device/Bluetooth audio hardware wake cleanly
            delay(350L)
            oggAudioPlayer.playSources(parsed.audioSources, parsedTreeUri)
        }
    }

    LaunchedEffect(pageFinishedVersion, cardKey, fieldIndex) {
        if (pageFinishedVersion == 0) return@LaunchedEffect
        val webView = webViewRef ?: return@LaunchedEffect
        if (latestParsed.audioSources.isNotEmpty()) {
            webView.evaluateJavascript(AnkiFieldMediaParser.PAUSE_HTML_AUDIO_JS_SNIPPET, null)
        }
        // Apply the same 350ms delay before invoking WebView auto-play JS
        delay(350L)
        webViewRef?.evaluateJavascript(AnkiFieldMediaParser.AUTO_PLAY_JS_SNIPPET, null)
        if (latestParsed.audioSources.isNotEmpty()) {
            webViewRef?.evaluateJavascript(AnkiFieldMediaParser.PAUSE_HTML_AUDIO_JS_SNIPPET, null)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        webViewRef?.onPause()
        oggAudioPlayer.stopAndRelease()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        webViewRef?.onResume()
    }

    DisposableEffect(Unit) {
        onDispose {
            oggAudioPlayer.destroy()
            fullscreenCustomViewCallback?.onCustomViewHidden()
            fullscreenCustomViewCallback = null
            fullscreenVideoView = null
            webViewRef?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
            webViewRef = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("active_field_content"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(cornerRadius))
        ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                SwipeAwareWebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(surfaceColorInt)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    isVerticalScrollBarEnabled = true
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS

                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        allowFileAccess = true
                        allowContentAccess = true
                        @Suppress("DEPRECATION")
                        allowFileAccessFromFileURLs = true
                        @Suppress("DEPRECATION")
                        allowUniversalAccessFromFileURLs = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        loadWithOverviewMode = false
                        useWideViewPort = false
                        builtInZoomControls = false
                        displayZoomControls = false
                        setSupportZoom(false)
                    }

                    this@apply.onHorizontalDragStart = { latestDragStart() }
                    this@apply.onHorizontalDrag = { dx -> latestDrag(dx) }
                    this@apply.onHorizontalDragEnd = { velX -> latestDragEnd(velX) }
                    this@apply.onHorizontalDragCancel = { latestDragCancel() }

                    webChromeClient = object : WebChromeClient() {
                        override fun onPermissionRequest(request: PermissionRequest?) {
                            if (request == null) return
                            val protectedMedia = request.resources
                                .filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                                .toTypedArray()
                            if (protectedMedia.isNotEmpty()) {
                                request.grant(protectedMedia)
                            } else {
                                request.deny()
                            }
                        }

                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (view == null) {
                                callback?.onCustomViewHidden()
                                return
                            }
                            fullscreenCustomViewCallback?.onCustomViewHidden()
                            fullscreenVideoView = view
                            fullscreenCustomViewCallback = callback
                        }

                        override fun onHideCustomView() {
                            fullscreenVideoView = null
                            fullscreenCustomViewCallback?.onCustomViewHidden()
                            fullscreenCustomViewCallback = null
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString() ?: return super.shouldInterceptRequest(view, request)
                            val isLocalAnkiMedia =
                                (reqUrl.startsWith("file://", ignoreCase = true) &&
                                    reqUrl.contains("collection.media/", ignoreCase = true)) ||
                                    reqUrl.startsWith(AnkiFieldMediaParser.ANKI_MEDIA_VIRTUAL_HOST_BASE, ignoreCase = true)
                            if (isLocalAnkiMedia) {
                                val resolved = mediaResolver
                                    .resolveWithDiagnostics(reqUrl, latestTreeUri)
                                    .resolved
                                if (resolved != null) {
                                    val pfd = mediaResolver.openParcelFileDescriptor(resolved)
                                    val stream = if (pfd != null) {
                                        ParcelFileDescriptor.AutoCloseInputStream(pfd)
                                    } else {
                                        mediaResolver.openInputStream(resolved)
                                    }
                                    if (stream != null) {
                                        return WebResourceResponse(resolved.mimeType, null, stream)
                                    }
                                }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            if (url != null && url != "about:blank") {
                                isLoadingPage = true
                            }
                            canGoBackInWebView = view?.canGoBack() == true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            isLoadingPage = false
                            canGoBackInWebView = view?.canGoBack() == true
                            if (url != null && url != "about:blank") {
                                if (latestParsed.audioSources.isNotEmpty()) {
                                    view?.evaluateJavascript(AnkiFieldMediaParser.PAUSE_HTML_AUDIO_JS_SNIPPET, null)
                                }
                                pageFinishedVersion++
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                isLoadingPage = false
                                val currentParsed = latestParsed
                                if (currentParsed.directLoadUrl != null && view != null) {
                                    view.settings.useWideViewPort = false
                                    view.settings.loadWithOverviewMode = false
                                    view.loadDataWithBaseURL(
                                        "https://localhost/",
                                        currentParsed.fullHtmlDocument,
                                        "text/html",
                                        "UTF-8",
                                        null
                                    )
                                }
                            }
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val targetUri = request?.url ?: return false
                            val scheme = targetUri.scheme?.lowercase()
                            return if (scheme == "http" || scheme == "https" || scheme == "file") {
                                view?.settings?.apply {
                                    useWideViewPort = scheme == "http" || scheme == "https"
                                    loadWithOverviewMode = scheme == "http" || scheme == "https"
                                }
                                false // Keep navigation inside the study card WebView
                            } else {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, targetUri))
                                }
                                true
                            }
                        }
                    }

                    webViewRef = this
                }
            },
            update = { webView ->
                webView.setBackgroundColor(surfaceColorInt)
                webView.onHorizontalDragStart = { latestDragStart() }
                webView.onHorizontalDrag = { dx -> latestDrag(dx) }
                webView.onHorizontalDragEnd = { velX -> latestDragEnd(velX) }
                webView.onHorizontalDragCancel = { latestDragCancel() }

                val desiredPayload = LoadedWebPayload(
                    cardKey = cardKey,
                    fieldIndex = fieldIndex,
                    rawValue = rawFieldValue,
                    permissionGrantVersion = mediaPermissionGrantVersion,
                    mediaFolderTreeUri = mediaFolderTreeUri,
                    surfaceHex = surfaceHex,
                    textHex = textHex
                )
                if (lastLoadedPayload != desiredPayload) {
                    lastLoadedPayload = desiredPayload
                    loadParsedContent(webView, parsed)
                }
            }
        )

        if (isLoadingPage) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
                color = MaterialTheme.colorScheme.primary
            )
        }

        if (canGoBackInWebView || parsed.directLoadUrl != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    if (canGoBackInWebView) {
                        FilledTonalIconButton(
                            onClick = { webViewRef?.goBack() },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back in webpage",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (parsed.directLoadUrl != null) {
                        Text(
                            text = "Web",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                        FilledTonalIconButton(
                            onClick = { webViewRef?.let { loadParsedContent(it, parsed) } },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Reload webpage",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
        }

        if (parsed.audioSources.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = when {
                                        oggPlaybackState.isPlaying -> "Playing ${oggPlaybackState.currentFileName ?: "audio"}..."
                                        oggPlaybackState.isPreparing -> "Loading ${oggPlaybackState.currentFileName ?: "audio"}..."
                                        else -> oggPlaybackState.currentFileName ?: parsed.audioSources.first().displayName
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (oggPlaybackState.isPlaying) {
                                FilledTonalIconButton(
                                    onClick = { oggAudioPlayer.stopAndRelease() },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(40.dp)
                                        .testTag("stop_audio_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = "Stop audio",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            FilledTonalButton(
                                onClick = { oggAudioPlayer.replay(parsedTreeUri) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("replay_ogg_audio_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Replay,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Replay Audio")
                            }
                        }
                    }

                    val err = oggPlaybackState.errorMessage
                    if (!err.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("audio_error_debug_box")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                val details = oggPlaybackState.debugDetails
                                if (!details.isNullOrBlank()) {
                                    Text(
                                        text = details,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 110.dp)
                                            .verticalScroll(rememberScrollState())
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                                        !hasAllFilesAccess &&
                                        onOpenAllFilesAccess != null
                                    ) {
                                        Button(
                                            onClick = onOpenAllFilesAccess,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("audio_all_files_access_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.AdminPanelSettings,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Grant All Files Access")
                                        }
                                    }
                                    if (onPickMediaFolder != null) {
                                        FilledTonalButton(
                                            onClick = onPickMediaFolder,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("link_media_folder_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.FolderOpen,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Link Folder")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val activeFullscreenView = fullscreenVideoView
    if (activeFullscreenView != null) {
        Dialog(
            onDismissRequest = {
                fullscreenCustomViewCallback?.onCustomViewHidden()
                fullscreenCustomViewCallback = null
                fullscreenVideoView = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        setBackgroundColor(AndroidColor.BLACK)
                        (activeFullscreenView.parent as? ViewGroup)?.removeView(activeFullscreenView)
                        addView(
                            activeFullscreenView,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                }
            )
        }
    }
}

private fun loadParsedContent(webView: WebView, parsed: ParsedFieldContent) {
    webView.settings.mediaPlaybackRequiresUserGesture = false
    webView.clearHistory()
    val directUrl = parsed.directLoadUrl
    if (directUrl != null) {
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = true
        webView.loadUrl(directUrl)
    } else {
        webView.settings.useWideViewPort = false
        webView.settings.loadWithOverviewMode = false
        val baseUrl = when {
            parsed.requiresLocalMediaPermission -> AnkiFieldMediaParser.ANKI_MEDIA_BASE_URL
            parsed.hasEmbeddedIframe -> "https://www.youtube-nocookie.com/"
            else -> "https://localhost/"
        }
        webView.loadDataWithBaseURL(
            baseUrl,
            parsed.fullHtmlDocument,
            "text/html",
            "UTF-8",
            null
        )
    }
}

private fun Color.toHexString(): String {
    return String.format("#%06X", 0xFFFFFF and toArgb())
}
