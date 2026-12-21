package org.fossify.voicerecorder.models

/**
 * An audio file inside the chosen call recordings folder. [uri] is a document URI the app may read.
 * [number], [contactName], [callType] and [durationMs] are filled in from the file name, the file itself and,
 * when the user allows it, the phone's call log. They are empty or 0 when unknown.
 */
data class FolderAudio(
    val uri: String,
    val name: String,
    val lastModified: Long,
    val size: Long,
    val number: String = "",
    val contactName: String = "",
    val callType: Int = 0,
    val durationMs: Long = 0
)
