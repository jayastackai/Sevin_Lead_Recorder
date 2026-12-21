package org.fossify.voicerecorder.helpers

import android.content.Context
import android.media.MediaPlayer
import androidx.core.net.toUri

/** Plays one recording from the call folder at a time. [onChanged] runs when the playing state changes. */
class FolderAudioPlayer(
    private val context: Context,
    private val onChanged: () -> Unit,
    private val onError: () -> Unit
) {
    private var player: MediaPlayer? = null
    private var prepared = false
    private var startAtMs = 0

    /** The recording that is loaded, playing or paused, or null. */
    var currentUri: String? = null
        private set

    fun isPlaying(uri: String) = uri == currentUri && prepared && player?.isPlaying == true

    /** Where the loaded recording [uri] is, in milliseconds. 0 for any other recording. */
    fun positionOf(uri: String) = if (uri == currentUri && prepared) player?.currentPosition ?: 0 else 0

    /** Moves [uri] to [positionMs] and plays it from there. */
    fun seekTo(uri: String, positionMs: Int) {
        val current = player
        if (uri == currentUri && current != null && prepared) {
            current.seekTo(positionMs)
            if (!current.isPlaying) current.start()
            onChanged()
        } else {
            start(uri, positionMs)
        }
    }

    /** Plays [uri], or pauses or resumes it when it is already the current recording. */
    fun toggle(uri: String) {
        val current = player
        if (uri == currentUri && current != null && prepared) {
            if (current.isPlaying) current.pause() else current.start()
            onChanged()
        } else {
            start(uri)
        }
    }

    fun stop() {
        player?.release()
        player = null
        currentUri = null
        prepared = false
        onChanged()
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun start(uri: String, startAt: Int = 0) {
        stop()
        startAtMs = startAt
        try {
            val media = MediaPlayer()
            player = media
            currentUri = uri
            media.setDataSource(context, uri.toUri())
            media.setOnPreparedListener {
                prepared = true
                if (startAtMs > 0) it.seekTo(startAtMs)
                it.start()
                onChanged()
            }
            media.setOnCompletionListener { stop() }
            media.setOnErrorListener { _, _, _ ->
                stop()
                onError()
                true
            }
            media.prepareAsync()
        } catch (e: Exception) {
            stop()
            onError()
        }
    }
}
