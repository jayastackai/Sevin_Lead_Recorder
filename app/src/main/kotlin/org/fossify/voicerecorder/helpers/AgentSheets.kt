package org.fossify.voicerecorder.helpers

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.ItemCallBinding
import org.fossify.voicerecorder.databinding.ItemHighlightBinding
import org.fossify.voicerecorder.databinding.SheetAgentBinding
import org.fossify.voicerecorder.databinding.SheetCallBinding
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Pop-up sheets of the Dashboard: an agent with their numbers and recent calls, and one call with its recording,
 * summary and highlights. All data comes from the platform.
 */
@Suppress("TooManyFunctions")
object AgentSheets {
    private const val RECENT_CALLS = 20
    private const val MAX_HIGHLIGHTS = 6
    private const val DASH = "—"

    /** Shows [row]: name, team, calls, average score and flags, and the agent's latest calls. */
    fun showAgent(context: Context, row: DashRow, target: Double) {
        val dialog = BottomSheetDialog(context)
        val binding = SheetAgentBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)
        bindAgentHeader(context, binding, row, target)
        binding.sheetAgentClose.setOnClickListener { dialog.dismiss() }

        val rows = HashMap<Long, ItemCallBinding>()
        lateinit var player: CallAudioPlayer
        player = CallAudioPlayer(
            context,
            onChanged = { rows.forEach { (id, item) -> CallRows.showPlayState(context, item, id, player) } },
            onError = { message -> showStatus(binding, message) }
        )
        dialog.setOnDismissListener { player.stop() }
        dialog.show()

