package org.fossify.voicerecorder.activities

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File
import me.grantland.widget.AutofitHelper
import org.fossify.commons.extensions.appLaunched
import org.fossify.commons.extensions.checkAppSideloading
import org.fossify.commons.extensions.getBottomNavigationBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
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
import org.fossify.voicerecorder.adapters.ViewPagerAdapter.Companion.CRM_PAGE
import org.fossify.voicerecorder.adapters.ViewPagerAdapter.Companion.LEADS_PAGE
import org.fossify.voicerecorder.adapters.ViewPagerAdapter.Companion.FOLDER_PAGE
import org.fossify.voicerecorder.databinding.ActivityMainBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.extensions.deleteExpiredTrashedRecordings
import org.fossify.voicerecorder.extensions.ensureStoragePermission
import org.fossify.voicerecorder.helpers.CallFolderHelper
import org.fossify.voicerecorder.helpers.EXTRA_QR_TEXT
import org.fossify.voicerecorder.helpers.LeadsHelper
import org.fossify.voicerecorder.helpers.STOP_AMPLITUDE_UPDATE
import org.fossify.voicerecorder.models.Events
import org.fossify.voicerecorder.services.RecorderService
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

class MainActivity : SimpleActivity() {

    companion object {
        private const val SPACER_TAB = 2
        private const val STATE_CARD_URI = "state_card_uri"
        private const val CARD_FRONT_FILE_NAME = "business_card.jpg"
        private const val CARD_BACK_FILE_NAME = "business_card_back.jpg"
    }

    private var bus: EventBus? = null
    private var pendingFrontUri: Uri? = null

    override var isSearchBarEnabled = true

    private lateinit var binding: ActivityMainBinding

