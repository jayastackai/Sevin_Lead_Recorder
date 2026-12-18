package org.fossify.voicerecorder.fragments

import android.app.Activity
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import androidx.annotation.StringRes
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setDebouncedClickListener
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.activities.LoginActivity
import org.fossify.voicerecorder.databinding.FragmentDashboardBinding
import org.fossify.voicerecorder.databinding.ItemDashboardAgentBinding
import org.fossify.voicerecorder.databinding.ItemDashboardStatBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.ConversaApi
import org.fossify.voicerecorder.helpers.ConversaException
import org.fossify.voicerecorder.helpers.ConversaUser
import org.json.JSONObject
import java.util.Locale

/** Dashboard tab: call totals and the busiest agents for the signed-in manager, for a chosen date range. */
@Suppress("TooManyFunctions")
class DashboardFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment(context, attributeSet) {

    private lateinit var binding: FragmentDashboardBinding
    private var filter = FILTER_LAST7
    private var requestId = 0
    private var loadedFor: String? = null

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentDashboardBinding.bind(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        binding.dashboardFilter.check(R.id.dashboard_filter_7)
        binding.dashboardFilter.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                filter = when (checkedId) {
                    R.id.dashboard_filter_today -> FILTER_TODAY
                    R.id.dashboard_filter_30 -> FILTER_LAST30
                    else -> FILTER_LAST7
                }
                load()
            }
        }
        binding.dashboardSignOut.setDebouncedClickListener { signOut() }
        binding.dashboardStatus.setOnClickListener { load() }
        setupLabels()
        setupColors()
        load()
    }

    override fun onResume() {
        setupColors()
    }

    override fun onDestroy() {
        requestId++
    }

    private fun setupLabels() {
        binding.dashboardStatTotal.statLabel.setText(R.string.dash_stat_total)
        binding.dashboardStatCompleted.statLabel.setText(R.string.dash_stat_completed)
        binding.dashboardStatFailed.statLabel.setText(R.string.dash_stat_failed)
        binding.dashboardStatDuration.statLabel.setText(R.string.dash_stat_duration)
    }

    private fun setupColors() {
        val textColor = context.getProperTextColor()
        val primary = context.getProperPrimaryColor()
        listOf(
            binding.dashboardHello, binding.dashboardRole, binding.dashboardStatus,
            binding.dashboardAgentsTitle, binding.dashboardAgentsEmpty, binding.dashboardSignOut
        ).forEach { it.setTextColor(textColor) }
        listOf<ItemDashboardStatBinding>(
            binding.dashboardStatTotal, binding.dashboardStatCompleted,
            binding.dashboardStatFailed, binding.dashboardStatDuration
        ).forEach {
            it.statValue.setTextColor(primary)
            it.statLabel.setTextColor(textColor)
        }
        binding.dashboardLoading.setIndicatorColor(primary)
    }

    private fun currentUser(): ConversaUser? = ConversaUser.fromJson(context.config.conversaUser)

    private fun load() {
        val user = currentUser()
        if (user == null) {
            goToLogin()
            return
        }

        binding.dashboardHello.text = context.getString(R.string.dash_hello, user.name.ifEmpty { user.email })
        binding.dashboardRole.text = context.getString(
            R.string.dash_role_org, user.role.lowercase().replace('_', ' '), user.organization
        ).trimEnd(' ', '·')
        binding.dashboardContent.beGone()
        if (!user.canSeeManagerDashboard) {
            showStatus(R.string.dash_not_allowed)
            return
        }

        val id = ++requestId
        binding.dashboardStatus.beGone()
        binding.dashboardLoading.beVisible()
        ConversaApi.get(
            context, "/dashboard/manager/analytics", mapOf("filter" to filter, "view" to "calls")
        ) { result ->
            if (id == requestId) {
                result.onSuccess { loadAgents(id, it) }.onFailure { showError(it) }
            }
        }
    }

    private fun loadAgents(id: Int, analytics: JSONObject) {
        val query = mapOf(
            "filter" to filter, "limit" to AGENT_LIMIT.toString(), "sortBy" to "calls", "sortOrder" to "desc"
        )
        ConversaApi.get(context, "/dashboard/manager/agents", query) { result ->
            if (id == requestId) {
                result.onSuccess { showData(analytics, it) }.onFailure { showError(it) }
            }
        }
    }

    private fun showData(analytics: JSONObject, agents: JSONObject) {
        binding.dashboardLoading.beGone()
        binding.dashboardStatus.beGone()
        binding.dashboardStatTotal.statValue.text = analytics.optInt("totalCalls").toString()
        binding.dashboardStatCompleted.statValue.text = analytics.optInt("completedCalls").toString()
        binding.dashboardStatFailed.statValue.text = analytics.optInt("failedCallsCount").toString()
        binding.dashboardStatDuration.statValue.text = formatDuration(analytics.optDouble("avgDuration", 0.0))
        showAgents(agents)
        binding.dashboardContent.beVisible()
        loadedFor = filter
    }

    private fun showAgents(data: JSONObject) {
        binding.dashboardAgents.removeAllViews()
        val agents = data.optJSONArray("agents")
        val count = agents?.length() ?: 0
        binding.dashboardAgentsEmpty.beVisibleIf(count == 0)
        val inflater = LayoutInflater.from(context)
        val textColor = context.getProperTextColor()
        for (index in 0 until count) {
            val agent = agents?.optJSONObject(index) ?: continue
            val row = ItemDashboardAgentBinding.inflate(inflater, binding.dashboardAgents, false)
            row.agentName.text = agent.optString("name")
            row.agentTeam.text = agent.optString("team")
            row.agentCalls.text = context.getString(R.string.dash_agent_calls, agent.optInt("completedCalls"))
            val score = agent.optDouble("avgScore", 0.0)
            row.agentScore.text = if (score > 0) {
                context.getString(R.string.dash_agent_score, String.format(Locale.getDefault(), "%.0f", score))
            } else {
                ""
            }
            listOf(row.agentName, row.agentTeam, row.agentCalls, row.agentScore).forEach { it.setTextColor(textColor) }
            binding.dashboardAgents.addView(row.root)
        }
    }

    private fun showError(error: Throwable) {
        binding.dashboardLoading.beGone()
        if (error is ConversaException && error.code == SESSION_EXPIRED) {
            goToLogin()
            return
        }

        binding.dashboardStatus.text = (error as? ConversaException)?.message
            ?: context.getString(R.string.conversa_error_generic)
        binding.dashboardStatus.beVisible()
    }

    private fun showStatus(@StringRes messageRes: Int) {
        binding.dashboardLoading.beGone()
        binding.dashboardStatus.setText(messageRes)
        binding.dashboardStatus.beVisible()
    }

    private fun signOut() {
        ConversaApi.logout(context) { goToLogin() }
    }

    private fun goToLogin() {
        requestId++
        (context as? Activity)?.let { LoginActivity.start(it) }
    }

    private fun formatDuration(seconds: Double): String {
        val total = seconds.toLong().coerceAtLeast(0)
        return String.format(Locale.getDefault(), "%d:%02d", total / SECONDS_PER_MINUTE, total % SECONDS_PER_MINUTE)
    }

    companion object {
        private const val FILTER_TODAY = "today"
        private const val FILTER_LAST7 = "last7"
        private const val FILTER_LAST30 = "last30"
        private const val SESSION_EXPIRED = "SESSION_EXPIRED"
        private const val AGENT_LIMIT = 10
        private const val SECONDS_PER_MINUTE = 60
    }
}
