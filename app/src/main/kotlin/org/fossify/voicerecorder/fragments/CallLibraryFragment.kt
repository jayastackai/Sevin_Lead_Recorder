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
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.activities.LoginActivity
import org.fossify.voicerecorder.databinding.FragmentCallLibraryBinding
import org.fossify.voicerecorder.databinding.ItemCallRowBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.CallAudioPlayer
import org.fossify.voicerecorder.helpers.CallRows
import org.fossify.voicerecorder.helpers.ConversaApi
import org.fossify.voicerecorder.helpers.ConversaException
import org.fossify.voicerecorder.helpers.ConversaUser
import org.fossify.voicerecorder.helpers.stringOrEmpty
import org.json.JSONObject

/** A choice of a filter list. A null [id] means "all". */
private data class FilterOption(val id: Long?, val label: String) {
    override fun toString() = label
}

/**
 * Call Library tab: the total and unassigned call counts, a search box, a status filter, an agent filter and a
 * paged list of calls. Each call has a play button that streams its audio.
 */
@Suppress("TooManyFunctions")
class CallLibraryFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment(context, attributeSet) {

    private lateinit var binding: FragmentCallLibraryBinding
    private val rows = HashMap<Long, ItemCallRowBinding>()
    private var sortKey: String? = null
    private var sortDescending = false
    private var kind = KIND_ALL
    private var isAgentView = false
    private var search = ""
    private var agentId: Long? = null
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
        binding.libraryPrev.setOnClickListener { if (page > 1) loadPage(page - 1) }
        binding.libraryNext.setOnClickListener { if (page < totalPages) loadPage(page + 1) }
        binding.librarySearchButton.setOnClickListener { applySearch() }
        binding.libraryColAgent.setOnClickListener { sortBy(SORT_AGENT) }
        binding.libraryColCustomer.setOnClickListener { sortBy(SORT_CUSTOMER) }
        binding.libraryColDuration.setOnClickListener { sortBy(SORT_DURATION) }
        showSortHeaders()
        binding.librarySearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                applySearch()
                true
            } else {
                false
            }
        }
        binding.libraryStatus.setOnClickListener { reload() }
        binding.libraryRefresh.setOnRefreshListener { reload() }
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

    override fun onPageShown() {
        if (isAttachedToWindow) {
            reload()
        }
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
        binding.libraryPage.setTextColor(textColor)
        binding.libraryPageRange.setTextColor(textColor)
        binding.libraryPrev.setColorFilter(primary)
        binding.libraryNext.setColorFilter(primary)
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
        isAgentView = user.isAgent
        if (!user.canSeeManagerDashboard && !isAgentView) {
            showStatus(R.string.dash_not_allowed)
            return
        }

        bindKinds()
        binding.libraryStatUnassigned.statLabel.setText(
            if (isAgentView) R.string.lib_completed else R.string.lib_unassigned
        )
        val overviewPath = if (isAgentView) "/calls/my-calls/overview" else "/calls/overview"
        ConversaApi.get(context, overviewPath, emptyMap()) { result ->
            result.onSuccess { showCounts(it) }.onFailure { showError(it) }
        }
        loadFilterOptions(user)
        loadPage(1)
    }

    /** Tapping a column sorts by it; tapping it again flips the order. */
    private fun sortBy(key: String) {
        if (sortKey == key) {
            sortDescending = !sortDescending
        } else {
            sortKey = key
            sortDescending = key == SORT_DURATION
        }
        showSortHeaders()
        reloadList()
    }

    private fun showSortHeaders() {
        val columns = listOf(
            Triple(binding.libraryColAgent, SORT_AGENT, R.string.lib_col_agent),
            Triple(binding.libraryColCustomer, SORT_CUSTOMER, R.string.lib_col_customer),
            Triple(binding.libraryColDuration, SORT_DURATION, R.string.lib_col_duration)
        )
        for ((view, key, label) in columns) {
            val arrow = when {
                key != sortKey -> " ↑↓"
                sortDescending -> " ↓"
                else -> " ↑"
            }
            view.text = context.getString(label) + arrow
        }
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
        binding.libraryPager.beGone()
        binding.libraryStatus.beGone()
        binding.libraryLoading.beGone()
        page = 0
        totalPages = 0
    }

    private fun showCounts(data: JSONObject) {
        binding.libraryStatTotal.statValue.text = data.optInt("total").toString()
        val secondKey = if (isAgentView) "completed" else "unassigned"
        binding.libraryStatUnassigned.statValue.text = data.optInt(secondKey).toString()
        binding.libraryStats.beVisible()
    }

    /** The status filter: all calls, unassigned calls, or calls by score or processing state. */
    private fun bindKinds() {
        val kinds = listOf(
            KIND_ALL to R.string.lib_chip_all, KIND_UNASSIGNED to R.string.lib_tab_unassigned,
            KIND_PASSED to R.string.lib_chip_passed, KIND_COACHING to R.string.lib_chip_coaching,
            KIND_PROCESSING to R.string.lib_status_processing, KIND_FAILED to R.string.lib_status_failed
        ).filter { !isAgentView || it.first != KIND_UNASSIGNED }
        val options = kinds.map { (id, label) -> FilterOption(id.toLong(), context.getString(label)) }
        bindSpinner(binding.libraryKind, options) {
            val picked = it.id?.toInt() ?: KIND_ALL
            if (picked != kind) {
                kind = picked
                binding.libraryAgent.beVisibleIf(kind != KIND_UNASSIGNED)
                reloadList()
            }
        }
    }

    /** Admins and heads get the agents from the library filters. Managers get their own agents. */
    private fun loadFilterOptions(user: ConversaUser) {
        binding.libraryAgent.beVisibleIf(!isAgentView)
        if (isAgentView) {
            return
        }

        val role = user.role.uppercase()
        if (role == "ADMIN" || role == "HEAD") {
            ConversaApi.get(context, "/calls/library-filters", emptyMap()) { result ->
                bindAgents(result.getOrNull()?.let { parseUsers(it) }.orEmpty())
            }
        } else {
            val query = mapOf("limit" to AGENT_LIMIT.toString(), "sortBy" to "name", "sortOrder" to "asc")
            ConversaApi.get(context, "/dashboard/manager/agents", query) { result ->
                val list = result.getOrNull()?.optJSONArray("agents")
                val options = (0 until (list?.length() ?: 0)).mapNotNull { index ->
                    val agent = list?.optJSONObject(index) ?: return@mapNotNull null
                    FilterOption(agent.optLong("agentId", agent.optLong("id")), agent.stringOrEmpty("name"))
                }
                bindAgents(options)
            }
        }
    }

    private fun parseUsers(data: JSONObject): List<FilterOption> {
        val list = data.optJSONArray("users")
        return (0 until (list?.length() ?: 0)).mapNotNull { index ->
            val user = list?.optJSONObject(index) ?: return@mapNotNull null
            if (user.stringOrEmpty("role").uppercase() != "AGENT") return@mapNotNull null
            FilterOption(user.optLong("id"), user.stringOrEmpty("name"))
        }
    }

    private fun bindAgents(agents: List<FilterOption>) {
        val agentChoices = listOf(FilterOption(null, context.getString(R.string.lib_all_agents))) + agents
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

        if (isAgentView) {
            return "/calls/my-calls" to agentQuery(query)
        }

        sortKey?.let {
            query["sortKey"] = it
            query["sortDirection"] = if (sortDescending) "desc" else "asc"
        }

        if (kind == KIND_UNASSIGNED) {
            return "/calls/unassigned" to query
        }

        // the same scope as the Total calls count: every status, assigned or not
        query["showAll"] = "true"
        query["status"] = "ALL"
        agentId?.let { query["agentId"] = it.toString() }
        when (kind) {
            KIND_PASSED -> query["score"] = "gte$PASSED_SCORE"
            KIND_COACHING -> query["score"] = "lt$COACHING_SCORE"
            KIND_PROCESSING -> query["status"] = "PROCESSING"
            KIND_FAILED -> query["status"] = "FAILED"
        }
        return "/calls" to query
    }

    /** The agent's own calls use sortBy / sortOrder, which cannot sort by agent. */
    private fun agentQuery(query: HashMap<String, String>): Map<String, String> {
        sortKey?.takeIf { it != SORT_AGENT }?.let {
            query["sortBy"] = it
            query["sortOrder"] = if (sortDescending) "desc" else "asc"
        }
        when (kind) {
            KIND_PASSED -> query["score"] = "gte$PASSED_SCORE"
            KIND_COACHING -> query["score"] = "lt$COACHING_SCORE"
            KIND_PROCESSING -> query["status"] = "PROCESSING"
            KIND_FAILED -> query["status"] = "FAILED"
        }
        return query
    }

    private fun loadPage(next: Int) {
        val request = ++listRequest
        // each page replaces the one shown before
        player.stop()
        binding.libraryCalls.removeAllViews()
        rows.clear()
        binding.libraryStatus.beGone()
        binding.libraryPrev.isEnabled = false
        binding.libraryNext.isEnabled = false
        binding.libraryLoading.beVisible()
        val (path, query) = queryFor(next)
        ConversaApi.get(context, path, query) { result ->
            if (request != listRequest) {
                return@get
            }

            binding.libraryLoading.beGone()
            binding.libraryRefresh.isRefreshing = false
            result.onSuccess { showCalls(next, it) }.onFailure { showError(it) }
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
            calls?.optJSONObject(index)?.let { addRow(inflater, it) }
        }

        binding.libraryTable.beVisibleIf(rows.isNotEmpty())
        if (rows.isEmpty()) {
            showStatus(if (kind == KIND_UNASSIGNED) R.string.lib_no_unassigned else R.string.lib_no_calls)
        } else {
            binding.libraryStatus.beGone()
        }

        showPager(total)
    }

    /** "8–14 of 30 calls" and "2 / 5", with the arrows dimmed on the first and last page. */
    private fun showPager(total: Int) {
        binding.libraryPager.beVisibleIf(rows.isNotEmpty())
        val first = (page - 1) * PAGE_SIZE + 1
        val last = (first + rows.size - 1).coerceAtLeast(first)
        binding.libraryPageRange.text = context.getString(R.string.lib_page_range, first, last, total)
        binding.libraryPage.text = context.getString(R.string.lib_page, page, totalPages.coerceAtLeast(1))
        val hasPrev = page > 1
        val hasNext = page < totalPages
        binding.libraryPrev.isEnabled = hasPrev
        binding.libraryNext.isEnabled = hasNext
        binding.libraryPrev.alpha = if (hasPrev) 1f else DISABLED_ALPHA
        binding.libraryNext.alpha = if (hasNext) 1f else DISABLED_ALPHA
    }

    private fun addRow(inflater: LayoutInflater, call: JSONObject) {
        val id = call.optLong("id")
        val row = ItemCallRowBinding.inflate(inflater, binding.libraryCalls, false)
        CallRows.bindTableRow(context, row, call)
        row.rowPlay.setOnClickListener { player.toggle(id) }
        row.root.setOnClickListener { player.toggle(id) }
        rows[id] = row
        binding.libraryCalls.addView(row.root)
    }

    private fun showPlayStates() {
        if (!::binding.isInitialized) {
            return
        }

        for ((id, row) in rows) {
            CallRows.showTablePlayState(context, row, id, player)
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
        private const val KIND_ALL = 0
        private const val KIND_UNASSIGNED = 1
        private const val KIND_PASSED = 2
        private const val KIND_COACHING = 3
        private const val KIND_PROCESSING = 4
        private const val KIND_FAILED = 5
        private const val PAGE_SIZE = 7
        private const val SORT_AGENT = "agent"
        private const val SORT_CUSTOMER = "customer"
        private const val SORT_DURATION = "duration"
        private const val DISABLED_ALPHA = 0.3f
        private const val AGENT_LIMIT = 100
        private const val PASSED_SCORE = 80
        private const val COACHING_SCORE = 50
        private const val SESSION_EXPIRED = "SESSION_EXPIRED"
    }
}
