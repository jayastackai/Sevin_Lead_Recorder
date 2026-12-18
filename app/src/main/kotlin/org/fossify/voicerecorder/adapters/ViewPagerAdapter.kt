package org.fossify.voicerecorder.adapters

import android.util.SparseArray
import android.view.View
import android.view.ViewGroup
import androidx.viewpager.widget.PagerAdapter
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.activities.SimpleActivity
import org.fossify.voicerecorder.fragments.MyViewPagerFragment
import org.fossify.voicerecorder.fragments.FolderFragment

class ViewPagerAdapter(
    private val activity: SimpleActivity
) : PagerAdapter() {
    companion object {
        const val DASHBOARD_PAGE = 0
        const val LIBRARY_PAGE = 1
        const val FOLDER_PAGE = 2
        const val CRM_PAGE = 3
        const val PAGE_COUNT = 4
    }

    private val fragments = SparseArray<MyViewPagerFragment>()

    override fun instantiateItem(container: ViewGroup, position: Int): Any {
        val layout = when (position) {
            DASHBOARD_PAGE -> R.layout.fragment_dashboard
            LIBRARY_PAGE -> R.layout.fragment_call_library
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

    override fun getCount() = PAGE_COUNT

    override fun isViewFromObject(view: View, item: Any) = view == item

    fun onResume() {
        for (i in 0 until fragments.size()) {
            fragments[i].onResume()
        }
    }

    fun onPause() {
        for (i in 0 until fragments.size()) {
            fragments[i].onPause()
        }
    }

    fun onDestroy() {
        for (i in 0 until fragments.size()) {
            fragments[i].onDestroy()
        }
    }

    fun searchTextChanged(text: String) {
        (fragments[FOLDER_PAGE] as? FolderFragment)?.onSearchTextChanged(text)
    }
}
