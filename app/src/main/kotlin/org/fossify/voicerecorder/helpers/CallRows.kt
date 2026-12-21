package org.fossify.voicerecorder.helpers

import android.content.Context
import android.content.res.ColorStateList
import android.text.format.DateUtils
import androidx.core.content.ContextCompat
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.ItemCallBinding
import org.fossify.voicerecorder.databinding.ItemCallRowBinding
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Fills the call rows used by the Call Library and the Agents tab. */
object CallRows {
    private const val SECONDS_PER_MINUTE = 60
    private const val ISO_SECONDS_END = 19
    private const val PREPARING_ALPHA = 0.4f
    private val NAME_KEYS = listOf("customerName", "customerNumber", "compactCallId", "enterpriseCallId", "title")

    /** Shows the call's ID, who took it, when, how long, its status and score. */
    fun bind(context: Context, row: ItemCallBinding, call: JSONObject) {
        val id = call.optLong("id")
        val textColor = context.getProperTextColor()
        row.callName.text = NAME_KEYS.map { call.stringOrEmpty(it) }.firstOrNull { it.isNotEmpty() } ?: "CALL-$id"
        row.callInfo.text = listOf(
            listOf("agentName", "externalName").map { call.stringOrEmpty(it) }.firstOrNull { it.isNotEmpty() }
                ?: context.getString(R.string.lib_unassigned_agent),
            formatDate(context, call.stringOrEmpty("date")),
            formatDuration(call.optInt("durationSeconds"))
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        row.callName.setTextColor(textColor)
        row.callInfo.setTextColor(textColor)
        row.callScore.setTextColor(textColor)
        row.callPlay.setColorFilter(context.getProperPrimaryColor())
        bindStatus(context, row, call.stringOrEmpty("status"))
        val score = if (call.isNull("score")) 0.0 else call.optDouble("score", 0.0)
        if (score > 0) {
            row.callScore.text = String.format(Locale.getDefault(), "%.0f%%", score)
            row.callScore.beVisible()
        } else {
            row.callScore.beGone()
        }
    }

    private fun bindStatus(context: Context, row: ItemCallBinding, status: String) {
        val (textRes, colorRes) = when (status.uppercase()) {
            "COMPLETED" -> R.string.lib_status_completed to R.color.badge_sent
            "FAILED" -> R.string.lib_status_failed to R.color.badge_failed
            else -> R.string.lib_status_processing to R.color.badge_sending
        }
        val color = ContextCompat.getColor(context, colorRes)
        row.callStatus.setText(textRes)
        row.callStatus.setTextColor(color)
        row.callStatus.compoundDrawableTintList = ColorStateList.valueOf(color)
    }

    /** Shows play, pause or a loading ring on the row of call [id]. */
    fun showPlayState(context: Context, row: ItemCallBinding, id: Long, player: CallAudioPlayer) {
        val isPlaying = player.isPlaying(id)
        val isPreparing = player.isPreparing(id)
        row.callPlay.setImageResource(if (isPlaying) R.drawable.ic_pause_vector else R.drawable.ic_play_vector)
        row.callPlay.contentDescription = context.getString(if (isPlaying) R.string.lib_pause else R.string.lib_play)
        row.callPlay.alpha = if (isPreparing) PREPARING_ALPHA else 1f
        if (isPreparing) row.callPlayLoading.beVisible() else row.callPlayLoading.beGone()
    }

    /** One table row of the Call Library: agent, customer number and duration. */
    fun bindTableRow(context: Context, row: ItemCallRowBinding, call: JSONObject) {
        val textColor = context.getProperTextColor()
        row.rowAgent.text = listOf("agentName", "externalName").map { call.stringOrEmpty(it) }
            .firstOrNull { it.isNotEmpty() } ?: context.getString(R.string.lib_unassigned_agent)
        row.rowCustomer.text = listOf("customerNumber", "customerName").map { call.stringOrEmpty(it) }
            .firstOrNull { it.isNotEmpty() } ?: "-"
        row.rowDuration.text = formatDuration(call.optInt("durationSeconds")).ifEmpty { "0:00" }
        listOf(row.rowAgent, row.rowCustomer, row.rowDuration).forEach { it.setTextColor(textColor) }
        row.rowPlay.setColorFilter(context.getProperPrimaryColor())
    }

    /** Shows play, pause or a loading ring on the table row of call [id]. */
    fun showTablePlayState(context: Context, row: ItemCallRowBinding, id: Long, player: CallAudioPlayer) {
        val isPlaying = player.isPlaying(id)
        val isPreparing = player.isPreparing(id)
        row.rowPlay.setImageResource(if (isPlaying) R.drawable.ic_pause_vector else R.drawable.ic_play_vector)
        row.rowPlay.contentDescription = context.getString(if (isPlaying) R.string.lib_pause else R.string.lib_play)
        row.rowPlay.alpha = if (isPreparing) PREPARING_ALPHA else 1f
        if (isPreparing) row.rowPlayLoading.beVisible() else row.rowPlayLoading.beGone()
    }

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) {
            return ""
        }

        return String.format(Locale.getDefault(), "%d:%02d", seconds / SECONDS_PER_MINUTE, seconds % SECONDS_PER_MINUTE)
    }

    /** The platform sends ISO dates in UTC, for example 2026-12-17T10:30:00.000Z. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun formatDate(context: Context, iso: String): String {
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
}
