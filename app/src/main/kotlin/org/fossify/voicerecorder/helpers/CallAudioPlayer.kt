package org.fossify.voicerecorder.helpers

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import org.fossify.voicerecorder.R

/**
 * Streams the audio of one call at a time. The audio link is asked for when a call is played, because the
 * platform signs links for a short time only. [onChanged] runs whenever the playing state changes and [onError] with
 * a message to show when a call cannot be played.
 */
class CallAudioPlayer(
    private val context: Context,
    private val onChanged: () -> Unit,
    private val onError: (String) -> Unit
) {
    private var player: MediaPlayer? = null
    private var playingId = NO_CALL
    private var preparingId = NO_CALL
    private var request = 0

    fun isPlaying(id: Long) = id == playingId && player?.isPlaying == true

    fun isPreparing(id: Long) = id == preparingId

    /** Plays [id], pauses or resumes it when it is already the current call, or cancels while it is loading. */
    fun toggle(id: Long) {
        val current = player
        when {
            id == playingId && current != null -> {
                if (current.isPlaying) current.pause() else current.start()
                onChanged()
            }

            id == preparingId -> stop()
            else -> start(id)
        }
    }

    fun pause() {
        if (player?.isPlaying == true) {
            player?.pause()
            onChanged()
        }
    }

    fun stop() {
        request++
        player?.run {
            setOnPreparedListener(null)
            setOnCompletionListener(null)
            setOnErrorListener(null)
            release()
        }
        player = null
        playingId = NO_CALL
        preparingId = NO_CALL
        onChanged()
    }

    private fun start(id: Long) {
        stop()
        preparingId = id
        val current = ++request
        onChanged()
        ConversaApi.get(context, "/calls/$id/sidebar", emptyMap()) { result ->
            if (current != request) {
                return@get
            }

            result.onSuccess { prepare(id, current, it.stringOrEmpty("audioUrl")) }
                .onFailure { fail(it.message ?: context.getString(R.string.lib_play_error)) }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun prepare(id: Long, current: Int, rawUrl: String) {
        val url = when {
            rawUrl.isEmpty() -> null
            rawUrl.startsWith("/") -> ConversaApi.audioUrl(context, rawUrl)
            rawUrl.startsWith("https://", ignoreCase = true) -> rawUrl
            else -> null
        }
        if (url == null) {
            fail(context.getString(if (rawUrl.isEmpty()) R.string.lib_no_audio else R.string.lib_play_error))
            return
        }

        try {
            val media = MediaPlayer()
            player = media
            media.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            media.setDataSource(context, Uri.parse(url), mapOf("ngrok-skip-browser-warning" to "true"))
            media.setOnPreparedListener {
                if (current == request) {
                    preparingId = NO_CALL
                    playingId = id
                    it.start()
                    onChanged()
                }
            }
            media.setOnCompletionListener { stop() }
            media.setOnErrorListener { _, _, _ ->
                fail(context.getString(R.string.lib_play_error))
                true
            }
            media.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "Playback failed: ${e.javaClass.simpleName}")
            fail(context.getString(R.string.lib_play_error))
        }
    }

    private fun fail(message: String) {
        stop()
        onError(message)
    }

    private companion object {
        const val TAG = "CallAudioPlayer"
        const val NO_CALL = -1L
    }
}
