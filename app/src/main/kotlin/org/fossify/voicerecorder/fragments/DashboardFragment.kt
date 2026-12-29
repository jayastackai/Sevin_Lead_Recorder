package org.fossify.voicerecorder.fragments

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.LayoutInflater
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.PopupMenu
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.activities.LoginActivity
import org.fossify.voicerecorder.databinding.FragmentDashboardBinding
import org.fossify.voicerecorder.databinding.ItemDashboardAgentBinding
import org.fossify.voicerecorder.databinding.ItemDashboardKpiBinding
import org.fossify.voicerecorder.databinding.ItemLegendBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.AgentSheets
import org.fossify.voicerecorder.helpers.ConversaApi
import org.fossify.voicerecorder.helpers.DayPoint
import org.fossify.voicerecorder.helpers.ConversaException
import org.fossify.voicerecorder.helpers.ConversaUser
import org.fossify.voicerecorder.helpers.DashRow
import org.fossify.voicerecorder.helpers.DashboardData
import org.fossify.voicerecorder.helpers.DashboardParser
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/**
 * Dashboard tab: the key numbers, the score and volume trend, the call quality split and a scorecard of teams (for
 * admins) or agents (for managers), for a chosen period. Every number comes from the platform.
 */
@Suppress("TooManyFunctions")
class DashboardFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment(context, attributeSet) {

    private lateinit var binding: FragmentDashboardBinding
    private var filter = FILTER_LAST7
    private var requestId = 0

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentDashboardBinding.bind(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        binding.dashboardPeriod.setOnClickListener { showPeriodMenu() }
        binding.dashboardStatus.setOnClickListener { load() }
        binding.dashboardRefresh.setOnRefreshListener { load(pulled = true) }
        setupColors()
        load()
    }

    override fun onResume() {
        setupColors()
    }

    override fun onPageShown() {
        if (isAttachedToWindow) {
            load(pulled = true)
        }
    }

    override fun onDestroy() {
        requestId++
    }

    private fun setupColors() {
        val textColor = context.getProperTextColor()
        listOf(
            binding.dashboardHello, binding.dashboardRole, binding.dashboardStatus, binding.dashboardTrendTitle,
            binding.dashboardTrendSub, binding.dashboardTrendLegend, binding.dashboardSplitTitle,
            binding.dashboardSplitSub, binding.dashboardDonutTotal, binding.dashboardDonutLabel,
            binding.dashboardAgentsTitle, binding.dashboardAgentsEmpty
        ).forEach { it.setTextColor(textColor) }
        listOf(
            binding.dashboardKpiCalls, binding.dashboardKpiScore,
            binding.dashboardKpiFailed, binding.dashboardKpiFlags
        ).forEach {
            it.kpiLabel.setTextColor(textColor)
            it.kpiValue.setTextColor(textColor)
            it.kpiSub.setTextColor(textColor)
        }
        binding.dashboardLoading.setIndicatorColor(context.getProperPrimaryColor())
    }

    /** The date button opens Today / 7 days / 30 days. Picking one reloads the dashboard. */
    private fun showPeriodMenu() {
        PopupMenu(ContextThemeWrapper(context, R.style.AuditAiPopupTheme), binding.dashboardPeriod).apply {
            inflate(R.menu.menu_dashboard_period)
            setOnMenuItemClickListener { item ->
                val (picked, label) = when (item.itemId) {
                    R.id.period_today -> FILTER_TODAY to R.string.dash_filter_today
                    R.id.period_30 -> FILTER_LAST30 to R.string.dash_filter_30
                    else -> FILTER_LAST7 to R.string.dash_filter_7
                }
                binding.dashboardPeriod.setText(label)
                if (picked != filter) {
                    filter = picked
                    load()
                }
                true
            }
            show()
        }
    }

    private fun currentUser(): ConversaUser? = ConversaUser.fromJson(context.config.conversaUser)

