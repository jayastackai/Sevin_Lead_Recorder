package org.fossify.voicerecorder.fragments

import android.app.Activity
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import androidx.annotation.StringRes
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.setDebouncedClickListener
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.activities.LoginActivity
import org.fossify.voicerecorder.databinding.FragmentCallLibraryBinding
import org.fossify.voicerecorder.databinding.ItemCallBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.CallAudioPlayer
import org.fossify.voicerecorder.helpers.CallRows
import org.fossify.voicerecorder.helpers.ConversaApi
import org.fossify.voicerecorder.helpers.ConversaException
import org.fossify.voicerecorder.helpers.ConversaUser
import org.fossify.voicerecorder.helpers.stringOrEmpty
import org.json.JSONObject

/** A choice of a filter list. A null [id] means "all". [teamId] links an agent to a team. */
private data class FilterOption(val id: Long?, val label: String, val teamId: Long? = null) {
    override fun toString() = label
}

/**
 * Call Library tab: the total and unassigned call counts, a search box, team and agent filters, status chips and a
 * paged list of calls. Each call has a play button that streams its audio.
 */
@Suppress("TooManyFunctions")
class CallLibraryFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment(context, attributeSet) {

    private lateinit var binding: FragmentCallLibraryBinding
    private val rows = HashMap<Long, ItemCallBinding>()
    private var chip = R.id.library_chip_all
    private var search = ""
    private var teamId: Long? = null
    private var agentId: Long? = null
    private var teams: List<FilterOption> = emptyList()
    private var agents: List<FilterOption> = emptyList()
    private var page = 0
    private var totalPages = 0
    private var listRequest = 0
    private val player = CallAudioPlayer(context, ::showPlayStates, ::showPlayError)

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentCallLibraryBinding.bind(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        binding.libraryStatTotal.statLabel.setText(R.string.lib_total)
        binding.libraryStatUnassigned.statLabel.setText(R.string.lib_unassigned)
        binding.libraryMore.setDebouncedClickListener { loadPage(page + 1) }
        binding.libraryFilter.check(R.id.library_chip_all)
        binding.libraryFilter.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked && checkedId != chip) {
                chip = checkedId
                reloadList()
            }
        }
        binding.librarySearchButton.setOnClickListener { applySearch() }
        binding.librarySearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                applySearch()
                true
            } else {
                false
            }
        }
        binding.libraryStatus.setOnClickListener { reload() }
        setupColors()
        reload()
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

    private fun setupColors() {
        val textColor = context.getProperTextColor()
        val primary = context.getProperPrimaryColor()
        binding.libraryTitle.setTextColor(textColor)
        binding.libraryStatus.setTextColor(textColor)
        binding.libraryMore.setTextColor(textColor)
        binding.librarySearch.setTextColor(textColor)
        binding.librarySearchButton.setColorFilter(primary)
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

        ConversaApi.get(context, "/calls/overview", emptyMap()) { result ->
            result.onSuccess { showCounts(it) }.onFailure { showError(it) }
        }
        loadFilterOptions(user)
        loadPage(1)
    }

    private fun applySearch() {
        search = binding.librarySearch.text.toString().trim()
        binding.librarySearch.clearFocus()
        (context as? Activity)?.hideKeyboard()
        reloadList()
    }

    private fun reloadList() {
        resetList()
        loadPage(1)
    }

    private fun resetList() {
        listRequest++
        player.stop()
        binding.libraryCalls.removeAllViews()
        rows.clear()
        binding.libraryMore.beGone()
        binding.libraryStatus.beGone()
        binding.libraryLoading.beGone()
        page = 0
        totalPages = 0
    }

    private fun showCounts(data: JSONObject) {
        binding.libraryStatTotal.statValue.text = data.optInt("total").toString()
        binding.libraryStatUnassigned.statValue.text = data.optInt("unassigned").toString()
        binding.libraryStats.beVisible()
    }

    /** Admins and heads get teams and agents from the library filters. Managers get their own agents. */
    private fun loadFilterOptions(user: ConversaUser) {
        val role = user.role.uppercase()
        if (role == "ADMIN" || role == "HEAD") {
            ConversaApi.get(context, "/calls/library-filters", emptyMap()) { result ->
                result.onSuccess { setFilterOptions(parseTeams(it), parseUsers(it)) }
                    .onFailure { setFilterOptions(emptyList(), emptyList()) }
            }
        } else {
            val query = mapOf("limit" to AGENT_LIMIT.toString(), "sortBy" to "name", "sortOrder" to "asc")
            ConversaApi.get(context, "/dashboard/manager/agents", query) { result ->
                val list = result.getOrNull()?.optJSONArray("agents")
                val options = (0 until (list?.length() ?: 0)).mapNotNull { index ->
                    val agent = list?.optJSONObject(index) ?: return@mapNotNull null
                    FilterOption(agent.optLong("agentId", agent.optLong("id")), agent.stringOrEmpty("name"))
                }
                setFilterOptions(emptyList(), options)
            }
        }
    }

    private fun parseTeams(data: JSONObject): List<FilterOption> {
        val list = data.optJSONArray("teams")
        return (0 until (list?.length() ?: 0)).mapNotNull { index ->
            val team = list?.optJSONObject(index) ?: return@mapNotNull null
            FilterOption(team.optLong("id"), team.stringOrEmpty("name"))
        }
    }

    private fun parseUsers(data: JSONObject): List<FilterOption> {
        val list = data.optJSONArray("users")
        return (0 until (list?.length() ?: 0)).mapNotNull { index ->
            val user = list?.optJSONObject(index) ?: return@mapNotNull null
            if (user.stringOrEmpty("role").uppercase() != "AGENT") return@mapNotNull null
            val team = if (user.isNull("teamId")) null else user.optLong("teamId")
            FilterOption(user.optLong("id"), user.stringOrEmpty("name"), team)
        }
    }

    private fun setFilterOptions(teamOptions: List<FilterOption>, agentOptions: List<FilterOption>) {
        teams = teamOptions
        agents = agentOptions
        binding.libraryTeam.beVisibleIf(teams.isNotEmpty())
        val teamChoices = listOf(FilterOption(null, context.getString(R.string.lib_all_teams))) + teams
        bindSpinner(binding.libraryTeam, teamChoices) {
            if (it.id != teamId) {
                teamId = it.id
                agentId = null
                bindAgents()
                reloadList()
            }
        }
        bindAgents()
    }

    /** The agent list only offers agents of the chosen team. */
    private fun bindAgents() {
        val shown = agents.filter { teamId == null || it.teamId == teamId }
        val agentChoices = listOf(FilterOption(null, context.getString(R.string.lib_all_agents))) + shown
        bindSpinner(binding.libraryAgent, agentChoices) {
            if (it.id != agentId) {
                agentId = it.id
                reloadList()
            }
        }
    }

    private fun bindSpinner(spinner: Spinner, options: List<FilterOption>, onPick: (FilterOption) -> Unit) {
        val adapter = ArrayAdapter(context, R.layout.item_filter_spinner, options)
        adapter.setDropDownViewResource(R.layout.item_filter_spinner)
        spinner.onItemSelectedListener = null
        spinner.adapter = adapter
        spinner.setSelection(0, false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                options.getOrNull(position)?.let(onPick)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun queryFor(next: Int): Pair<String, Map<String, String>> {
        val query = HashMap<String, String>()
        query["page"] = next.toString()
        query["limit"] = PAGE_SIZE.toString()
        if (search.isNotEmpty()) {
            query["search"] = search
        }

        if (chip == R.id.library_chip_unassigned) {
            return "/calls/unassigned" to query
        }

        // the same scope as the Total calls count: every status, assigned or not
        query["showAll"] = "true"
        query["status"] = "ALL"
        teamId?.let { query["teamId"] = it.toString() }
        agentId?.let { query["agentId"] = it.toString() }
        when (chip) {
            R.id.library_chip_passed -> query["score"] = "gte$PASSED_SCORE"
            R.id.library_chip_coaching -> query["score"] = "lt$COACHING_SCORE"
            R.id.library_chip_processing -> query["status"] = "PROCESSING"
            R.id.library_chip_failed -> query["status"] = "FAILED"
        }
        return "/calls" to query
    }

    private fun loadPage(next: Int) {
        val request = ++listRequest
        binding.libraryLoading.beVisible()
        binding.libraryMore.beGone()
        val (path, query) = queryFor(next)
        ConversaApi.get(context, path, query) { result ->
            if (request != listRequest) {
                return@get
            }

            binding.libraryLoading.beGone()
            result.onSuccess { showCalls(next, it) }.onFailure { showError(it) }
        }
    }

    private fun showCalls(loadedPage: Int, data: JSONObject) {
        page = loadedPage
        totalPages = data.optJSONObject("pagination")?.optInt("totalPages") ?: 0
        val calls = data.optJSONArray("calls")
        val inflater = LayoutInflater.from(context)
        for (index in 0 until (calls?.length() ?: 0)) {
            calls?.optJSONObject(index)?.let { addRow(inflater, it) }
        }

        binding.libraryCalls.beVisibleIf(rows.isNotEmpty())
        if (rows.isEmpty()) {
            showStatus(if (chip == R.id.library_chip_unassigned) R.string.lib_no_unassigned else R.string.lib_no_calls)
        } else {
            binding.libraryStatus.beGone()
        }

        binding.libraryMore.visibility = if (page < totalPages) View.VISIBLE else View.GONE
    }

    private fun addRow(inflater: LayoutInflater, call: JSONObject) {
        val id = call.optLong("id")
        val row = ItemCallBinding.inflate(inflater, binding.libraryCalls, false)
        CallRows.bind(context, row, call)
        row.callPlay.setOnClickListener { player.toggle(id) }
        rows[id] = row
        binding.libraryCalls.addView(row.root)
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
        binding.libraryStatus.text = message
        binding.libraryStatus.beVisible()
    }

    private fun showError(error: Throwable) {
        binding.libraryLoading.beGone()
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
        player.stop()
        (context as? Activity)?.let { LoginActivity.start(it) }
    }

    companion object {
        private const val PAGE_SIZE = 20
        private const val AGENT_LIMIT = 100
        private const val PASSED_SCORE = 80
        private const val COACHING_SCORE = 50
        private const val SESSION_EXPIRED = "SESSION_EXPIRED"
    }
}
