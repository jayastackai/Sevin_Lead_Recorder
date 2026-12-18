package org.fossify.voicerecorder.fragments

import android.app.Activity
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.activities.LoginActivity
import org.fossify.voicerecorder.databinding.FragmentAgentsBinding
import org.fossify.voicerecorder.databinding.ItemAgentBinding
import org.fossify.voicerecorder.databinding.ItemCallBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.CallAudioPlayer
import org.fossify.voicerecorder.helpers.CallRows
import org.fossify.voicerecorder.helpers.ConversaApi
import org.fossify.voicerecorder.helpers.ConversaException
import org.fossify.voicerecorder.helpers.ConversaUser
import org.fossify.voicerecorder.helpers.stringOrEmpty
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** One agent of the list. */
private data class AgentItem(val id: Long, val name: String, val team: String, val calls: Int, val score: Double?)

/**
 * Agents tab, for admins and managers: the agents with their call counts and scores. Tapping an agent shows that
 * agent's calls, with a play button on each.
 */
@Suppress("TooManyFunctions")
class AgentsFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment(context, attributeSet) {

    private lateinit var binding: FragmentAgentsBinding
    private var agents: List<AgentItem> = emptyList()
    private var selected: AgentItem? = null
    private val rows = HashMap<Long, ItemCallBinding>()
    private var page = 0
    private var totalPages = 0
    private var isLoadingCalls = false
    private var listRequest = 0
    private val player = CallAudioPlayer(context, ::showPlayStates, ::showPlayError)

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentAgentsBinding.bind(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        binding.agentsSearch.doAfterTextChanged { showAgents() }
        binding.agentsBack.setOnClickListener { closeAgent() }
        binding.agentsPrev.setOnClickListener { selected?.takeIf { page > 1 }?.let { loadCalls(it, page - 1) } }
        binding.agentsNext.setOnClickListener {
            selected?.takeIf { page < totalPages }?.let { loadCalls(it, page + 1) }
        }
        binding.agentsStatus.setOnClickListener { loadAgents() }
        setupColors()
        loadAgents()
    }

    override fun onDetachedFromWindow() {
        player.stop()
        super.onDetachedFromWindow()
    }

    override fun onResume() {
        setupColors()
    }

    override fun onPause() {
        player.pause()
    }

    override fun onDestroy() {
        listRequest++
        player.stop()
    }

    /** Back from an agent's calls to the agent list. Returns true when it handled the back press. */
    override fun onBackPressed(): Boolean {
        if (selected == null) {
            return false
        }

        closeAgent()
        return true
    }

    private fun setupColors() {
        val textColor = context.getProperTextColor()
        listOf(
            binding.agentsTitle, binding.agentsSearch, binding.agentsStatus, binding.agentsDetailName,
            binding.agentsDetailInfo, binding.agentsCallsStatus, binding.agentsPage, binding.agentsPageRange
        ).forEach { it.setTextColor(textColor) }
        binding.agentsSearch.setHintTextColor(ContextCompat.getColor(context, R.color.card_stroke))
        binding.agentsSearch.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(textColor)
        val primary = context.getProperPrimaryColor()
        binding.agentsLoading.setIndicatorColor(primary)
        binding.agentsCallsLoading.setIndicatorColor(primary)
    }

    private fun loadAgents() {
        val user = ConversaUser.fromJson(context.config.conversaUser)
        if (user == null) {
            goToLogin()
            return
        }

        val request = ++listRequest
        binding.agentsStatus.beGone()
        binding.agentsLoading.beVisible()
        if (user.isOrganizationWide) {
            loadOrganizationAgents(request, user)
        } else {
            ConversaApi.get(
                context, "/dashboard/manager/agents",
                mapOf("limit" to AGENT_LIMIT.toString(), "sortBy" to "calls", "sortOrder" to "desc")
            ) { result ->
                if (request == listRequest) {
                    result.onSuccess { setAgents(parseManagerAgents(it.optJSONArray("agents"))) }
                        .onFailure { showError(it) }
                }
            }
        }
    }