    /** [pulled] keeps the numbers on screen while the new ones load, for pull-down and tab refreshes. */
    private fun load(pulled: Boolean = false) {
        val user = currentUser()
        if (user == null) {
            goToLogin()
            return
        }

        binding.dashboardHello.text = context.getString(R.string.dash_hello, user.name.ifEmpty { user.email })
        binding.dashboardRole.text = context.getString(
            R.string.dash_role_org, user.role.lowercase().replace('_', ' '), user.organization
        ).trimEnd(' ', '·')
        if (!pulled) {
            binding.dashboardContent.beGone()
        }
        if (user.isAgent) {
            val id = ++requestId
            binding.dashboardStatus.beGone()
            binding.dashboardLoading.beVisibleIf(!pulled)
            loadAgent(id)
            return
        }

        if (!user.canSeeManagerDashboard) {
            showStatus(R.string.dash_not_allowed)
            return
        }

        val id = ++requestId
        binding.dashboardStatus.beGone()
        binding.dashboardLoading.beVisibleIf(!pulled)
        if (user.isOrganizationWide) {
            loadOrganization(id, user)
        } else {
            loadManager(id)
        }
    }

    /** An agent sees only their own numbers, worked out from their own calls. */
    private fun loadAgent(id: Int) {
        fetchAgentCalls(filter) { result ->
            if (id == requestId) {
                result.onSuccess { render(it) }.onFailure { showError(it) }
            }
        }
    }

    private fun fetchAgentCalls(period: String, callback: (Result<DashboardData>) -> Unit) {
        val today = LocalDate.now(ZoneOffset.UTC)
        val start = today.minusDays(
            when (period) {
                FILTER_TODAY -> 0L
                FILTER_LAST30 -> LAST30_BACK
                else -> LAST7_BACK
            }
        )
        val query = mapOf(
            "page" to "1",
            "limit" to AGENT_CALL_LIMIT.toString(),
            "filter" to "custom",
            "startDate" to start.toString(),
            "endDate" to today.toString()
        )
        ConversaApi.get(context, "/calls/my-calls", query) { result ->
            callback(result.map { DashboardParser.fromAgentCalls(it.optJSONArray("calls"), start, today) })
        }
    }

    private fun loadManager(id: Int) {
        ConversaApi.get(
            context, "/dashboard/manager/analytics", mapOf("filter" to filter, "view" to "calls")
        ) { result ->
            if (id == requestId) {
                result.onSuccess { analytics ->
                    loadAgentRows(id) { rows -> render(DashboardParser.fromManager(analytics, rows)) }
                }.onFailure { showError(it) }
            }
        }
    }

    /**
     * Loads the agents (name, team, calls, average score) and the compliance flags per agent, then hands
     * the merged rows to [onRows]. Flags that cannot be loaded show as a dash instead of a false zero.
     */
    private fun loadAgentRows(id: Int, onRows: (List<DashRow>) -> Unit) {
        val agentQuery = mapOf(
            "filter" to filter, "limit" to AGENT_LIMIT.toString(), "sortBy" to "calls", "sortOrder" to "desc"
        )
        ConversaApi.get(context, "/dashboard/manager/agents", agentQuery) { agentsResult ->
            if (id != requestId) {
                return@get
            }

            agentsResult.onFailure { showError(it) }
            val agents = agentsResult.getOrNull() ?: return@get
            val flagsQuery = mapOf("filter" to filter, "view" to "team-leaders")
            ConversaApi.get(context, "/dashboard/manager/analytics", flagsQuery) { flagsResult ->
                if (id == requestId) {
                    val flags = DashboardParser.flagsByAgent(flagsResult.getOrNull())
                    onRows(DashboardParser.agentRows(agents.optJSONArray("agents"), flags))
                }
            }
        }
    }

    /** Admins need the organisation's call type. Older saved sign-ins do not have it yet, so it is fetched. */
    private fun loadOrganization(id: Int, user: ConversaUser) {
        if (user.verticals.isEmpty()) {
            ConversaApi.refreshProfile(context, user) { result ->
                if (id != requestId) {
                    return@refreshProfile
                }

                val refreshed = result.getOrNull()
                if (refreshed != null && refreshed.verticals.isNotEmpty()) {
                    loadOrganization(id, refreshed)
                } else if (result.isFailure) {
                    result.onFailure { showError(it) }
                } else {
                    showStatus(R.string.dash_no_vertical)
                }
            }
            return
        }

        val query = mapOf("filter" to filter, "vertical" to user.verticals.first())
        ConversaApi.get(context, "/dashboard/admin/overview", query) { result ->
            if (id == requestId) {
                result.onSuccess { render(DashboardParser.fromAdmin(it)) }.onFailure { showError(it) }
            }
        }
    }

