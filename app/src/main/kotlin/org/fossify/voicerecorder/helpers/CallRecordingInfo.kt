package org.fossify.voicerecorder.helpers

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.provider.CallLog
import androidx.core.net.toUri
import org.fossify.voicerecorder.models.FolderAudio
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Works out the phone number, contact name, call type and duration of the recordings in the call folder.
 * The number comes from the file name (for example "Name(0446535)_20261218144042.mp3"), the duration from the
 * audio file, and, when the call log may be read, the number, name and type from the matching call.
 */
object CallRecordingInfo {
    private const val NUMBER_TAIL = 10
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val NUMBER_MATCH_WINDOW_MS = 10 * 60 * 1000L
    private const val TIME_ONLY_MATCH_WINDOW_MS = 90 * 1000L
    private const val MIN_NUMBER_DIGITS = 3
    private const val COL_NUMBER = 0
    private const val COL_NAME = 1
    private const val COL_TYPE = 2
    private const val COL_DATE = 3
    private const val COL_DURATION = 4

    private val TIMESTAMP = Regex("(\\d{8})[_-]?(\\d{6})$")
    private val PAREN_NUMBER = Regex("^(.*?)\\(([+\\d][\\d\\s-]*)\\)")
    private val LOOSE_NUMBER = Regex("\\+?\\d{7,15}")
    private val durations = ConcurrentHashMap<String, Long>()

    private class Parsed(val label: String, val number: String, val timeMs: Long?)

    private class CallEntry(val number: String, val name: String, val type: Int, val startMs: Long, val seconds: Long)

    fun canReadCallLog(context: Context) =
        context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

    /** Returns [files] with number, name, type and duration added where they can be found. */
    fun enrich(context: Context, files: List<FolderAudio>): List<FolderAudio> {
        val parsed = files.map { parse(it.name) }
        val calls = if (canReadCallLog(context) && files.isNotEmpty()) {
            val oldest = files.indices.minOf { parsed[it].timeMs ?: files[it].lastModified }
            readCallLog(context, oldest - DAY_MS)
        } else {
            emptyList()
        }

        return files.mapIndexed { i, file ->
            val info = parsed[i]
            val call = findCall(calls, info, file.lastModified)
            val fileDuration = durationOf(context, file)
            file.copy(
                number = call?.number?.takeIf { it.isNotBlank() } ?: info.number,
                contactName = call?.name?.takeIf { it.isNotBlank() } ?: info.label,
                callType = call?.type ?: 0,
                durationMs = if (fileDuration > 0) fileDuration else (call?.seconds ?: 0) * 1000
            )
        }
    }

    /** The customer's number and saved name that the file name carries, for recordings with no other source. */
    fun metaFromFileName(fileName: String): CallMeta = parse(fileName).let { CallMeta(it.number, it.label) }

    private fun parse(fileName: String): Parsed {
        val base = fileName.substringBeforeLast('.')
        val stamp = TIMESTAMP.find(base)
        val timeMs = stamp?.let {
            runCatching {
                SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { isLenient = false }
                    .parse(it.groupValues[1] + it.groupValues[2])?.time
            }.getOrNull()
        }
        val text = if (stamp != null) base.removeRange(stamp.range) else base

        val paren = PAREN_NUMBER.find(text)
        val number = paren?.groupValues?.get(2)?.filter { it.isDigit() || it == '+' }
            ?.takeIf { it.count(Char::isDigit) >= MIN_NUMBER_DIGITS }
            ?: LOOSE_NUMBER.find(text)?.value.orEmpty()
        val label = paren?.groupValues?.get(1)?.trim().orEmpty()
            .takeIf { it.isNotEmpty() && it.any(Char::isLetter) }.orEmpty()
        return Parsed(label, number, timeMs)
    }

    private fun tail(number: String) = number.filter(Char::isDigit).takeLast(NUMBER_TAIL)

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun readCallLog(context: Context, sinceMs: Long): List<CallEntry> {
        val columns = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION
        )
        return try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                columns,
                "${CallLog.Calls.DATE} >= ?",
                arrayOf(sinceMs.toString()),
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                val list = ArrayList<CallEntry>()
                while (cursor.moveToNext()) {
                    list.add(
                        CallEntry(
                            cursor.getString(COL_NUMBER).orEmpty(),
                            cursor.getString(COL_NAME).orEmpty(),
                            cursor.getInt(COL_TYPE),
                            cursor.getLong(COL_DATE),
                            cursor.getLong(COL_DURATION)
                        )
                    )
                }
                list
            }.orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** The call whose start or end is closest to the recording, with the same number when the file has one. */
    private fun findCall(calls: List<CallEntry>, info: Parsed, modifiedMs: Long): CallEntry? {
        val fileTail = tail(info.number)
        val window = if (fileTail.isEmpty()) TIME_ONLY_MATCH_WINDOW_MS else NUMBER_MATCH_WINDOW_MS
        var best: CallEntry? = null
        var bestDistance = Long.MAX_VALUE
        for (call in calls) {
            if (fileTail.isNotEmpty() && tail(call.number) != fileTail) {
                continue
            }

            val endMs = call.startMs + call.seconds * 1000
            val started = info.timeMs ?: modifiedMs
            val distance = minOf(abs(started - call.startMs), abs(started - endMs), abs(modifiedMs - endMs))
            if (distance <= window && distance < bestDistance) {
                best = call
                bestDistance = distance
            }
        }

        return best
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun durationOf(context: Context, file: FolderAudio): Long {
        val key = "${file.uri}|${file.size}"
        durations[key]?.let { return it }

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, file.uri.toUri())
            val value = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (value > 0) durations[key] = value
            value
        } catch (e: Exception) {
            0L
        } finally {
            retriever.release()
        }
    }
}
