package org.fossify.voicerecorder.adapters

import android.util.SparseArray
import android.view.View
import android.view.ViewGroup
import androidx.viewpager.widget.PagerAdapter
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.activities.SimpleActivity
import org.fossify.voicerecorder.fragments.FolderFragment
import org.fossify.voicerecorder.fragments.MyViewPagerFragment

/** The tabs of the main screen. [pages] holds the page keys in display order, which depend on the user's role. */
@Suppress("TooManyFunctions")
class ViewPagerAdapter(
    private val activity: SimpleActivity,
    val pages: List<Int>
) : PagerAdapter() {
    companion object {
        const val DASHBOARD_PAGE = 0
        const val LIBRARY_PAGE = 1
        const val AGENTS_PAGE = 2
        const val FOLDER_PAGE = 3
        const val CRM_PAGE = 4

        /**
         * Admins and managers also get the Agents tab; agents get the Folder tab next to the Call Library.
         * CRM connect opens from the three-dot menu instead.
         */
        fun pagesFor(role: String): List<Int> {
            val withAgents = role.uppercase() in setOf("ADMIN", "MANAGER")
            val withFolder = role.uppercase() == "AGENT"
            return listOfNotNull(
                DASHBOARD_PAGE,
                LIBRARY_PAGE,
                FOLDER_PAGE.takeIf { withFolder },
                AGENTS_PAGE.takeIf { withAgents }
            )
        }
    }

    private val fragments = SparseArray<MyViewPagerFragment>()

    /** The position of a page key, or -1 when this user does not have that page. */
    fun positionOf(page: Int) = pages.indexOf(page)

    override fun instantiateItem(container: ViewGroup, position: Int): Any {
        val layout = when (pages.getOrNull(position)) {
            DASHBOARD_PAGE -> R.layout.fragment_dashboard
            LIBRARY_PAGE -> R.layout.fragment_call_library
            AGENTS_PAGE -> R.layout.fragment_agents
            FOLDER_PAGE -> R.layout.fragment_folder
            CRM_PAGE -> R.layout.fragment_crm_connect
            else -> throw IllegalArgumentException("Invalid position. Count = $count, requested position = $position")
        }

        val view = activity.layoutInflater.inflate(layout, container, false)
        container.addView(view)

        fragments.put(position, view as MyViewPagerFragment)
        return view
    }

    override fun destroyItem(container: ViewGroup, position: Int, item: Any) {
        container.removeView(item as View)
    }

    override fun getCount() = pages.size

    override fun isViewFromObject(view: View, item: Any) = view == item

    fun onResume() {
        for (i in 0 until fragments.size()) {
            fragments.valueAt(i).onResume()
        }
    }

    fun onPageSelected(position: Int) {
        fragments[position]?.onPageShown()
    }

    fun onPause() {
        for (i in 0 until fragments.size()) {
            fragments.valueAt(i).onPause()
        }
    }

    fun onDestroy() {
        for (i in 0 until fragments.size()) {
            fragments.valueAt(i).onDestroy()
        }
    }

    /** Lets the page at [position] use the back press first. */
    fun onBackPressed(position: Int) = fragments[position]?.onBackPressed() == true

    fun searchTextChanged(text: String) {
        (fragments[positionOf(FOLDER_PAGE)] as? FolderFragment)?.onSearchTextChanged(text)
    }
}
