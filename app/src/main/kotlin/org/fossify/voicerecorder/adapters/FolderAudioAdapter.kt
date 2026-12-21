package org.fossify.voicerecorder.adapters

import android.annotation.SuppressLint
import android.provider.CallLog
import android.text.format.DateUtils
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.ItemFolderAudioBinding
import org.fossify.voicerecorder.helpers.SEND_FAILED
import org.fossify.voicerecorder.helpers.SEND_NOT_SENT
import org.fossify.voicerecorder.helpers.SEND_SENDING
import org.fossify.voicerecorder.helpers.SEND_SENT
import org.fossify.voicerecorder.models.FolderAudio

/** Lists the audio files of the call recordings folder, with a checkbox and the CRM send state of each. */
@Suppress("TooManyFunctions")
class FolderAudioAdapter(
    private val onSelectionChanged: () -> Unit,
    private val onPlayClick: (FolderAudio) -> Unit,
    private val isPlaying: (String) -> Boolean,
    private val positionOf: (String) -> Int,
    private val onSeek: (String, Int) -> Unit
) : RecyclerView.Adapter<FolderAudioAdapter.ViewHolder>() {

    private var items: List<FolderAudio> = emptyList()
    private val selected = LinkedHashSet<String>()
    private val statuses = HashMap<String, Int>()
    private var textColor = 0
    private var draggingUri: String? = null

    val selectedItems: List<FolderAudio> get() = items.filter { it.uri in selected }

    /** True after a long press, until the selection is emptied or cancelled. Rows then toggle on a tap. */
    var isSelecting = false
        private set

    private val isAllSelected get() = items.isNotEmpty() && selected.size == items.size

    @SuppressLint("NotifyDataSetChanged")
    fun setItems(newItems: List<FolderAudio>, sentUris: Set<String>) {
        items = newItems
        val known = newItems.map { it.uri }.toSet()
        selected.retainAll(known)
        isSelecting = isSelecting && selected.isNotEmpty()
        statuses.keys.retainAll(known)
        sentUris.filter { it in known }.forEach { statuses.putIfAbsent(it, SEND_SENT) }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun refreshPlayback() {
        notifyDataSetChanged()
    }

    /** Moves the seek bar of the recording [uri] to where it is playing. */
    fun updateProgress(uri: String) {
        val index = items.indexOfFirst { it.uri == uri }
        if (index != -1 && uri != draggingUri) {
            notifyItemChanged(index, PROGRESS)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateTextColor(color: Int) {
        textColor = color
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun toggleSelectAll() {
        if (isAllSelected) {
            clearSelection()
        } else {
            selected.addAll(items.map { it.uri })
            notifyDataSetChanged()
            onSelectionChanged()
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun clearSelection() {
        selected.clear()
        isSelecting = false
        notifyDataSetChanged()
        onSelectionChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun toggle(uri: String) {
        if (!selected.remove(uri)) {
            selected.add(uri)
        }
        isSelecting = selected.isNotEmpty()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun setStatus(uri: String, status: Int) {
        statuses[uri] = status
        val index = items.indexOfFirst { it.uri == uri }
        if (index != -1) {
            notifyItemChanged(index)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun deselect(uri: String) {
        selected.remove(uri)
        isSelecting = isSelecting && selected.isNotEmpty()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        ViewHolder(ItemFolderAudioBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(items[position])

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(items[position])
        } else {
            holder.bindProgress(items[position])
        }
    }

    override fun getItemCount() = items.size

    inner class ViewHolder(private val binding: ItemFolderAudioBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(file: FolderAudio) {
            val context = binding.root.context
            val title = file.contactName.ifBlank { file.number }.ifBlank { file.name }
            binding.folderAudioName.text = title
            bindNumber(file, title)
            val date = DateUtils.formatDateTime(
                context,
                file.lastModified,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
            )
            val size = Formatter.formatShortFileSize(context, file.size)
            val duration = file.durationMs.takeIf { it > 0 }?.let { DateUtils.formatElapsedTime(it / MS_PER_SECOND) }
            binding.folderAudioInfo.text = listOfNotNull(date, duration, size).joinToString(" · ")
            val playing = isPlaying(file.uri)
            val icon = if (playing) R.drawable.ic_pause_vector else R.drawable.ic_play_vector
            binding.folderAudioPlay.setImageResource(icon)
            val primary = context.getProperPrimaryColor()
            binding.folderAudioPlay.setColorFilter(primary)
            binding.folderAudioPlay.setOnClickListener { onPlayClick(file) }
            binding.folderAudioSeek.progressTintList = ColorStateList.valueOf(primary)
            binding.folderAudioSeek.thumbTintList = ColorStateList.valueOf(primary)
            binding.folderAudioTime.setTextColor(textColor)
            setupSeekBar(file)
            val isSelected = file.uri in selected
            binding.folderAudioCheck.isChecked = isSelected
            binding.folderAudioCheck.beVisibleIf(isSelecting)
            binding.folderAudioHolder.setBackgroundColor(
                if (isSelected) ColorUtils.setAlphaComponent(primary, SELECTED_ALPHA) else Color.TRANSPARENT
            )
            binding.folderAudioName.setTextColor(textColor)
            binding.folderAudioInfo.setTextColor(textColor)
            bindStatus(file.uri)

            binding.folderAudioHolder.setOnClickListener {
                if (isSelecting) toggle(file.uri)
            }
            binding.folderAudioHolder.setOnLongClickListener {
                if (!isSelecting) {
                    toggle(file.uri)
                }
                true
            }
        }

        fun bindProgress(file: FolderAudio) {
            binding.folderAudioSeek.progress = positionOf(file.uri)
            binding.folderAudioTime.text = timeText(positionOf(file.uri), file.durationMs)
        }

        private fun setupSeekBar(file: FolderAudio) {
            val seek = binding.folderAudioSeek
            seek.setOnSeekBarChangeListener(null)
            seek.max = file.durationMs.toInt().coerceAtLeast(1)
            seek.isEnabled = file.durationMs > 0
            bindProgress(file)
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        binding.folderAudioTime.text = timeText(progress, file.durationMs)
                    }
                }

                override fun onStartTrackingTouch(bar: SeekBar) {
                    draggingUri = file.uri
                }

                override fun onStopTrackingTouch(bar: SeekBar) {
                    draggingUri = null
                    onSeek(file.uri, bar.progress)
                }
            })
        }

        private fun timeText(positionMs: Int, durationMs: Long): String {
            val position = DateUtils.formatElapsedTime(positionMs / MS_PER_SECOND.toLong())
            val total = DateUtils.formatElapsedTime(durationMs / MS_PER_SECOND)
            return "$position / $total"
        }

        private fun bindNumber(file: FolderAudio, title: String) {
            val context = binding.root.context
            val typeRes = when (file.callType) {
                CallLog.Calls.INCOMING_TYPE -> R.string.call_type_incoming
                CallLog.Calls.OUTGOING_TYPE -> R.string.call_type_outgoing
                CallLog.Calls.MISSED_TYPE -> R.string.call_type_missed
                CallLog.Calls.REJECTED_TYPE -> R.string.call_type_rejected
                else -> 0
            }
            val line = listOfNotNull(
                file.number.takeIf { it.isNotBlank() && it != title },
                typeRes.takeIf { it != 0 }?.let { context.getString(it) }
            ).joinToString(" · ")
            binding.folderAudioNumber.text = line
            binding.folderAudioNumber.setTextColor(textColor)
            binding.folderAudioNumber.beVisibleIf(line.isNotEmpty())
        }

        private fun bindStatus(uri: String) {
            val context = binding.root.context
            val (textRes, colorRes) = when (statuses[uri] ?: SEND_NOT_SENT) {
                SEND_SENDING -> R.string.call_file_sending to R.color.badge_sending
                SEND_SENT -> R.string.call_file_sent to R.color.badge_sent
                SEND_FAILED -> R.string.call_file_failed to R.color.badge_failed
                else -> 0 to 0
            }

            binding.folderAudioStatus.beVisibleIf(textRes != 0)
            if (textRes != 0) {
                binding.folderAudioStatus.setText(textRes)
                binding.folderAudioStatus.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(context, colorRes))
            }
        }
    }
}

private const val MS_PER_SECOND = 1000
private const val PROGRESS = "progress"
private const val SELECTED_ALPHA = 48
