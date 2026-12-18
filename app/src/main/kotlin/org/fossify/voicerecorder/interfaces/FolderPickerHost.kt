package org.fossify.voicerecorder.interfaces

import android.net.Uri

/** The screen that hosts the Folder page and opens the system folder picker for it. */
interface FolderPickerHost {
    /** Opens the folder picker, at [initialFolder] when given, so the user only has to confirm it. */
    fun launchFolderPicker(initialFolder: Uri? = null)

    /** Finds the folder the phone's call recorder uses and opens the picker there. */
    fun launchAutoDetect()
}