    private val frontCardLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        result ->
        if (result.resultCode == Activity.RESULT_OK) {
            pendingFrontUri = getCardUri(CARD_FRONT_FILE_NAME)
            toast(R.string.scan_card_back)
            launchBackCardCapture()
        }
    }

    private val backCardLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        result ->
        val frontUri = pendingFrontUri ?: return@registerForActivityResult
        pendingFrontUri = null
        val backUri = if (result.resultCode == Activity.RESULT_OK) getCardUri(CARD_BACK_FILE_NAME) else null
        EventBus.getDefault().post(Events.CardImageCaptured(frontUri, backUri))
    }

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
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        appLaunched(BuildConfig.APPLICATION_ID)
        setupOptionsMenu()
        refreshMenuItems()

        setupEdgeToEdge(padBottomImeAndSystem = listOf(binding.mainTabsHolder))
        setupScanCardButton()

        if (checkAppSideloading()) {
            return
        }

        if (savedInstanceState == null) {
            LeadsHelper.failInterruptedSends(this, getString(R.string.send_interrupted))
            deleteExpiredTrashedRecordings()
        } else {
            pendingFrontUri = savedInstanceState.getString(STATE_CARD_URI)?.toUri()
        }

        handlePermission(PERMISSION_RECORD_AUDIO) {
            if (it) {
                tryInitVoiceRecorder()
            } else {
                toast(org.fossify.commons.R.string.no_audio_permissions)
                finish()
            }
        }

        bus = EventBus.getDefault()
        bus!!.register(this)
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
        updateMenuColors()
        refreshMenuItems()
        setupTabColors()
        getPagerAdapter()?.onResume()
    }

    override fun onPause() {
        super.onPause()
        config.lastUsedViewPagerPage = binding.viewPager.currentItem
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingFrontUri?.let { outState.putString(STATE_CARD_URI, it.toString()) }
    }

    override fun onDestroy() {
        super.onDestroy()
        bus?.unregister(this)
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
        return if (binding.mainMenu.isSearchOpen) {
            binding.mainMenu.closeSearch()
            true
        } else if (isThirdPartyIntent()) {
            setResult(Activity.RESULT_CANCELED, null)
            false
        } else {
            false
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
            if (binding.viewPager.currentItem != FOLDER_PAGE) {
                binding.viewPager.currentItem = FOLDER_PAGE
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
        // the Leads and CRM connect tabs have their own header
        // Collapse the bar instead of using GONE: a GONE view keeps its last bounds and the
        // scrolling-view behavior would keep offsetting the page below it.
        val show = position != LEADS_PAGE && position != CRM_PAGE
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
        // slot 2 is an empty gap that sits under the scan button
        val tabDrawables = arrayOf(
            R.drawable.ic_home_vector,
            org.fossify.commons.R.drawable.ic_people_vector,
            0,
            R.drawable.ic_folder_vector,
            R.drawable.ic_crm_connect_vector
        )
        val tabLabels = arrayOf(R.string.home, R.string.leads, 0, R.string.folder, R.string.crm_connect)

        tabDrawables.forEachIndexed { i, drawableId ->
            binding.mainTabsHolder.newTab()
                .setCustomView(org.fossify.commons.R.layout.bottom_tablayout_item).apply {
                    if (i == SPACER_TAB) {
                        customView?.visibility = View.INVISIBLE
                        view.isClickable = false
                        binding.mainTabsHolder.addTab(this)
                        return@apply
                    }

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
                if (pageForTab(it.position) > 0) {
                    binding.mainMenu.closeSearch()
                }
            },
            tabSelectedAction = {
                val page = pageForTab(it.position)
                binding.viewPager.currentItem = page
                updateMainMenuVisibility(page)
                updateBottomTabItemColors(it.customView, true)
            }
        )

        binding.viewPager.adapter = ViewPagerAdapter(this)
        binding.viewPager.offscreenPageLimit = 2
        binding.viewPager.onPageChangeListener {
            binding.mainTabsHolder.getTabAt(tabForPage(it))?.select()
            updateMainMenuVisibility(it)
        }

        if (isThirdPartyIntent()) {
            binding.viewPager.currentItem = 0
        } else {
            val lastUsedPage = config.lastUsedViewPagerPage.coerceIn(0, ViewPagerAdapter.PAGE_COUNT - 1)
            binding.viewPager.currentItem = lastUsedPage
            binding.mainTabsHolder.getTabAt(tabForPage(lastUsedPage))?.select()
            updateMainMenuVisibility(lastUsedPage)
        }
    }

    private fun pageForTab(tab: Int) = if (tab > SPACER_TAB) tab - 1 else tab

    private fun tabForPage(page: Int) = if (page >= SPACER_TAB) page + 1 else page

    private fun setupTabColors() {
        val activeTab = tabForPage(binding.viewPager.currentItem)
        for (i in 0 until binding.mainTabsHolder.tabCount) {
            if (i != SPACER_TAB) {
                updateBottomTabItemColors(binding.mainTabsHolder.getTabAt(i)?.customView, i == activeTab)
            }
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

    private fun setupScanCardButton() {
        binding.scanCardButton.apply {
            val primaryColor = getProperPrimaryColor()
            setImageDrawable(AppCompatResources.getDrawable(this@MainActivity, R.drawable.ic_scanner_vector))
            setColors(primaryColor, primaryColor, primaryColor)
            setOnClickListener { startCardScan() }
        }
    }

    fun startCardScan() {
        try {
            toast(R.string.scan_card_front)
            frontCardLauncher.launch(createCardCaptureIntent(getCardUri(CARD_FRONT_FILE_NAME)))
        } catch (ignored: ActivityNotFoundException) {
            pendingFrontUri = null
            toast(org.fossify.commons.R.string.no_app_found)
        } catch (ignored: IllegalArgumentException) {
            pendingFrontUri = null
            toast(R.string.card_scan_failed)
        }
    }

    private fun launchBackCardCapture() {
        try {
            backCardLauncher.launch(createCardCaptureIntent(getCardUri(CARD_BACK_FILE_NAME)))
        } catch (ignored: ActivityNotFoundException) {
            postFrontCardOnly()
            toast(org.fossify.commons.R.string.no_app_found)
        } catch (ignored: IllegalArgumentException) {
            postFrontCardOnly()
            toast(R.string.card_scan_failed)
        }
    }

    private fun postFrontCardOnly() {
        pendingFrontUri?.let { EventBus.getDefault().post(Events.CardImageCaptured(it)) }
        pendingFrontUri = null
    }

    private fun getCardUri(fileName: String): Uri =
        FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.provider", File(cacheDir, fileName))

    private fun createCardCaptureIntent(uri: Uri) = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
        putExtra(MediaStore.EXTRA_OUTPUT, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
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

    private fun isThirdPartyIntent() = intent?.action == MediaStore.Audio.Media.RECORD_SOUND_ACTION

    @Suppress("unused")
    @Subscribe(threadMode = ThreadMode.MAIN)
    fun recordingSaved(event: Events.RecordingSaved) {
        if (isThirdPartyIntent()) {
            Intent().apply {
                data = event.uri!!
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                setResult(Activity.RESULT_OK, this)
            }
            finish()
        }
    }
}
