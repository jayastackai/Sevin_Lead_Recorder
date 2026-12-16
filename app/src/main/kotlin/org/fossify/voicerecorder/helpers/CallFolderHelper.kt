package org.fossify.voicerecorder.helpers

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.net.toUri
import org.fossify.voicerecorder.models.FolderAudio
import org.fossify.voicerecorder.models.Lead
import java.io.File

/** Finds, reads and describes the folder where the phone's own call recorder saves its files. */
@Suppress("TooManyFunctions")
object CallFolderHelper {
    private const val PRIMARY_VOLUME = "primary"
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val COLUMN_ID = 0
    private const val COLUMN_NAME = 1
    private const val COLUMN_MIME = 2
    private const val COLUMN_MODIFIED = 3
    private const val COLUMN_SIZE = 4
    private const val CALL_KEYWORD = "%call%"
    private const val PHONE_MIN_DIGITS = 10
    private const val PHONE_MAX_DIGITS = 13
    private val AUDIO_EXTENSIONS = setOf(
        "m4a", "mp3", "amr", "aac", "ogg", "opus", "wav", "3gp", "3ga", "awb", "flac", "mp4a"
    )
    private val SEPARATORS = Regex("[_\\-]+")
    private val PHONE_REGEX = Regex("(?<!\\d)\\+?\\d{$PHONE_MIN_DIGITS,$PHONE_MAX_DIGITS}(?!\\d)")

    /** True if the app still holds a read grant for [treeUri]. */
    fun hasAccess(context: Context, treeUri: Uri) =
        context.contentResolver.persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission }

    /** Lists the audio files directly inside [treeUri], newest first. Returns null if the folder cannot be read. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun listAudio(context: Context, treeUri: Uri): List<FolderAudio>? {
        val folderId = DocumentsContract.getTreeDocumentId(treeUri)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, folderId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
        )

        return try {
            context.contentResolver.query(children, projection, null, null, null)?.use { cursor ->
                readAudio(cursor, treeUri)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun readAudio(cursor: Cursor, treeUri: Uri): List<FolderAudio> {
        val files = ArrayList<FolderAudio>()
        while (cursor.moveToNext()) {
            val name = cursor.getString(COLUMN_NAME).orEmpty()
            if (isAudio(cursor.getString(COLUMN_MIME).orEmpty(), name)) {
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(COLUMN_ID))
                val modified = cursor.getLong(COLUMN_MODIFIED)
                files.add(FolderAudio(uri.toString(), name, modified, cursor.getLong(COLUMN_SIZE)))
            }
        }

        return files.sortedByDescending { it.lastModified }
    }

    private fun isAudio(mimeType: String, name: String) =
        mimeType.startsWith("audio/") || name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS

    /** A readable path such as "/Recordings/Call" for the picked folder. */
    fun displayPath(treeUri: Uri): String {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val volume = docId.substringBefore(':')
        val path = "/" + docId.substringAfter(':', "")
        return if (volume == PRIMARY_VOLUME) path else "$volume:$path"
    }

    /**
     * Looks through the phone's indexed audio for a folder with "call" in its path, the way call
     * recorders name theirs (Call, Recordings/Call, MIUI/sound_recorder/call_rec). Needs the audio
     * read permission. Returns a tree URI hint for the folder picker, or null if nothing matches.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun detectFolderHint(context: Context): Uri? {
        return try {
            val relativePath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                newestMatch(context, MediaStore.Audio.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                newestMatch(context, MediaStore.Audio.Media.DATA)?.let { fileToRelativeFolder(it) }
            }
            relativePath?.trim('/')?.takeIf { it.isNotEmpty() }?.let { folderHint(it) }
        } catch (e: Exception) {
            null
        }
    }

    private fun newestMatch(context: Context, column: String): String? {
        val sort = "${MediaStore.Audio.Media.DATE_ADDED} DESC"
        return context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(column),
            "$column LIKE ?",
            arrayOf(CALL_KEYWORD),
            sort
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
    }

    private fun fileToRelativeFolder(path: String): String? {
        val root = Environment.getExternalStorageDirectory().path
        return File(path).parent?.takeIf { it.startsWith(root) }?.removePrefix(root)
    }

    /** The folder picker can open at this location, so the user only has to confirm it. */
    fun folderHint(relativePath: String): Uri =
        DocumentsContract.buildTreeDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "$PRIMARY_VOLUME:$relativePath")

    /**
     * The CRM needs a name and number with an audio upload. Call recorders usually put the contact
     * and the phone number in the file name, so both are read from there.
     */
    fun leadFor(file: FolderAudio): Lead {
        val baseName = file.name.substringBeforeLast('.')
        val number = PHONE_REGEX.find(baseName)?.value.orEmpty()
        val name = baseName.replace(number, "").replace(SEPARATORS, " ").trim()
            .ifEmpty { number.ifEmpty { baseName } }
        return Lead(id = NO_LEAD_ID, name = name, number = number)
    }

    fun fromConfig(context: Context, value: String): Uri? =
        value.takeIf { it.isNotEmpty() }?.toUri()?.takeIf { hasAccess(context, it) }
}
