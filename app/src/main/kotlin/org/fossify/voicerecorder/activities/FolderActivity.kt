package org.fossify.voicerecorder.activities

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isTiramisuPlus
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.ActivityFolderBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.CallFolderHelper
import org.fossify.voicerecorder.interfaces.FolderPickerHost
import org.fossify.voicerecorder.models.Events
import org.greenrobot.eventbus.EventBus

/** Hosts the call recordings folder page, opened from the three-dot menu of the main screen. */
class FolderActivity : SimpleActivity(), FolderPickerHost {
    override var isSearchBarEnabled = true

    private lateinit var binding: ActivityFolderBinding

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFolderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupEdgeToEdge(padBottomSystem = listOf(binding.folderContent))

        binding.folderMenu.setupMenu()
        binding.folderMenu.toggleHideOnScroll(false)
        binding.folderMenu.onSearchTextChangedListener = { text ->
            binding.folderPage.root.onSearchTextChanged(text)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.folderMenu.isSearchOpen) {
                    binding.folderMenu.closeSearch()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        binding.folderMenu.updateColors()
        binding.folderPage.root.onResume()
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.folderPage.root.onDestroy()
    }

    override fun launchFolderPicker(initialFolder: Uri?) {
        try {
            folderPickerLauncher.launch(initialFolder)
        } catch (ignored: ActivityNotFoundException) {
            toast(org.fossify.commons.R.string.no_app_found)
        }
    }

    override fun launchAutoDetect() {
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
}
