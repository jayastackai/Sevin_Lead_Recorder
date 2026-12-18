package org.fossify.voicerecorder.activities

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.content.res.AppCompatResources
import me.grantland.widget.AutofitHelper
import org.fossify.commons.extensions.appLaunched
import org.fossify.commons.extensions.checkAppSideloading
import org.fossify.commons.extensions.getBottomNavigationBackgroundColor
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
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isRPlus
import org.fossify.commons.helpers.isTiramisuPlus
import org.fossify.commons.models.FAQItem
import org.fossify.voicerecorder.BuildConfig
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.adapters.ViewPagerAdapter
import org.fossify.voicerecorder.adapters.ViewPagerAdapter.Companion.FOLDER_PAGE
import org.fossify.voicerecorder.helpers.ConversaUser
import org.fossify.voicerecorder.databinding.ActivityMainBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.extensions.deleteExpiredTrashedRecordings
import org.fossify.voicerecorder.extensions.ensureStoragePermission
import org.fossify.voicerecorder.helpers.AutoSendHelper
import org.fossify.voicerecorder.helpers.CallFolderHelper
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

    private val audioPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted ->
        if (granted) detectAndPickFolder() else launchFolderPicker()
    }

    private val folderPickerLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            config.callFolderUri = uri.toString()
            EventBus.getDefault().post(Events.CallFolderSelected())
        }
    }

    /** Opens the folder picker, at [initialFolder] when given, so the user only has to confirm it. */
    fun launchFolderPicker(initialFolder: Uri? = null) {
        try {
            folderPickerLauncher.launch(initialFolder)
        } catch (ignored: ActivityNotFoundException) {
            toast(org.fossify.commons.R.string.no_app_found)
        }
    }

    /** Finds the folder the phone's call recorder uses and opens the picker there. */
    fun launchAutoDetect() {
        val permission = if (isTiramisuPlus()) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            detectAndPickFolder()
        } else {
            audioPermissionLauncher.launch(permission)
        }
    }

    private fun detectAndPickFolder() {
        ensureBackgroundThread {
            val hint = CallFolderHelper.detectFolderHint(this)
            runOnUiThread {
                toast(if (hint != null) R.string.call_folder_detected else R.string.call_folder_not_detected)
                launchFolderPicker(hint)
            }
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
        refreshMenuItems()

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

    private fun updateMainMenuVisibility(position: Int) {
        // only the Folder tab uses the search bar; the other tabs have their own header
        // Collapse the bar instead of using GONE: a GONE view keeps its last bounds and the
        // scrolling-view behavior would keep offsetting the page below it.
        val show = position == getPagerAdapter()?.positionOf(FOLDER_PAGE)
        binding.mainMenu.layoutParams = binding.mainMenu.layoutParams.apply {
            height = if (show) ViewGroup.LayoutParams.WRAP_CONTENT else 0
        }
        binding.mainMenu.visibility = if (show) View.VISIBLE else View.INVISIBLE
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