        val agentId = row.id
        if (agentId == null) {
            showStatus(binding, context.getString(R.string.sheet_no_calls))
        } else {
            loadAgentCalls(context, binding, agentId, rows, player)
        }
    }

    private fun bindAgentHeader(context: Context, binding: SheetAgentBinding, row: DashRow, target: Double) {
        binding.sheetAgentInitials.text = initials(row.name)
        binding.sheetAgentName.text = row.name
        binding.sheetAgentTeam.text = row.sub
        binding.sheetKpiCallsLabel.setText(R.string.sheet_calls)
        binding.sheetKpiCallsValue.text = row.calls.toString()
        binding.sheetKpiScoreLabel.setText(R.string.sheet_avg_qa)
        binding.sheetKpiScoreValue.text = row.score?.let { percent(it) } ?: DASH
        row.score?.let {
            val color = if (it >= target) R.color.quality_good else R.color.quality_coaching
            binding.sheetKpiScoreValue.setTextColor(ContextCompat.getColor(context, color))
        }
        binding.sheetKpiFlagsLabel.setText(R.string.sheet_flags)
        binding.sheetKpiFlagsValue.text = row.flags?.toString() ?: DASH
        if ((row.flags ?: 0) > 0) {
            binding.sheetKpiFlagsValue.setTextColor(ContextCompat.getColor(context, R.color.quality_failed))
        }
    }

    private fun loadAgentCalls(
        context: Context,
        binding: SheetAgentBinding,
        agentId: Long,
        rows: HashMap<Long, ItemCallBinding>,
        player: CallAudioPlayer
    ) {
        val query = mapOf(
            "agentId" to agentId.toString(), "showAll" to "true", "status" to "ALL",
            "limit" to RECENT_CALLS.toString(), "sortKey" to "date", "sortDirection" to "desc"
        )
        ConversaApi.get(context, "/calls", query) { result ->
            binding.sheetAgentLoading.beGone()
            result.onSuccess { data ->
                val calls = data.optJSONArray("calls")
                if ((calls?.length() ?: 0) == 0) {
                    showStatus(binding, context.getString(R.string.sheet_no_calls))
                    return@onSuccess
                }

                val inflater = LayoutInflater.from(context)
                forEach(calls) { call ->
                    val id = call.optLong("id")
                    val item = ItemCallBinding.inflate(inflater, binding.sheetAgentCalls, false)
                    CallRows.bind(context, item, call)
                    item.callPlay.setOnClickListener { player.toggle(id) }
                    item.root.setOnClickListener { showCall(context, id) }
                    rows[id] = item
                    binding.sheetAgentCalls.addView(item.root)
                }
                binding.sheetAgentCalls.beVisible()
            }.onFailure { showStatus(binding, it.message ?: context.getString(R.string.conversa_error_generic)) }
        }
    }

    private fun showStatus(binding: SheetAgentBinding, message: String) {
        binding.sheetAgentLoading.beGone()
        binding.sheetAgentStatus.text = message
        binding.sheetAgentStatus.beVisible()
    }

    /** Shows one call: who, when, how long, the recording, the summary with its score, and highlights. */
    fun showCall(context: Context, callId: Long) {
        val dialog = BottomSheetDialog(context)
        val binding = SheetCallBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)
        binding.sheetCallClose.setOnClickListener { dialog.dismiss() }
        binding.sheetCallId.text = "CALL-$callId"

        lateinit var player: CallAudioPlayer
        player = CallAudioPlayer(
            context,
            onChanged = { showPlayButton(binding, player, callId) },
            onError = { message ->
                binding.sheetCallStatus.text = message
                binding.sheetCallStatus.beVisible()
            }
        )
        binding.sheetCallPlay.setOnClickListener { player.toggle(callId) }
        dialog.setOnDismissListener { player.stop() }
        dialog.show()

        ConversaApi.get(context, "/calls/$callId/sidebar", emptyMap()) { result ->
            binding.sheetCallLoading.beGone()
            result.onSuccess { bindCall(context, binding, it) }.onFailure {
                binding.sheetCallStatus.text = it.message ?: context.getString(R.string.conversa_error_generic)
                binding.sheetCallStatus.beVisible()
            }
        }
    }

    private fun showPlayButton(binding: SheetCallBinding, player: CallAudioPlayer, callId: Long) {
        binding.sheetCallPlay.setText(
            when {
                player.isPreparing(callId) -> R.string.sheet_loading_recording
                player.isPlaying(callId) -> R.string.sheet_pause_recording
                else -> R.string.sheet_play_recording
            }
        )
    }

    private fun bindCall(context: Context, binding: SheetCallBinding, data: JSONObject) {
        val summary = data.optJSONObject("summary") ?: JSONObject()
        val callId = summary.stringOrEmpty("compactCallId").ifEmpty { binding.sheetCallId.text.toString() }
        val duration = CallRows.formatDuration(summary.optInt("durationSeconds")).ifEmpty { "0:00" }
        binding.sheetCallId.text = "$callId · $duration"
        val customer = listOf("customer", "customerNumber").map { summary.stringOrEmpty(it) }
            .firstOrNull { it.isNotEmpty() && it != "Unknown" } ?: summary.stringOrEmpty("customerNumber")
        binding.sheetCallCustomer.text = customer.ifEmpty { callId }
        binding.sheetCallInitials.text = initials(summary.stringOrEmpty("agentName"))
        binding.sheetCallMeta.text = listOf(
            summary.stringOrEmpty("agentName"),
            CallRows.formatDate(context, summary.stringOrEmpty("createdAt"))
        ).filter { it.isNotEmpty() }.joinToString(" · ")

        val score = if (summary.isNull("overallScore")) null else summary.optDouble("overallScore", 0.0)
        binding.sheetCallScore.text = score?.let { context.getString(R.string.sheet_score_qa, percent(it)) }.orEmpty()
        binding.sheetCallSummary.text = summary.stringOrEmpty("summary").ifEmpty {
            context.getString(R.string.sheet_no_summary)
        }
        bindHighlights(context, binding, data)
    }

    /** Compliance violations first, then risks, coaching and suggestions. */
    private fun bindHighlights(context: Context, binding: SheetCallBinding, data: JSONObject) {
        val items = ArrayList<Triple<String, String, Int>>()
        forEach(data.optJSONArray("complianceViolations")) {
            items.add(Triple(it.stringOrEmpty("label"), it.stringOrEmpty("text"), R.color.quality_failed))
        }
        val groups = data.optJSONObject("groupedInsights")
        val kinds = listOf(
            "risks" to R.color.quality_failed,
            "coaching" to R.color.quality_coaching,
            "suggestions" to R.color.badge_sent
        )
        kinds.forEach { (key, color) ->
                forEach(groups?.optJSONArray(key)) { group ->
                    forEach(group.optJSONArray("items")) {
                        val title = it.stringOrEmpty("title").ifEmpty { group.stringOrEmpty("title") }
                        items.add(Triple(title, it.stringOrEmpty("description"), color))
                    }
                }
            }

        val shown = items.filter { it.first.isNotEmpty() || it.second.isNotEmpty() }.take(MAX_HIGHLIGHTS)
        binding.sheetCallHighlightsTitle.beVisibleIf(shown.isNotEmpty())
        val inflater = LayoutInflater.from(context)
        for ((title, text, color) in shown) {
            val item = ItemHighlightBinding.inflate(inflater, binding.sheetCallHighlights, false)
            item.highlightTitle.text = title.ifEmpty { text }
            item.highlightText.text = if (title.isEmpty()) "" else text
            item.highlightText.beVisibleIf(title.isNotEmpty() && text.isNotEmpty())
            item.highlightDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, color))
            binding.sheetCallHighlights.addView(item.root)
        }
    }

    private fun forEach(array: JSONArray?, action: (JSONObject) -> Unit) {
        for (index in 0 until (array?.length() ?: 0)) {
            array?.optJSONObject(index)?.let(action)
        }
    }

    private fun percent(value: Double) = String.format(Locale.getDefault(), "%.0f%%", value)

    private fun initials(name: String): String =
        name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
}