    private fun render(data: DashboardData) {
        binding.dashboardRefresh.isRefreshing = false
        binding.dashboardLoading.beGone()
        binding.dashboardStatus.beGone()
        renderKpis(data)
        renderTrend(data)
        renderSplit(data)
        renderRows(data)
        binding.dashboardScorecardCard.beVisibleIf(currentUser()?.isAgent != true)
        binding.dashboardContent.beVisible()
    }

    private fun renderKpis(data: DashboardData) {
        val green = color(R.color.quality_good)
        val red = color(R.color.quality_failed)
        val textColor = context.getProperTextColor()
        val target = data.target.toInt()

        binding.dashboardKpiCalls.kpiLabel.setText(R.string.dash_calls)
        binding.dashboardKpiCalls.kpiValue.text = data.totalCalls.toString()
        binding.dashboardKpiCalls.kpiSub.text = if (data.avgDurationSeconds > 0) {
            context.getString(R.string.dash_avg_suffix, formatDuration(data.avgDurationSeconds))
        } else {
            ""
        }
        binding.dashboardKpiCalls.kpiSub.setTextColor(textColor)

        val score = data.avgScore
        binding.dashboardKpiScore.kpiLabel.setText(R.string.dash_avg_score)
        binding.dashboardKpiScore.kpiValue.text =
            if (score == null) "—" else String.format(Locale.getDefault(), "%.0f%%", score)
        val met = score != null && score >= data.target
        binding.dashboardKpiScore.kpiSub.text = when {
            score == null -> ""
            met -> context.getString(R.string.dash_target_met, target)
            else -> context.getString(R.string.dash_target_missed, target)
        }
        binding.dashboardKpiScore.kpiSub.setTextColor(if (met) green else red)

        binding.dashboardKpiFailed.kpiLabel.setText(R.string.dash_failed_calls)
        binding.dashboardKpiFailed.kpiValue.text = data.failedCalls.toString()
        binding.dashboardKpiFailed.kpiSub.setText(
            if (data.failedCalls > 0) R.string.dash_needs_attention else R.string.dash_all_clear
        )
        binding.dashboardKpiFailed.kpiSub.setTextColor(if (data.failedCalls > 0) red else green)

        binding.dashboardKpiFlags.kpiLabel.setText(R.string.dash_flags)
        binding.dashboardKpiFlags.kpiValue.text = data.flags.toString()
        binding.dashboardKpiFlags.kpiSub.text = if (data.flags > 0) {
            context.getString(R.string.dash_flags_rate, data.flagRate)
        } else {
            context.getString(R.string.dash_none)
        }
        binding.dashboardKpiFlags.kpiSub.setTextColor(if (data.flags > 0) red else textColor)
    }

    /** The call volume chart always covers the last 5 days, whichever period is selected. */
    private fun renderTrend(data: DashboardData) {
        if (filter == FILTER_LAST7) {
            showVolume(data.trend)
            return
        }

        val id = requestId
        val user = currentUser() ?: return
        val onResult: (Result<org.json.JSONObject>) -> Unit = { result ->
            if (id == requestId) {
                result.onSuccess { json ->
                    val trend = when {
                        user.isOrganizationWide -> DashboardParser.fromAdmin(json).trend
                        else -> DashboardParser.fromManager(json, emptyList()).trend
                    }
                    showVolume(trend)
                }.onFailure { binding.dashboardTrendCard.beGone() }
            }
        }

        if (user.isAgent) {
            fetchAgentCalls(FILTER_LAST7) { result ->
                if (id == requestId) {
                    result.onSuccess { showVolume(it.trend) }.onFailure { binding.dashboardTrendCard.beGone() }
                }
            }
        } else if (user.isOrganizationWide) {
            val vertical = user.verticals.firstOrNull() ?: return
            val query = mapOf("filter" to FILTER_LAST7, "vertical" to vertical)
            ConversaApi.get(context, "/dashboard/admin/overview", query, onResult)
        } else {
            val query = mapOf("filter" to FILTER_LAST7, "view" to "calls")
            ConversaApi.get(context, "/dashboard/manager/analytics", query, onResult)
        }
    }

    /** The last [VOLUME_DAYS] days ending today, with 0 calls for days the platform sent nothing for. */
    private fun lastDays(trend: List<DayPoint>): List<DayPoint> {
        val byDay = trend.associateBy { it.date.take(DATE_KEY_LENGTH) }
        val today = LocalDate.now(ZoneOffset.UTC)
        return (VOLUME_DAYS - 1 downTo 0).map { back ->
            val day = today.minusDays(back.toLong()).toString()
            byDay[day]?.copy(date = day) ?: DayPoint(day, null, 0, 0, 0)
        }
    }

