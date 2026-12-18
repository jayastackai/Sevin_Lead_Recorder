package org.fossify.voicerecorder.fragments

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.text.format.DateUtils
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.core.view.children
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setDebouncedClickListener
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.activities.LoginActivity
import org.fossify.voicerecorder.databinding.FragmentCallLibraryBinding
import org.fossify.voicerecorder.databinding.ItemCallBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.ConversaApi
import org.fossify.voicerecorder.helpers.ConversaException
import org.fossify.voicerecorder.helpers.ConversaUser
import org.fossify.voicerecorder.helpers.WebhookUploader
import org.fossify.voicerecorder.helpers.stringOrEmpty
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Call Library tab: the total and unassigned call counts and a paged list of the organisation's calls. Each call
 * has a play button that streams its audio.
 */
@Suppress("TooManyFunctions")
class CallLibraryFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment(context, attributeSet) {

    private lateinit var binding: FragmentCallLibraryBinding
    private val rows = HashMap<Long, ItemCallBinding>()
    private var source = SOURCE_UNASSIGNED
    private var page = 0
    private var totalPages = 0
    private var isLoading = false
    private var player: MediaPlayer? = null
    private var playingId = NO_CALL
    private var preparingId = NO_CALL
    private var playRequest = 0

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentCallLibraryBinding.bind(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        binding.libraryStatTotal.statLabel.setText(R.string.lib_total)
        binding.libraryStatUnassigned.statLabel.setText(R.string.lib_unassigned)
        binding.libraryMore.setDebouncedClickListener { loadPage(page + 1) }
        binding.libraryFilter.check(R.id.library_filter_unassigned)
        binding.libraryFilter.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                source = if (checkedId == R.id.library_filter_all) SOURCE_ALL else SOURCE_UNASSIGNED
                resetList()
                loadPage(1)
            }
        }
        binding.libraryStatus.setOnClickListener { reload() }
        setupColors()
        reload()
    }

    override fun onDetachedFromWindow() {
        stopPlayback()
        super.onDetachedFromWindow()
    }

    override fun onResume() {
        setupColors()
    }

    override fun onPause() {
        pausePlayback()
    }

    override fun onDestroy() {
        stopPlayback()
    }

    private fun setupColors() {
        val textColor = context.getProperTextColor()
        val primary = context.getProperPrimaryColor()
        binding.libraryTitle.setTextColor(textColor)
        binding.libraryStatus.setTextColor(textColor)
        binding.libraryMore.setTextColor(textColor)
        binding.libraryFilter.children.filterIsInstance<TextView>().forEach { it.setTextColor(textColor) }
        listOf(binding.libraryStatTotal, binding.libraryStatUnassigned).forEach {
            it.statValue.setTextColor(primary)
            it.statLabel.setTextColor(textColor)
        }
        binding.libraryLoading.setIndicatorColor(primary)
    }

    private fun reload() {
        val user = ConversaUser.fromJson(context.config.conversaUser)
        if (user == null) {
            goToLogin()
            return
        }

        resetList()
        binding.libraryStats.beGone()
        if (!user.canSeeManagerDashboard) {
            showStatus(R.string.dash_not_allowed)
            return
        }

        binding.libraryStatus.beGone()
        ConversaApi.get(context, "/calls/overview", emptyMap()) { result ->
            result.onSuccess { showCounts(it) }.onFailure { showError(it) }
        }
        loadPage(1)
    }

    private fun resetList() {
        stopPlayback()
        binding.libraryCalls.removeAllViews()
        rows.clear()
        binding.libraryMore.beGone()
        binding.libraryStatus.beGone()
        page = 0
        totalPages = 0
    }

    private fun showCounts(data: JSONObject) {
        binding.libraryStatTotal.statValue.text = data.optInt("total").toString()
        binding.libraryStatUnassigned.statValue.text = data.optInt("unassigned").toString()
        binding.libraryStats.beVisible()
    }

    private fun loadPage(next: Int) {
        if (isLoading) {
            return
        }

        isLoading = true
        binding.libraryLoading.beVisible()
        binding.libraryMore.beGone()
        val query = mapOf("page" to next.toString(), "limit" to PAGE_SIZE.toString())
        val path = if (source == SOURCE_ALL) "/calls" else "/calls/unassigned"
        ConversaApi.get(context, path, query) { result ->
            isLoading = false
            binding.libraryLoading.beGone()
            result.onSuccess { showCalls(next, it) }.onFailure { showError(it) }
        }
    }

    private fun showCalls(loadedPage: Int, data: JSONObject) {
        page = loadedPage
        val pagination = data.optJSONObject("pagination")
        totalPages = pagination?.optInt("totalPages") ?: 0
        val calls = data.optJSONArray("calls")
        val inflater = LayoutInflater.from(context)
        for (index in 0 until (calls?.length() ?: 0)) {
            calls?.optJSONObject(index)?.let { addRow(inflater, it) }
        }

        if (rows.isEmpty()) {
            showStatus(if (source == SOURCE_ALL) R.string.lib_no_calls else R.string.lib_no_unassigned)
        } else {
            binding.libraryStatus.beGone()
        }

        binding.libraryMore.visibility = if (page < totalPages) View.VISIBLE else View.GONE
    }

    private fun addRow(inflater: LayoutInflater, call: JSONObject) {
        val id = call.optLong("id")
        val row = ItemCallBinding.inflate(inflater, binding.libraryCalls, false)
        val textColor = context.getProperTextColor()
        row.callName.text = listOf("customerName", "customerNumber", "compactCallId", "enterpriseCallId", "title")
            .map { call.stringOrEmpty(it) }.firstOrNull { it.isNotEmpty() } ?: "CALL-$id"
        row.callInfo.text = listOf(
            listOf("agentName", "externalName").map { call.stringOrEmpty(it) }.firstOrNull { it.isNotEmpty() }
                ?: context.getString(R.string.lib_unassigned_agent),
            formatDate(call.stringOrEmpty("date")),
            formatDuration(call.optInt("durationSeconds"))
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        row.callName.setTextColor(textColor)
        row.callInfo.setTextColor(textColor)
        row.callPlay.setColorFilter(context.getProperPrimaryColor())
        bindStatus(row, call.stringOrEmpty("status"))
        row.callPlay.setOnClickListener { togglePlay(id) }
        rows[id] = row
        binding.libraryCalls.addView(row.root)
    }

    private fun bindStatus(row: ItemCallBinding, status: String) {
        val (textRes, colorRes) = when (status.uppercase()) {
            "COMPLETED" -> R.string.lib_status_completed to R.color.badge_sent
            "FAILED" -> R.string.lib_status_failed to R.color.badge_failed
            else -> R.string.lib_status_processing to R.color.badge_sending
        }
        row.callStatus.setText(textRes)
        row.callStatus.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, colorRes))
    }

    private fun togglePlay(id: Long) {
        val current = player
        when {
            id == playingId && current != null -> {
                if (current.isPlaying) current.pause() else current.start()
                showPlayIcons()
            }

            id == preparingId -> stopPlayback()
            else -> startPlayback(id)
        }
    }

    private fun startPlayback(id: Long) {
        stopPlayback()
        preparingId = id
        val request = ++playRequest
        showPlayIcons()
        ConversaApi.get(context, "/calls/$id/sidebar", emptyMap()) { result ->
            if (request != playRequest) {
                return@get
            }

            result.onSuccess { prepare(id, request, it.stringOrEmpty("audioUrl")) }.onFailure {
                playFailed(it.message ?: context.getString(R.string.lib_play_error))
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun prepare(id: Long, request: Int, rawUrl: String) {
        val url = when {
            rawUrl.isEmpty() -> null
            rawUrl.startsWith("/") -> WebhookUploader.DEFAULT_ORIGIN + rawUrl
            rawUrl.startsWith("https://", ignoreCase = true) -> rawUrl
            else -> null
        }
        if (url == null) {
            playFailed(context.getString(if (rawUrl.isEmpty()) R.string.lib_no_audio else R.string.lib_play_error))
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
            media.setDataSource(url)
            media.setOnPreparedListener {
                if (request == playRequest) {
                    preparingId = NO_CALL
                    playingId = id
                    it.start()
                    showPlayIcons()
                }
            }
            media.setOnCompletionListener { stopPlayback() }
            media.setOnErrorListener { _, _, _ ->
                playFailed(context.getString(R.string.lib_play_error))
                true
            }
            media.prepareAsync()
        } catch (e: Exception) {
            playFailed(context.getString(R.string.lib_play_error), e)
        }
    }

    private fun playFailed(message: String, cause: Throwable? = null) {
        cause?.let { android.util.Log.w(TAG, "Playback failed: ${it.javaClass.simpleName}") }
        stopPlayback()
        binding.libraryStatus.text = message
        binding.libraryStatus.beVisible()
    }

    private fun pausePlayback() {
        if (player?.isPlaying == true) {
            player?.pause()
            showPlayIcons()
        }
    }

    private fun stopPlayback() {
        playRequest++
        player?.run {
            setOnPreparedListener(null)
            setOnCompletionListener(null)
            setOnErrorListener(null)
            release()
        }
        player = null
        playingId = NO_CALL
        preparingId = NO_CALL
        if (::binding.isInitialized) {
            showPlayIcons()
        }
    }

    private fun showPlayIcons() {
        for ((id, row) in rows) {
            val isPlaying = id == playingId && player?.isPlaying == true
            val isPreparing = id == preparingId
            row.callPlay.setImageResource(if (isPlaying) R.drawable.ic_pause_vector else R.drawable.ic_play_vector)
            row.callPlay.contentDescription =
                context.getString(if (isPlaying) R.string.lib_pause else R.string.lib_play)
            row.callPlay.alpha = if (isPreparing) PREPARING_ALPHA else 1f
            if (isPreparing) row.callPlayLoading.beVisible() else row.callPlayLoading.beGone()
        }
    }

    private fun showError(error: Throwable) {
        if (error is ConversaException && error.code == SESSION_EXPIRED) {
            goToLogin()
            return
        }

        binding.libraryStatus.text = (error as? ConversaException)?.message
            ?: context.getString(R.string.conversa_error_generic)
        binding.libraryStatus.beVisible()
    }

    private fun showStatus(@StringRes messageRes: Int) {
        binding.libraryLoading.beGone()
        binding.libraryStatus.setText(messageRes)
        binding.libraryStatus.beVisible()
    }

    private fun goToLogin() {
        stopPlayback()
        (context as? Activity)?.let { LoginActivity.start(it) }
    }

    private fun formatDuration(seconds: Int): String {
        if (seconds <= 0) {
            return ""
        }

        return String.format(Locale.getDefault(), "%d:%02d", seconds / SECONDS_PER_MINUTE, seconds % SECONDS_PER_MINUTE)
    }

    /** The platform sends ISO dates in UTC, for example 2026-12-17T10:30:00.000Z. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun formatDate(iso: String): String {
        if (iso.length < ISO_SECONDS_END) {
            return ""
        }

        return try {
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
            parser.timeZone = TimeZone.getTimeZone("UTC")
            val time = parser.parse(iso.substring(0, ISO_SECONDS_END))?.time ?: return ""
            DateUtils.formatDateTime(
                context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
            )
        } catch (e: Exception) {
            ""
        }
    }

    companion object {
        private const val TAG = "CallLibrary"
        private const val NO_CALL = -1L
        private const val SOURCE_UNASSIGNED = 0
        private const val SOURCE_ALL = 1
        private const val SECONDS_PER_MINUTE = 60
        private const val PAGE_SIZE = 20
        private const val SESSION_EXPIRED = "SESSION_EXPIRED"
        private const val ISO_SECONDS_END = 19
        private const val PREPARING_ALPHA = 0.4f
    }
}