    /** Admins get their agents from the admin overview, which needs the organisation's call type. */
    private fun loadOrganizationAgents(request: Int, user: ConversaUser) {
        if (user.verticals.isEmpty()) {
            ConversaApi.refreshProfile(context, user) { result ->
                if (request != listRequest) {
                    return@refreshProfile
                }

                val refreshed = result.getOrNull()
                if (refreshed != null && refreshed.verticals.isNotEmpty()) {
                    loadOrganizationAgents(request, refreshed)
                } else if (result.isFailure) {
                    result.onFailure { showError(it) }
                } else {
                    showStatus(R.string.dash_no_vertical)
                }
            }
            return
        }

        val query = mapOf("filter" to "lifetime", "vertical" to user.verticals.first())
        ConversaApi.get(context, "/dashboard/admin/overview", query) { result ->
            if (request == listRequest) {
                result.onSuccess { setAgents(parseTeamAgents(it.optJSONArray("teams"))) }.onFailure { showError(it) }
            }
        }
    }

    private fun parseTeamAgents(teams: JSONArray?): List<AgentItem> {
        val items = ArrayList<AgentItem>()
        for (teamIndex in 0 until (teams?.length() ?: 0)) {
            val team = teams?.optJSONObject(teamIndex) ?: continue
            val teamName = team.stringOrEmpty("team")
            val list = team.optJSONArray("agents")
            for (index in 0 until (list?.length() ?: 0)) {
                val agent = list?.optJSONObject(index) ?: continue
                items.add(
                    AgentItem(
                        agent.optLong("id"), agent.stringOrEmpty("name"), teamName,
                        agent.optInt("totalCalls"), agent.optDouble("avgScore", 0.0).takeIf { it > 0 }
                    )
                )
            }
        }
        return items.sortedByDescending { it.calls }
    }

    private fun parseManagerAgents(list: JSONArray?): List<AgentItem> =
        (0 until (list?.length() ?: 0)).mapNotNull { index ->
            val agent = list?.optJSONObject(index) ?: return@mapNotNull null
            val id = agent.optLong("agentId", agent.optLong("id"))
            AgentItem(
                id, agent.stringOrEmpty("name"), agent.stringOrEmpty("team"),
                agent.optInt("completedCalls", agent.optInt("totalCalls")),
                agent.optDouble("avgScore", 0.0).takeIf { it > 0 }
            )
        }

    private fun setAgents(items: List<AgentItem>) {
        binding.agentsLoading.beGone()
        agents = items
        showAgents()
    }

    private fun showAgents() {
        binding.agentsList.removeAllViews()
        val search = binding.agentsSearch.text.toString().trim()
        val shown = agents.filter { it.name.contains(search, ignoreCase = true) }
        if (shown.isEmpty()) {
            showStatus(R.string.agents_none)
            return
        }

        binding.agentsStatus.beGone()
        val inflater = LayoutInflater.from(context)
        val textColor = context.getProperTextColor()
        for (agent in shown) {
            val row = ItemAgentBinding.inflate(inflater, binding.agentsList, false)
            row.agentInitials.text = initials(agent.name)
            row.agentRowName.text = agent.name
            row.agentRowInfo.text = context.getString(R.string.agents_info, agent.team.ifEmpty { "-" }, agent.calls)
            row.agentRowScore.text = agent.score?.let { String.format(Locale.getDefault(), "%.0f%%", it) }.orEmpty()
            row.agentRowName.setTextColor(textColor)
            row.agentRowInfo.setTextColor(textColor)
            row.agentRowScore.setTextColor(textColor)
            row.agentHolder.setOnClickListener { openAgent(agent) }
            binding.agentsList.addView(row.root)
        }
    }