    private fun showVolume(trend: List<DayPoint>) {
        val days = lastDays(trend)
        binding.dashboardTrendCard.beVisibleIf(days.isNotEmpty())
        binding.dashboardTrendChart.onSelect = { index ->
            val calls = days.getOrNull(index)?.calls ?: 0
            binding.dashboardTrendPill.text = context.resources.getQuantityString(
                R.plurals.dash_volume_pill, calls, binding.dashboardTrendChart.dateLabel(index), calls
            )
        }
        binding.dashboardTrendChart.setData(days, context.getProperPrimaryColor())
    }

    private fun renderSplit(data: DashboardData) {
        val segments = if (data.hasQuality) {
            listOf(
                Triple(R.string.dash_good, data.good, R.color.quality_good),
                Triple(R.string.dash_coaching, data.bad, R.color.quality_coaching),
                Triple(R.string.dash_failed, data.failedCalls, R.color.quality_failed)
            )
        } else {
            listOf(
                Triple(R.string.dash_completed, data.completedCalls, R.color.quality_good),
                Triple(R.string.dash_failed, data.failedCalls, R.color.quality_failed)
            )
        }
        val total = segments.sumOf { it.second }
        binding.dashboardDonut.setSegments(segments.map { it.second to color(it.third) })
        binding.dashboardDonutTotal.text = total.toString()
        binding.dashboardLegend.removeAllViews()
        val inflater = LayoutInflater.from(context)
        val textColor = context.getProperTextColor()
        for ((labelRes, count, colorRes) in segments) {
            val row = ItemLegendBinding.inflate(inflater, binding.dashboardLegend, false)
            val percent = if (total > 0) Math.round(count * PERCENT / total.toFloat()) else 0
            row.legendLabel.setText(labelRes)
            row.legendValue.text = "$count ($percent%)"
            row.legendDot.backgroundTintList = ColorStateList.valueOf(color(colorRes))
            row.legendLabel.setTextColor(textColor)
            row.legendValue.setTextColor(textColor)
            binding.dashboardLegend.addView(row.root)
        }
    }

    private fun renderRows(data: DashboardData) {
        binding.dashboardAgents.removeAllViews()
        binding.dashboardAgentsEmpty.beVisibleIf(data.rows.isEmpty())
        val inflater = LayoutInflater.from(context)
        val textColor = context.getProperTextColor()
        for (item in data.rows) {
            val row = ItemDashboardAgentBinding.inflate(inflater, binding.dashboardAgents, false)
            row.agentAvatar.text = initials(item.name)
            row.agentName.text = item.name
            row.agentTeam.text = item.sub
            row.agentCalls.text = item.calls.toString()
            row.agentScore.text = item.score?.let { String.format(Locale.getDefault(), "%.0f%%", it) } ?: DASH
            val flags = item.flags
            row.agentFlags.text = flags?.toString() ?: DASH
            listOf(row.agentAvatar, row.agentName, row.agentTeam, row.agentCalls, row.agentScore)
                .forEach { it.setTextColor(textColor) }
            row.agentFlags.setTextColor(if (flags != null && flags > 0) color(R.color.quality_failed) else textColor)
            row.root.setOnClickListener { AgentSheets.showAgent(context, item, data.target) }
            binding.dashboardAgents.addView(row.root)
        }
    }

    private fun initials(name: String): String =
        name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
            .joinToString("") { it.first().uppercase() }

    private fun color(colorRes: Int) = ContextCompat.getColor(context, colorRes)

    private fun showError(error: Throwable) {
        binding.dashboardRefresh.isRefreshing = false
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
        private const val VOLUME_DAYS = 5
        private const val LAST7_BACK = 6L
        private const val LAST30_BACK = 29L
        private const val DATE_KEY_LENGTH = 10
        private const val AGENT_CALL_LIMIT = 1000
        private const val SESSION_EXPIRED = "SESSION_EXPIRED"
        private const val AGENT_LIMIT = 10
        private const val SECONDS_PER_MINUTE = 60
        private const val PERCENT = 100
        private const val DASH = "—"
    }
}
