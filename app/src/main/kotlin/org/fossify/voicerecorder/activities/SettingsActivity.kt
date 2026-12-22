package org.fossify.voicerecorder.activities

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import org.fossify.commons.dialogs.ChangeDateTimeFormatDialog
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.humanizePath
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.helpers.IS_CUSTOMIZING_COLORS
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isQPlus
import org.fossify.commons.helpers.isTiramisuPlus
import org.fossify.commons.models.RadioItem
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.ActivitySettingsBinding
import org.fossify.voicerecorder.dialogs.ApiEndpointDialog
import org.fossify.voicerecorder.dialogs.FilenamePatternDialog
import org.fossify.voicerecorder.dialogs.MoveRecordingsDialog
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.extensions.hasRecordings
import org.fossify.voicerecorder.extensions.launchFolderPicker
import org.fossify.voicerecorder.helpers.AutoSendHelper
import org.fossify.voicerecorder.helpers.CallFolderHelper
import org.fossify.voicerecorder.helpers.BITRATES
import org.fossify.voicerecorder.helpers.DEFAULT_BITRATE
import org.fossify.voicerecorder.helpers.DEFAULT_SAMPLING_RATE
import org.fossify.voicerecorder.helpers.EXTENSION_M4A
import org.fossify.voicerecorder.helpers.EXTENSION_MP3
import org.fossify.voicerecorder.helpers.EXTENSION_OGG
import org.fossify.voicerecorder.helpers.SAMPLING_RATES
import org.fossify.voicerecorder.helpers.SAMPLING_RATE_BITRATE_LIMITS
import org.fossify.voicerecorder.models.Events
import org.greenrobot.eventbus.EventBus
import java.util.Locale
import kotlin.math.abs
import kotlin.system.exitProcess

class SettingsActivity : SimpleActivity() {
    private lateinit var binding: ActivitySettingsBinding