    private fun initials(name: String): String {
        val parts = name.trim().split(" ").filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> "?"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> (parts.first().take(1) + parts.last().take(1)).uppercase()
        }
    }

    private fun openAgent(agent: AgentItem) {
        selected = agent
        binding.agentsListGroup.beGone()
        binding.agentsDetailGroup.beVisible()
        binding.agentsDetailName.text = agent.name
        binding.agentsDetailInfo.text = context.getString(R.string.agents_info, agent.team.ifEmpty { "-" }, agent.calls)
        resetCalls()
        loadCalls(agent, 1)
    }

    private fun closeAgent() {
        selected = null
        resetCalls()
        binding.agentsDetailGroup.beGone()
        binding.agentsListGroup.beVisible()
    }

    private fun resetCalls() {
        player.stop()
        binding.agentsCalls.removeAllViews()
        rows.clear()
        binding.agentsPager.beGone()
        binding.agentsCallsStatus.beGone()
        page = 0
        totalPages = 0
        isLoadingCalls = false
    }

    private fun loadCalls(agent: AgentItem, next: Int) {
        if (isLoadingCalls) {
            return
        }

        isLoadingCalls = true
        // each page replaces the one shown before
        player.stop()
        binding.agentsCalls.removeAllViews()
        rows.clear()
        binding.agentsCallsStatus.beGone()
        binding.agentsCallsLoading.beVisible()
        val query = mapOf("agentId" to agent.id.toString(), "page" to next.toString(), "limit" to PAGE_SIZE.toString())
        ConversaApi.get(context, "/calls", query) { result ->
            if (selected?.id != agent.id) {
                return@get
            }

            isLoadingCalls = false
            binding.agentsCallsLoading.beGone()
            result.onSuccess { showCalls(next, it) }.onFailure { showCallsError(it) }
        }
    }

    private fun showCalls(loadedPage: Int, data: JSONObject) {
        page = loadedPage
        val pagination = data.optJSONObject("pagination")
        totalPages = pagination?.optInt("totalPages") ?: 0
        val total = pagination?.optInt("total") ?: 0
        val calls = data.optJSONArray("calls")
        val inflater = LayoutInflater.from(context)
        for (index in 0 until (calls?.length() ?: 0)) {
            val call = calls?.optJSONObject(index) ?: continue
            val id = call.optLong("id")
            val row = ItemCallBinding.inflate(inflater, binding.agentsCalls, false)
            CallRows.bind(context, row, call)
            row.callPlay.setOnClickListener { player.toggle(id) }
            rows[id] = row
            binding.agentsCalls.addView(row.root)
        }

        if (rows.isEmpty()) {
            binding.agentsCallsStatus.setText(R.string.agents_no_calls)
            binding.agentsCallsStatus.beVisible()
        } else {
            binding.agentsCallsStatus.beGone()
        }

        showPager(total)
    }

    /** "8–14 of 30 calls" and "2 / 5", with the arrows dimmed on the first and last page. */
    private fun showPager(total: Int) {
        binding.agentsPager.beVisibleIf(rows.isNotEmpty())
        val first = (page - 1) * PAGE_SIZE + 1
        val last = (first + rows.size - 1).coerceAtLeast(first)
        binding.agentsPageRange.text = context.getString(R.string.lib_page_range, first, last, total)
        binding.agentsPage.text = context.getString(R.string.lib_page, page, totalPages.coerceAtLeast(1))
        val primary = context.getProperPrimaryColor()
        val arrows = listOf(binding.agentsPrev to (page > 1), binding.agentsNext to (page < totalPages))
        arrows.forEach { (arrow, enabled) ->
            arrow.setColorFilter(primary)
            arrow.isEnabled = enabled
            arrow.alpha = if (enabled) 1f else DISABLED_ALPHA
        }
    }

    private fun showPlayStates() {
        if (!::binding.isInitialized) {
            return
        }

        for ((id, row) in rows) {
            CallRows.showPlayState(context, row, id, player)
        }
    }

    private fun showPlayError(message: String) {
        binding.agentsCallsStatus.text = message
        binding.agentsCallsStatus.beVisible()
    }

    private fun showCallsError(error: Throwable) {
        if (error is ConversaException && error.code == SESSION_EXPIRED) {
            goToLogin()
            return
        }

        binding.agentsCallsStatus.text = (error as? ConversaException)?.message
            ?: context.getString(R.string.conversa_error_generic)
        binding.agentsCallsStatus.beVisible()
    }

    private fun showError(error: Throwable) {
        binding.agentsLoading.beGone()
        if (error is ConversaException && error.code == SESSION_EXPIRED) {
            goToLogin()
            return
        }

        binding.agentsStatus.text = (error as? ConversaException)?.message
            ?: context.getString(R.string.conversa_error_generic)
        binding.agentsStatus.beVisible()
    }

    private fun showStatus(@StringRes messageRes: Int) {
        binding.agentsLoading.beGone()
        binding.agentsStatus.setText(messageRes)
        binding.agentsStatus.beVisible()
    }

    private fun goToLogin() {
        player.stop()
        (context as? Activity)?.let { LoginActivity.start(it) }
    }

    private companion object {
        const val AGENT_LIMIT = 100
        const val PAGE_SIZE = 7
        const val DISABLED_ALPHA = 0.3f
        const val SESSION_EXPIRED = "SESSION_EXPIRED"
    }
}
