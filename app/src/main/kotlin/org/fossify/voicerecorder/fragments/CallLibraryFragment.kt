package org.fossify.voicerecorder.fragments

import android.app.Activity
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import androidx.annotation.StringRes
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
import org.fossify.voicerecorder.helpers.CallAudioPlayer
import org.fossify.voicerecorder.helpers.CallRows
import org.fossify.voicerecorder.helpers.ConversaApi
import org.fossify.voicerecorder.helpers.ConversaException
import org.fossify.voicerecorder.helpers.ConversaUser
import org.json.JSONObject

/**
 * Call Library tab: the total and unassigned call counts and a paged list of the organisation's calls. Each call
 * has a play button that streams its audio.
 */
@Suppress("TooManyFunctions")
class CallLibraryFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment(context, attributeSet) {

    private lateinit var binding: FragmentCallLibraryBinding
    private val rows = HashMap<Long, ItemCallBinding>()
    private var source = SOURCE_ALL
    private var page = 0
    private var totalPages = 0
    private var isLoading = false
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
        binding.libraryFilter.check(R.id.library_filter_all)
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
        player.stop()
    }

    private fun setupColors() {
        val textColor = context.getProperTextColor()
        val primary = context.getProperPrimaryColor()
        binding.libraryTitle.setTextColor(textColor)
        binding.libraryStatus.setTextColor(textColor)
        binding.libraryMore.setTextColor(textColor)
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
        player.stop()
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
        val query = buildMap {
            put("page", next.toString())
            put("limit", PAGE_SIZE.toString())
            if (source == SOURCE_ALL) {
                // the same scope as the Total calls count: every status, assigned or not
                put("showAll", "true")
                put("status", "ALL")
            }
        }
        val path = if (source == SOURCE_ALL) "/calls" else "/calls/unassigned"
        ConversaApi.get(context, path, query) { result ->
            isLoading = false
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
        private const val SOURCE_UNASSIGNED = 0
        private const val SOURCE_ALL = 1
        private const val PAGE_SIZE = 20
        private const val SESSION_EXPIRED = "SESSION_EXPIRED"
    }
}
