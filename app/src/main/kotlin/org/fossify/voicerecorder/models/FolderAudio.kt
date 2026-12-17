package org.fossify.voicerecorder.models

/** An audio file inside the chosen call recordings folder. [uri] is a document URI the app may read. */
data class FolderAudio(
    val uri: String,
    val name: String,
    val lastModified: Long,
    val size: Long
)
