package org.fossify.voicerecorder.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import me.grantland.widget.AutofitHelper
import org.fossify.commons.extensions.appLaunched
import org.fossify.commons.extensions.checkAppSideloading
import org.fossify.commons.extensions.getBottomNavigationBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.launchMoreAppsFromUsIntent
import org.fossify.commons.extensions.onPageChangeListener
import org.fossify.commons.extensions.onTabSelectionChanged
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateBottomTabItemColors
import org.fossify.commons.helpers.LICENSE_ANDROID_LAME
import org.fossify.commons.helpers.LICENSE_AUDIO_RECORD_VIEW
import org.fossify.commons.helpers.LICENSE_AUTOFITTEXTVIEW
import org.fossify.commons.helpers.LICENSE_EVENT_BUS
import org.fossify.commons.helpers.PERMISSION_RECORD_AUDIO
import org.fossify.commons.helpers.PERMISSION_WRITE_STORAGE
import org.fossify.commons.helpers.isRPlus
import org.fossify.commons.models.FAQItem
import org.fossify.voicerecorder.BuildConfig
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.adapters.ViewPagerAdapter
import org.fossify.voicerecorder.adapters.ViewPagerAdapter.Companion.FOLDER_PAGE
import org.fossify.voicerecorder.helpers.ConversaApi
import org.fossify.voicerecorder.helpers.ConversaUser
import org.fossify.voicerecorder.databinding.ActivityMainBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.extensions.deleteExpiredTrashedRecordings
import org.fossify.voicerecorder.extensions.ensureStoragePermission
import org.fossify.voicerecorder.helpers.AutoSendHelper
import org.fossify.voicerecorder.helpers.EXTRA_QR_TEXT
import org.fossify.voicerecorder.helpers.LeadsHelper
import org.fossify.voicerecorder.helpers.STOP_AMPLITUDE_UPDATE
import org.fossify.voicerecorder.models.Events
import org.fossify.voicerecorder.services.RecorderService
import org.greenrobot.eventbus.EventBus

class MainActivity : SimpleActivity() {


    override var isSearchBarEnabled = true

    private lateinit var binding: ActivityMainBinding

