package org.fossify.voicerecorder.activities

import android.Manifest
import androidx.activity.result.contract.ActivityResultContracts
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.helpers.REPOSITORY_NAME

open class SimpleActivity : BaseSimpleActivity() {
    private var callLogAsked = false
    private var onCallLogGranted: (() -> Unit)? = null

    private val callLogPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted ->
        if (granted) onCallLogGranted?.invoke()
        onCallLogGranted = null
    }

    /**
     * Asks once per app start for the call log permission, which lets the Folder tab show the number, name and
     * type of each call. The permission is only declared in the F-Droid build, so elsewhere the answer is no.
     */
    fun askCallLogPermissionOnce(onGranted: () -> Unit) {
        if (callLogAsked || checkSelfPermission(Manifest.permission.READ_CALL_LOG) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        callLogAsked = true
        onCallLogGranted = onGranted
        callLogPermissionLauncher.launch(Manifest.permission.READ_CALL_LOG)
    }

    override fun getAppIconIDs() = arrayListOf(
        R.mipmap.ic_launcher_red,
        R.mipmap.ic_launcher_pink,
        R.mipmap.ic_launcher_purple,
        R.mipmap.ic_launcher_deep_purple,
        R.mipmap.ic_launcher_indigo,
        R.mipmap.ic_launcher_blue,
        R.mipmap.ic_launcher_light_blue,
        R.mipmap.ic_launcher_cyan,
        R.mipmap.ic_launcher_teal,
        R.mipmap.ic_launcher,
        R.mipmap.ic_launcher_light_green,
        R.mipmap.ic_launcher_lime,
        R.mipmap.ic_launcher_yellow,
        R.mipmap.ic_launcher_amber,
        R.mipmap.ic_launcher_orange,
        R.mipmap.ic_launcher_deep_orange,
        R.mipmap.ic_launcher_brown,
        R.mipmap.ic_launcher_blue_grey,
        R.mipmap.ic_launcher_grey_black
    )

    override fun getAppLauncherName() = getString(R.string.app_launcher_name)

    override fun getRepositoryName() = REPOSITORY_NAME
}
