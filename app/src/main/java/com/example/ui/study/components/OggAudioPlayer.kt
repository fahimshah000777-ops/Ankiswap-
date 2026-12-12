package com.example.ui.study.components

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import com.example.data.ankidroid.AnkiMediaResolver
import com.example.data.ankidroid.OggAudioSource
import com.example.data.ankidroid.ResolvedAnkiMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class OggPlaybackState(
    val hasSources: Boolean = false,
    val isPreparing: Boolean = false,
    val isPlaying: Boolean = false,
    val currentFileName: String? = null,
    val errorMessage: String? = null,
    val debugDetails: String? = null,
    val needsFolderAccess: Boolean = false,
    val needsAllFilesAccess: Boolean = false
)

class OggAudioPlayer(
    context: Context,
    private val mediaResolver: AnkiMediaResolver = AnkiMediaResolver(context)
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _playbackState = MutableStateFlow(OggPlaybackState())
    val playbackState: StateFlow<OggPlaybackState> = _playbackState.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var activePfd: ParcelFileDescriptor? = null
    private var focusRequest: AudioFocusRequest? = null
    private val pendingQueue = ArrayDeque<OggAudioSource>()
    private var lastSources: List<OggAudioSource> = emptyList()
    private var lastTreeUri: Uri? = null
    private var sessionGeneration: Int = 0

    fun playSources(
        sources: List<OggAudioSource>,
        mediaTreeUri: Uri? = null
    ) {
        stopInternal(clearLastSources = false)
        lastSources = sources
        lastTreeUri = mediaTreeUri
        if (sources.isEmpty()) {
            _playbackState.value = OggPlaybackState()
            return
        }
        pendingQueue.addAll(sources)
        _playbackState.value = OggPlaybackState(
            hasSources = true,
            isPreparing = true,
            isPlaying = false,
            currentFileName = sources.first().displayName,
            errorMessage = null,
            debugDetails = null,
            needsFolderAccess = false,
            needsAllFilesAccess = false
        )
        playNextInQueue(sessionGeneration, mediaTreeUri)
    }

    fun replay(mediaTreeUri: Uri? = lastTreeUri) {
        if (lastSources.isNotEmpty()) {
            playSources(lastSources, mediaTreeUri)
        }
    }

    fun stopAndRelease() {
        stopInternal(clearLastSources = false)
        _playbackState.value = _playbackState.value.copy(
            isPreparing = false,
            isPlaying = false
        )
    }

    fun destroy() {
        stopInternal(clearLastSources = true)
        scope.cancel()
    }

    private fun stopInternal(clearLastSources: Boolean) {
        sessionGeneration++
        pendingQueue.clear()
        if (clearLastSources) {
            lastSources = emptyList()
        }
        releaseCurrentPlayer()
        abandonAudioFocus()
    }

    private fun releaseCurrentPlayer() {
        val current = mediaPlayer
        mediaPlayer = null
        if (current != null) {
            runCatching {
                if (current.isPlaying) {
                    current.stop()
                }
            }
            runCatching { current.reset() }
            runCatching { current.release() }
        }
        val pfdToClose = activePfd
        activePfd = null
        if (pfdToClose != null) {
            runCatching { pfdToClose.close() }
        }
    }

    private fun requestAudioFocus() {
        val manager = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val existing = focusRequest
            val request = existing ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setWillPauseWhenDucked(false)
                .build()
                .also { focusRequest = it }
            runCatching { manager.requestAudioFocus(request) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                manager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        }
    }

    private fun abandonAudioFocus() {
        val manager = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { req ->
                runCatching { manager.abandonAudioFocusRequest(req) }
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching { manager.abandonAudioFocus(null) }
        }
    }

    private fun playNextInQueue(generation: Int, mediaTreeUri: Uri?) {
        if (generation != sessionGeneration) return
        val next = pendingQueue.removeFirstOrNull()
        if (next == null) {
            releaseCurrentPlayer()
            abandonAudioFocus()
            _playbackState.value = _playbackState.value.copy(
                isPreparing = false,
                isPlaying = false,
                errorMessage = null,
                debugDetails = null,
                needsFolderAccess = false,
                needsAllFilesAccess = false
            )
            return
        }

        releaseCurrentPlayer()
        _playbackState.value = _playbackState.value.copy(
            hasSources = true,
            isPreparing = true,
            isPlaying = false,
            currentFileName = next.displayName,
            errorMessage = null,
            debugDetails = null,
            needsFolderAccess = false,
            needsAllFilesAccess = false
        )

        scope.launch {
            if (next.isLocalFile) {
                playLocalSource(next, generation, mediaTreeUri)
            } else {
                playRemoteSource(next, generation, mediaTreeUri)
            }
        }
    }

    private suspend fun playLocalSource(
        source: OggAudioSource,
        generation: Int,
        mediaTreeUri: Uri?
    ) {
        val diagnostics = withContext(Dispatchers.IO) {
            mediaResolver.resolveWithDiagnostics(source.uriOrPath, mediaTreeUri)
        }
        if (generation != sessionGeneration) return

        val resolved = diagnostics.resolved
        if (resolved == null) {
            val missingAllFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                !Environment.isExternalStorageManager()
            val message = when {
                missingAllFiles ->
                    "Could not find ${source.displayName} (All Files Access not granted)."
                diagnostics.existsButUnreadable ->
                    "Could not read ${source.displayName} (Android blocked folder access)."
                else ->
                    "Could not find ${source.displayName}."
            }
            if (pendingQueue.isNotEmpty()) {
                playNextInQueue(generation, mediaTreeUri)
            } else {
                abandonAudioFocus()
                _playbackState.value = _playbackState.value.copy(
                    isPreparing = false,
                    isPlaying = false,
                    errorMessage = message,
                    debugDetails = diagnostics.formatDebugSummary(),
                    needsFolderAccess = true,
                    needsAllFilesAccess = missingAllFiles
                )
            }
            return
        }

        startMediaPlayerWithResolvedLocal(
            source = source,
            resolved = resolved,
            generation = generation,
            mediaTreeUri = mediaTreeUri,
            allowTempFileFallback = true
        )
    }

    private suspend fun startMediaPlayerWithResolvedLocal(
        source: OggAudioSource,
        resolved: ResolvedAnkiMedia,
        generation: Int,
        mediaTreeUri: Uri?,
        allowTempFileFallback: Boolean
    ) {
        if (generation != sessionGeneration) return
        val player = createConfiguredPlayer(
            source = source,
            generation = generation,
            mediaTreeUri = mediaTreeUri,
            onPlaybackFailure = { errMsg ->
                if (allowTempFileFallback) {
                    scope.launch {
                        val tempFile = copyResolvedToTempFile(resolved, source.displayName)
                        if (generation != sessionGeneration) return@launch
                        if (tempFile != null) {
                            startMediaPlayerWithResolvedLocal(
                                source = source,
                                resolved = ResolvedAnkiMedia.LocalFile(tempFile, resolved.mimeType),
                                generation = generation,
                                mediaTreeUri = mediaTreeUri,
                                allowTempFileFallback = false
                            )
                        } else {
                            handleSourceFailure(
                                source = source,
                                errMsg = errMsg,
                                debugDetails = "Resolved: ${resolved.sourceDescription}",
                                needsFolder = false,
                                generation = generation,
                                mediaTreeUri = mediaTreeUri
                            )
                        }
                    }
                } else {
                    handleSourceFailure(
                        source = source,
                        errMsg = errMsg,
                        debugDetails = "Resolved: ${resolved.sourceDescription}",
                        needsFolder = false,
                        generation = generation,
                        mediaTreeUri = mediaTreeUri
                    )
                }
            }
        )

        try {
            val pfd = mediaResolver.openParcelFileDescriptor(resolved)
            if (pfd != null) {
                activePfd = pfd
                player.setDataSource(pfd.fileDescriptor)
            } else if (resolved is ResolvedAnkiMedia.ContentUri) {
                player.setDataSource(appContext, resolved.uri)
            } else {
                throw IllegalStateException("Unable to open ParcelFileDescriptor for ${source.displayName}")
            }
            requestAudioFocus()
            player.prepareAsync()
        } catch (t: Throwable) {
            releaseCurrentPlayer()
            if (allowTempFileFallback) {
                val tempFile = copyResolvedToTempFile(resolved, source.displayName)
                if (generation != sessionGeneration) return
                if (tempFile != null) {
                    startMediaPlayerWithResolvedLocal(
                        source = source,
                        resolved = ResolvedAnkiMedia.LocalFile(tempFile, resolved.mimeType),
                        generation = generation,
                        mediaTreeUri = mediaTreeUri,
                        allowTempFileFallback = false
                    )
                    return
                }
            }
            handleSourceFailure(
                source = source,
                errMsg = t.localizedMessage ?: "Failed to load ${source.displayName}.",
                debugDetails = "Resolved: ${resolved.sourceDescription}",
                needsFolder = false,
                generation = generation,
                mediaTreeUri = mediaTreeUri
            )
        }
    }

    private suspend fun playRemoteSource(
        source: OggAudioSource,
        generation: Int,
        mediaTreeUri: Uri?
    ) {
        if (generation != sessionGeneration) return

        // Check cached download first for instant playback
        val cachedFile = cachedRemoteAudioFile(source.uriOrPath, source.displayName)
        if (cachedFile.exists() && cachedFile.length() > 0L) {
            startMediaPlayerWithResolvedLocal(
                source = source,
                resolved = ResolvedAnkiMedia.LocalFile(cachedFile, AnkiMediaResolver.guessMimeType(source.displayName)),
                generation = generation,
                mediaTreeUri = mediaTreeUri,
                allowTempFileFallback = false
            )
            return
        }

        val player = createConfiguredPlayer(
            source = source,
            generation = generation,
            mediaTreeUri = mediaTreeUri,
            onPlaybackFailure = { errMsg ->
                scope.launch {
                    val downloaded = downloadRemoteAudioToCache(source.uriOrPath, cachedFile)
                    if (generation != sessionGeneration) return@launch
                    if (downloaded != null) {
                        startMediaPlayerWithResolvedLocal(
                            source = source,
                            resolved = ResolvedAnkiMedia.LocalFile(
                                downloaded,
                                AnkiMediaResolver.guessMimeType(source.displayName)
                            ),
                            generation = generation,
                            mediaTreeUri = mediaTreeUri,
                            allowTempFileFallback = false
                        )
                    } else {
                        handleSourceFailure(
                            source = source,
                            errMsg = errMsg,
                            debugDetails = "URL: ${source.uriOrPath}",
                            needsFolder = false,
                            generation = generation,
                            mediaTreeUri = mediaTreeUri
                        )
                    }
                }
            }
        )

        try {
            val headers = mapOf(
                "User-Agent" to ANDROID_BROWSER_USER_AGENT,
                "Accept" to "audio/*,*/*;q=0.8"
            )
            player.setDataSource(appContext, Uri.parse(source.uriOrPath), headers)
            requestAudioFocus()
            player.prepareAsync()
        } catch (t: Throwable) {
            releaseCurrentPlayer()
            val downloaded = downloadRemoteAudioToCache(source.uriOrPath, cachedFile)
            if (generation != sessionGeneration) return
            if (downloaded != null) {
                startMediaPlayerWithResolvedLocal(
                    source = source,
                    resolved = ResolvedAnkiMedia.LocalFile(
                        downloaded,
                        AnkiMediaResolver.guessMimeType(source.displayName)
                    ),
                    generation = generation,
                    mediaTreeUri = mediaTreeUri,
                    allowTempFileFallback = false
                )
            } else {
                handleSourceFailure(
                    source = source,
                    errMsg = t.localizedMessage ?: "Unable to stream ${source.displayName}.",
                    debugDetails = "URL: ${source.uriOrPath}",
                    needsFolder = false,
                    generation = generation,
                    mediaTreeUri = mediaTreeUri
                )
            }
        }
    }

    private fun createConfiguredPlayer(
        source: OggAudioSource,
        generation: Int,
        mediaTreeUri: Uri?,
        onPlaybackFailure: (String) -> Unit
    ): MediaPlayer {
        val player = MediaPlayer()
        mediaPlayer = player
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        player.setOnPreparedListener { preparedPlayer ->
            if (generation != sessionGeneration || mediaPlayer !== preparedPlayer) {
                runCatching { preparedPlayer.release() }
                return@setOnPreparedListener
            }
            _playbackState.value = _playbackState.value.copy(
                isPreparing = false,
                isPlaying = true,
                currentFileName = source.displayName,
                errorMessage = null,
                debugDetails = null,
                needsFolderAccess = false,
                needsAllFilesAccess = false
            )
            runCatching {
                preparedPlayer.seekTo(0)
                preparedPlayer.setVolume(1.0f, 1.0f)
                preparedPlayer.start()
            }.onFailure { err ->
                releaseCurrentPlayer()
                onPlaybackFailure(err.localizedMessage ?: "Unable to start audio playback.")
            }
        }

        player.setOnCompletionListener { completedPlayer ->
            if (generation != sessionGeneration || mediaPlayer !== completedPlayer) {
                return@setOnCompletionListener
            }
            releaseCurrentPlayer()
            playNextInQueue(generation, mediaTreeUri)
        }

        player.setOnErrorListener { erroredPlayer, what, extra ->
            if (generation != sessionGeneration || mediaPlayer !== erroredPlayer) {
                return@setOnErrorListener true
            }
            releaseCurrentPlayer()
            onPlaybackFailure("Could not play ${source.displayName} (code $what/$extra).")
            true
        }

        return player
    }

    private fun handleSourceFailure(
        source: OggAudioSource,
        errMsg: String,
        debugDetails: String?,
        needsFolder: Boolean,
        generation: Int,
        mediaTreeUri: Uri?
    ) {
        if (generation != sessionGeneration) return
        if (pendingQueue.isNotEmpty()) {
            playNextInQueue(generation, mediaTreeUri)
        } else {
            abandonAudioFocus()
            _playbackState.value = _playbackState.value.copy(
                isPreparing = false,
                isPlaying = false,
                errorMessage = errMsg,
                debugDetails = debugDetails,
                needsFolderAccess = needsFolder
            )
        }
    }

    private suspend fun copyResolvedToTempFile(
        resolved: ResolvedAnkiMedia,
        displayName: String
    ): File? = withContext(Dispatchers.IO) {
        runCatching {
            val cacheDir = File(appContext.cacheDir, "anki_audio_tmp").apply { mkdirs() }
            val ext = displayName.substringAfterLast('.', "tmp").take(8)
            val tempFile = File(cacheDir, "active_audio.$ext")
            mediaResolver.openInputStream(resolved)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@runCatching null
            tempFile.takeIf { it.exists() && it.length() > 0L }
        }.getOrNull()
    }

    private fun cachedRemoteAudioFile(url: String, displayName: String): File {
        val dir = File(appContext.cacheDir, "anki_audio_cache").apply { mkdirs() }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        val ext = displayName.substringAfterLast('.', "mp3").substringBefore('?').take(8)
        return File(dir, "$digest.$ext")
    }

    private suspend fun downloadRemoteAudioToCache(urlString: String, targetFile: File): File? =
        withContext(Dispatchers.IO) {
            runCatching {
                var currentUrl = urlString
                var redirects = 0
                while (redirects < 5) {
                    val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 12_000
                        readTimeout = 15_000
                        setRequestProperty("User-Agent", ANDROID_BROWSER_USER_AGENT)
                        setRequestProperty("Accept", "audio/*,*/*;q=0.8")
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val location = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (location.isNullOrBlank()) return@runCatching null
                        currentUrl = URL(URL(currentUrl), location).toString()
                        redirects++
                        continue
                    }
                    if (code !in 200..299) {
                        conn.disconnect()
                        return@runCatching null
                    }
                    val tempPart = File(targetFile.parentFile, "${targetFile.name}.part")
                    conn.inputStream.use { input ->
                        FileOutputStream(tempPart).use { output ->
                            input.copyTo(output)
                        }
                    }
                    conn.disconnect()
                    if (tempPart.exists() && tempPart.length() > 0L) {
                        if (targetFile.exists()) targetFile.delete()
                        tempPart.renameTo(targetFile)
                        return@runCatching targetFile
                    }
                    return@runCatching null
                }
                null
            }.getOrNull()
        }

    companion object {
        private const val ANDROID_BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    }
}
