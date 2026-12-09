package com.example.ui.study.components

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import com.example.data.ankidroid.OggAudioSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileInputStream

data class OggPlaybackState(
    val hasSources: Boolean = false,
    val isPreparing: Boolean = false,
    val isPlaying: Boolean = false,
    val currentFileName: String? = null,
    val errorMessage: String? = null
)

class OggAudioPlayer(context: Context) {
    private val appContext = context.applicationContext
    private val _playbackState = MutableStateFlow(OggPlaybackState())
    val playbackState: StateFlow<OggPlaybackState> = _playbackState.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private val pendingQueue = ArrayDeque<OggAudioSource>()
    private var lastSources: List<OggAudioSource> = emptyList()
    private var sessionGeneration: Int = 0

    fun playSources(sources: List<OggAudioSource>) {
        stopInternal(clearLastSources = false)
        lastSources = sources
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
            errorMessage = null
        )
        playNextInQueue(sessionGeneration)
    }

    fun replay() {
        if (lastSources.isNotEmpty()) {
            playSources(lastSources)
        }
    }

    fun stopAndRelease() {
        stopInternal(clearLastSources = false)
        _playbackState.value = _playbackState.value.copy(
            isPreparing = false,
            isPlaying = false
        )
    }

    private fun stopInternal(clearLastSources: Boolean) {
        sessionGeneration++
        pendingQueue.clear()
        if (clearLastSources) {
            lastSources = emptyList()
        }
        releaseCurrentPlayer()
    }

    private fun releaseCurrentPlayer() {
        val current = mediaPlayer ?: return
        mediaPlayer = null
        runCatching {
            if (current.isPlaying) {
                current.stop()
            }
        }
        runCatching { current.reset() }
        runCatching { current.release() }
    }

    private fun playNextInQueue(generation: Int) {
        if (generation != sessionGeneration) return
        val next = pendingQueue.removeFirstOrNull()
        if (next == null) {
            releaseCurrentPlayer()
            _playbackState.value = _playbackState.value.copy(
                isPreparing = false,
                isPlaying = false,
                errorMessage = null
            )
            return
        }

        releaseCurrentPlayer()
        _playbackState.value = _playbackState.value.copy(
            hasSources = true,
            isPreparing = true,
            isPlaying = false,
            currentFileName = next.displayName,
            errorMessage = null
        )

        val player = MediaPlayer()
        mediaPlayer = player

        try {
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
                    currentFileName = next.displayName,
                    errorMessage = null
                )
                runCatching { preparedPlayer.start() }.onFailure { err ->
                    _playbackState.value = _playbackState.value.copy(
                        isPreparing = false,
                        isPlaying = false,
                        errorMessage = err.localizedMessage ?: "Unable to start audio playback."
                    )
                    releaseCurrentPlayer()
                }
            }

            player.setOnCompletionListener { completedPlayer ->
                if (generation != sessionGeneration || mediaPlayer !== completedPlayer) {
                    return@setOnCompletionListener
                }
                releaseCurrentPlayer()
                playNextInQueue(generation)
            }

            player.setOnErrorListener { erroredPlayer, what, extra ->
                if (generation != sessionGeneration || mediaPlayer !== erroredPlayer) {
                    return@setOnErrorListener true
                }
                releaseCurrentPlayer()
                if (pendingQueue.isNotEmpty()) {
                    playNextInQueue(generation)
                } else {
                    _playbackState.value = _playbackState.value.copy(
                        isPreparing = false,
                        isPlaying = false,
                        errorMessage = "Could not play ${next.displayName} (code $what/$extra)."
                    )
                }
                true
            }

            if (next.isLocalFile) {
                val cleanPath = next.uriOrPath.removePrefix("file://")
                val file = File(cleanPath)
                if (!file.exists() || !file.canRead()) {
                    releaseCurrentPlayer()
                    _playbackState.value = _playbackState.value.copy(
                        isPreparing = false,
                        isPlaying = false,
                        errorMessage = "Audio file not accessible: ${next.displayName}"
                    )
                    return
                }
                FileInputStream(file).use { fis ->
                    player.setDataSource(fis.fd)
                }
            } else {
                player.setDataSource(appContext, Uri.parse(next.uriOrPath))
            }

            player.prepareAsync()
        } catch (t: Throwable) {
            releaseCurrentPlayer()
            _playbackState.value = _playbackState.value.copy(
                isPreparing = false,
                isPlaying = false,
                errorMessage = t.localizedMessage ?: "Failed to load ${next.displayName}."
            )
        }
    }
}