    private val crmScanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        result ->
        val text = result.data?.getStringExtra(EXTRA_QR_TEXT)
        if (result.resultCode == Activity.RESULT_OK && !text.isNullOrEmpty()) {
            EventBus.getDefault().post(Events.CrmQrScanned(text))
        }
    }

    fun launchCrmScan() {
        crmScanLauncher.launch(Intent(this, ScanQrActivity::class.java))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!config.isLoggedIn) {
            LoginActivity.start(this)
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        appLaunched(BuildConfig.APPLICATION_ID)
        setupOptionsMenu()
        ConversaApi.ensureUniqueId(this)
        refreshMenuItems()
        binding.mainMore.setOnClickListener { showMoreMenu(it) }
        // the top bar sits under the status bar, so it takes the status bar's height as extra top padding
        val topBarPadding = binding.mainTopBar.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainTopBar) { view, insets ->
            view.updatePadding(top = topBarPadding + insets.getInsets(WindowInsetsCompat.Type.systemBars()).top)
            insets
        }

        setupEdgeToEdge(padBottomImeAndSystem = listOf(binding.mainTabsHolder))

        if (checkAppSideloading()) {
            return
        }

        if (savedInstanceState == null) {
            LeadsHelper.failInterruptedSends(this, getString(R.string.send_interrupted))
            deleteExpiredTrashedRecordings()
        }

        handlePermission(PERMISSION_RECORD_AUDIO) {
            if (it) {
                tryInitVoiceRecorder()
            } else {
                toast(org.fossify.commons.R.string.no_audio_permissions)
                finish()
            }
        }

        if (config.recordAfterLaunch && !RecorderService.isRunning) {
            Intent(this@MainActivity, RecorderService::class.java).apply {
                try {
                    startService(this)
                } catch (ignored: Exception) {
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) {
            return
        }

        updateMenuColors()
        refreshMenuItems()
        setupTabColors()
        updateTopBarColors()
        getPagerAdapter()?.onResume()
        AutoSendHelper.onAppOpened(this)
    }

    override fun onPause() {
        super.onPause()
        if (!::binding.isInitialized) {
            return
        }

        AutoSendHelper.stopWatching()
        getPagerAdapter()?.onPause()
        config.lastUsedViewPagerPage = binding.viewPager.currentItem
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::binding.isInitialized) {
            return
        }

        getPagerAdapter()?.onDestroy()

        Intent(this@MainActivity, RecorderService::class.java).apply {
            action = STOP_AMPLITUDE_UPDATE
            try {
                startService(this)
            } catch (ignored: Exception) {
            }
        }
    }

    override fun onBackPressedCompat(): Boolean {
        return when {
            binding.mainMenu.isSearchOpen -> {
                binding.mainMenu.closeSearch()
                true
            }

            else -> getPagerAdapter()?.onBackPressed(binding.viewPager.currentItem) == true
        }
    }

    private fun refreshMenuItems() {
        binding.mainMenu.requireToolbar().menu.apply {
            findItem(R.id.more_apps_from_us).isVisible = resources.getBoolean(
                org.fossify.commons.R.bool.is_google_play_build
            )
            findItem(R.id.recycle_bin).isVisible = config.useRecycleBin
        }
    }

    private fun setupOptionsMenu() {
        binding.mainMenu.requireToolbar().inflateMenu(R.menu.menu)
        binding.mainMenu.toggleHideOnScroll(false)
        binding.mainMenu.setupMenu()

        binding.mainMenu.onSearchOpenListener = {
            val folder = getPagerAdapter()?.positionOf(FOLDER_PAGE) ?: -1
            if (folder >= 0 && binding.viewPager.currentItem != folder) {
                binding.viewPager.currentItem = folder
            }
        }

        binding.mainMenu.onSearchTextChangedListener = { text ->
            getPagerAdapter()?.searchTextChanged(text)
        }

        binding.mainMenu.requireToolbar().setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.more_apps_from_us -> launchMoreAppsFromUsIntent()
                R.id.recycle_bin -> launchRecycleBin()
                R.id.settings -> launchSettings()
                R.id.about -> launchAbout()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }
    }

    /**
     * The top search bar is not used: every tab has its own header with a single three-dot menu.
     * Collapse the bar instead of using GONE, since a GONE view keeps its last bounds and the
     * scrolling-view behavior would keep offsetting the page below it.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun updateMainMenuVisibility(position: Int) {
        binding.mainMenu.layoutParams = binding.mainMenu.layoutParams.apply {
            height = 0
        }
        binding.mainMenu.visibility = View.INVISIBLE
    }

    private fun updateMenuColors() {
        binding.mainMenu.updateColors()
    }

    private fun tryInitVoiceRecorder() {
        if (isRPlus()) {
            ensureStoragePermission { granted ->
                if (granted) {
                    setupViewPager()
                } else {
                    toast(org.fossify.commons.R.string.no_storage_permissions)
                    finish()
                }
            }
        } else {
            handlePermission(PERMISSION_WRITE_STORAGE) {
                if (it) {
                    setupViewPager()
                } else {
                    toast(org.fossify.commons.R.string.no_storage_permissions)
                    finish()
                }
            }
        }
    }

    private fun setupViewPager() {
        binding.mainTabsHolder.removeAllTabs()
        val role = ConversaUser.fromJson(config.conversaUser)?.role.orEmpty()
        val pages = ViewPagerAdapter.pagesFor(role)
        val tabDrawables = pages.map { tabIcon(it) }
        val tabLabels = pages.map { tabLabel(it) }

        tabDrawables.forEachIndexed { i, drawableId ->
            binding.mainTabsHolder.newTab()
                .setCustomView(org.fossify.commons.R.layout.bottom_tablayout_item).apply {
                    customView
                        ?.findViewById<ImageView>(org.fossify.commons.R.id.tab_item_icon)
                        ?.setImageDrawable(
                            AppCompatResources.getDrawable(
                                this@MainActivity,
                                drawableId
                            )
                        )

                    customView
                        ?.findViewById<TextView>(org.fossify.commons.R.id.tab_item_label)
                        ?.setText(tabLabels[i])

                    AutofitHelper.create(
                        customView?.findViewById(org.fossify.commons.R.id.tab_item_label)
                    )

                    binding.mainTabsHolder.addTab(this)
                }
        }

        binding.mainTabsHolder.onTabSelectionChanged(
            tabUnselectedAction = {
                updateBottomTabItemColors(it.customView, false)
                if (it.position != getPagerAdapter()?.positionOf(FOLDER_PAGE)) {
                    binding.mainMenu.closeSearch()
                }
            },
            tabSelectedAction = {
                val page = it.position
                binding.viewPager.currentItem = page
                updateMainMenuVisibility(page)
                updateBottomTabItemColors(it.customView, true)
                if (page == getPagerAdapter()?.positionOf(FOLDER_PAGE)) {
                    askCallLogPermissionOnce { getPagerAdapter()?.onResume() }
                }
            }
        )

        binding.viewPager.adapter = ViewPagerAdapter(this, pages)
        binding.viewPager.offscreenPageLimit = pages.size - 1
        binding.viewPager.onPageChangeListener {
            binding.mainTabsHolder.getTabAt(it)?.select()
            updateMainMenuVisibility(it)
        }

        val lastUsedPage = config.lastUsedViewPagerPage.coerceIn(0, pages.size - 1)
        binding.viewPager.currentItem = lastUsedPage
        binding.mainTabsHolder.getTabAt(lastUsedPage)?.select()
        updateMainMenuVisibility(lastUsedPage)
    }

    private fun tabIcon(page: Int) = when (page) {
        ViewPagerAdapter.DASHBOARD_PAGE -> R.drawable.ic_dashboard_vector
        ViewPagerAdapter.LIBRARY_PAGE -> R.drawable.ic_call_library_vector
        ViewPagerAdapter.AGENTS_PAGE -> R.drawable.ic_agents_vector
        FOLDER_PAGE -> R.drawable.ic_folder_vector
        else -> R.drawable.ic_crm_connect_vector
    }

    private fun tabLabel(page: Int) = when (page) {
        ViewPagerAdapter.DASHBOARD_PAGE -> R.string.dashboard
        ViewPagerAdapter.LIBRARY_PAGE -> R.string.lib_title
        ViewPagerAdapter.AGENTS_PAGE -> R.string.agents_title
        FOLDER_PAGE -> R.string.folder
        else -> R.string.crm_connect
    }

    private fun setupTabColors() {
        val activeTab = binding.viewPager.currentItem
        for (i in 0 until binding.mainTabsHolder.tabCount) {
            updateBottomTabItemColors(binding.mainTabsHolder.getTabAt(i)?.customView, i == activeTab)
        }

        binding.mainTabsHolder.getTabAt(activeTab)?.select()
        val bottomBarColor = getBottomNavigationBackgroundColor()
        binding.mainTabsHolder.setBackgroundColor(bottomBarColor)
    }

    private fun getPagerAdapter() = (binding.viewPager.adapter as? ViewPagerAdapter)

    private fun updateTopBarColors() {
        val textColor = getProperTextColor()
        binding.mainTitle.setTextColor(textColor)
        binding.mainMore.setColorFilter(textColor)
    }

    /** The three-dot menu: Folder, CRM connect, Settings, About and Sign out. */
    private fun showMoreMenu(anchor: View) {
        PopupMenu(ContextThemeWrapper(this, R.style.AuditAiPopupTheme), anchor).apply {
            inflate(R.menu.menu_main_more)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.menu_folder -> startActivity(Intent(this@MainActivity, FolderActivity::class.java))
                    R.id.menu_crm_connect -> startActivity(Intent(this@MainActivity, CrmConnectActivity::class.java))
                    R.id.settings -> launchSettings()
                    R.id.about -> launchAbout()
                    R.id.menu_sign_out -> signOut()
                    else -> return@setOnMenuItemClickListener false
                }
                true
            }
            show()
        }
    }

    private fun signOut() {
        ConversaApi.logout(this) { LoginActivity.start(this) }
    }

    private fun launchRecycleBin() {
        hideKeyboard()
        startActivity(Intent(applicationContext, TrashActivity::class.java))
    }

    private fun launchSettings() {
        hideKeyboard()
        startActivity(Intent(applicationContext, SettingsActivity::class.java))
    }

    private fun launchAbout() {
        val licenses = LICENSE_EVENT_BUS or
                LICENSE_AUDIO_RECORD_VIEW or
                LICENSE_ANDROID_LAME or
                LICENSE_AUTOFITTEXTVIEW

        val faqItems = arrayListOf(
            FAQItem(
                title = R.string.faq_3_title,
                text = R.string.faq_3_text
            ),
            FAQItem(
                title = R.string.faq_4_title,
                text = R.string.faq_4_text
            ),
            FAQItem(
                title = R.string.faq_5_title,
                text = R.string.faq_5_text
            ),
            FAQItem(
                title = R.string.faq_6_title,
                text = R.string.faq_6_text
            ),
            FAQItem(
                title = R.string.faq_7_title,
                text = R.string.faq_7_text
            ),
            FAQItem(
                title = R.string.faq_1_title,
                text = R.string.faq_1_text
            ),
            FAQItem(
                title = org.fossify.commons.R.string.faq_9_title_commons,
                text = org.fossify.commons.R.string.faq_9_text_commons
            )
        )

        if (resources.getBoolean(org.fossify.commons.R.bool.is_google_play_build)) {
            faqItems.add(
                FAQItem(
                    title = org.fossify.commons.R.string.faq_2_title_commons,
                    text = org.fossify.commons.R.string.faq_2_text_commons
                )
            )
            faqItems.add(
                FAQItem(
                    title = org.fossify.commons.R.string.faq_6_title_commons,
                    text = org.fossify.commons.R.string.faq_6_text_commons
                )
            )
        }

        startAboutActivity(
            appNameId = R.string.app_name,
            licenseMask = licenses,
            versionName = BuildConfig.VERSION_NAME,
            faqItems = faqItems,
            showFAQBeforeMail = true
        )
    }
}