    private val audioPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted ->
        if (granted) detectAndPickCallFolder() else launchCallFolderPicker()
    }

    private val callFolderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            config.callFolderUri = uri.toString()
            setupCallFolder()
            EventBus.getDefault().post(Events.CallFolderSelected())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupEdgeToEdge(padBottomSystem = listOf(binding.settingsNestedScrollview))
        setupMaterialScrollListener(binding.settingsNestedScrollview, binding.settingsAppbar)
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.settingsAppbar, NavigationIcon.Arrow)

        setupCustomizeColors()
        setupCustomizeWidgetColors()
        setupUseEnglish()
        setupLanguage()
        setupChangeDateTimeFormat()
        setupSaveRecordingsFolder()
        setupCallFolder()
        setupFilenamePattern()
        setupApiEndpoint()
        setupExtension()
        setupAutoSend()
        updateTextColors(binding.settingsNestedScrollview)

        arrayOf(
            binding.settingsColorCustomizationSectionLabel,
            binding.settingsGeneralSettingsLabel,
            binding.settingsRecordingSectionLabel
        ).forEach {
            it.setTextColor(getProperPrimaryColor())
        }
    }

    private fun setupCustomizeColors() {
        binding.settingsColorCustomizationHolder.setOnClickListener {
            startCustomizationActivity()
        }
    }

    private fun setupCustomizeWidgetColors() {
        binding.settingsWidgetColorCustomizationHolder.setOnClickListener {
            Intent(this, WidgetRecordDisplayConfigureActivity::class.java).apply {
                putExtra(IS_CUSTOMIZING_COLORS, true)
                startActivity(this)
            }
        }
    }

    private fun setupUseEnglish() {
        binding.settingsUseEnglishHolder.beVisibleIf(
            (config.wasUseEnglishToggled || Locale.getDefault().language != "en")
                    && !isTiramisuPlus()
        )
        binding.settingsUseEnglish.isChecked = config.useEnglish
        binding.settingsUseEnglishHolder.setOnClickListener {
            binding.settingsUseEnglish.toggle()
            config.useEnglish = binding.settingsUseEnglish.isChecked
            exitProcess(0)
        }
    }

    private fun setupLanguage() {
        binding.settingsLanguage.text = Locale.getDefault().displayLanguage
        if (isTiramisuPlus()) {
            binding.settingsLanguageHolder.beVisible()
            binding.settingsLanguageHolder.setOnClickListener {
                launchChangeAppLanguageIntent()
            }
        } else {
            binding.settingsLanguageHolder.beGone()
        }
    }

    private fun setupChangeDateTimeFormat() {
        binding.settingsChangeDateTimeFormatHolder.setOnClickListener {
            ChangeDateTimeFormatDialog(this) {}
        }
    }

    private fun setupSaveRecordingsFolder() {
        binding.settingsSaveRecordingsLabel.text =
            getString(R.string.save_recordings_in)
        binding.settingsSaveRecordings.text = humanizePath(config.saveRecordingsFolder)
        binding.settingsSaveRecordingsHolder.setOnClickListener {
            val currentFolder = config.saveRecordingsFolder
            launchFolderPicker(currentFolder) { newFolder ->
                if (!newFolder.isNullOrEmpty()) {
                    ensureBackgroundThread {
                        val hasRecordings = hasRecordings()
                        runOnUiThread {
                            if (newFolder != currentFolder && hasRecordings) {
                                MoveRecordingsDialog(
                                    activity = this,
                                    previousFolder = currentFolder,
                                    newFolder = newFolder
                                ) {
                                    config.saveRecordingsFolder = newFolder
                                    binding.settingsSaveRecordings.text =
                                        humanizePath(config.saveRecordingsFolder)
                                }
                            } else {
                                config.saveRecordingsFolder = newFolder
                                binding.settingsSaveRecordings.text =
                                    humanizePath(config.saveRecordingsFolder)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun setupCallFolder() {
        val treeUri = CallFolderHelper.fromConfig(this, config.callFolderUri)
        binding.settingsCallFolder.text = if (treeUri == null) {
            getString(R.string.call_folder_none)
        } else {
            CallFolderHelper.displayPath(treeUri)
        }

        binding.settingsCallFolderHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(CALL_FOLDER_AUTO_DETECT, getString(R.string.call_folder_auto_detect)),
                RadioItem(CALL_FOLDER_CHOOSE, getString(R.string.call_folder_choose))
            )
            RadioGroupDialog(this, items, -1) {
                if (it == CALL_FOLDER_AUTO_DETECT) launchCallFolderAutoDetect() else launchCallFolderPicker()
            }
        }
    }

    private fun launchCallFolderPicker(initialFolder: Uri? = null) {
        try {
            callFolderPickerLauncher.launch(initialFolder)
        } catch (ignored: ActivityNotFoundException) {
            toast(org.fossify.commons.R.string.no_app_found)
        }
    }

    private fun launchCallFolderAutoDetect() {
        val permission = if (isTiramisuPlus()) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            detectAndPickCallFolder()
        } else {
            audioPermissionLauncher.launch(permission)
        }
    }

    private fun detectAndPickCallFolder() {
        ensureBackgroundThread {
            val hint = CallFolderHelper.detectFolderHint(this)
            runOnUiThread {
                toast(if (hint != null) R.string.call_folder_detected else R.string.call_folder_not_detected)
                launchCallFolderPicker(hint)
            }
        }
    }

    private fun setupFilenamePattern() {
        binding.settingsFilenamePattern.text = config.filenamePattern
        binding.settingsFilenamePatternHolder.setOnClickListener {
            FilenamePatternDialog(this) { newPattern ->
                binding.settingsFilenamePattern.text = newPattern
            }
        }
    }

    private fun setupApiEndpoint() {
        binding.settingsApiEndpoint.text = config.uploadApiUrl.ifEmpty {
            getString(R.string.api_endpoint_not_set)
        }
        binding.settingsApiEndpointHolder.setOnClickListener {
            ApiEndpointDialog(this) {
                binding.settingsApiEndpoint.text = config.uploadApiUrl.ifEmpty {
                    getString(R.string.api_endpoint_not_set)
                }
            }
        }
    }

    private fun setupExtension() {
        binding.settingsExtension.text = config.getExtensionText()
        binding.settingsExtensionHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(EXTENSION_M4A, getString(R.string.m4a)),
                RadioItem(EXTENSION_MP3, getString(R.string.mp3_experimental))
            )

            if (isQPlus()) {
                items.add(RadioItem(EXTENSION_OGG, getString(R.string.ogg_opus)))
            }

            RadioGroupDialog(this@SettingsActivity, items, config.extension) {
                config.extension = it as Int
                binding.settingsExtension.text = config.getExtensionText()
                adjustBitrate()
                adjustSamplingRate()
            }
        }
    }

    private fun adjustBitrate() {
        val availableBitrates = BITRATES[config.extension]!!
        if (!availableBitrates.contains(config.bitrate)) {
            val currentBitrate = config.bitrate
            val closestBitrate = availableBitrates.minByOrNull { abs(it - currentBitrate) }
                ?: DEFAULT_BITRATE

            config.bitrate = closestBitrate
        }
    }

    private fun getSamplingRatesArray(): ArrayList<Int> {
        val baseRates = SAMPLING_RATES[config.extension]!!
        val limits = SAMPLING_RATE_BITRATE_LIMITS[config.extension]!!
        val filteredRates = baseRates.filter {
            config.bitrate in limits[it]!![0]..limits[it]!![1]
        } as ArrayList
        return filteredRates
    }

    private fun adjustSamplingRate() {
        val availableSamplingRates = getSamplingRatesArray()
        if (!availableSamplingRates.contains(config.samplingRate)) {
            if (availableSamplingRates.contains(DEFAULT_SAMPLING_RATE)) {
                config.samplingRate = DEFAULT_SAMPLING_RATE
            } else {
                config.samplingRate = availableSamplingRates.last()
            }
        }
    }

    private fun setupAutoSend() {
        binding.settingsAutoSend.isChecked = config.autoSendRecordings
        binding.settingsAutoSendHolder.setOnClickListener {
            val turnOn = !binding.settingsAutoSend.isChecked
            if (turnOn && !AutoSendHelper.canRun(this)) {
                toast(R.string.auto_send_needs_setup)
                return@setOnClickListener
            }

            binding.settingsAutoSend.isChecked = turnOn
            config.autoSendRecordings = turnOn
            if (turnOn) {
                AutoSendHelper.onTurnedOn(this)
            } else {
                AutoSendHelper.schedule(this)
                AutoSendHelper.stopWatching()
            }
        }
    }
}

private const val CALL_FOLDER_AUTO_DETECT = 1
private const val CALL_FOLDER_CHOOSE = 2
