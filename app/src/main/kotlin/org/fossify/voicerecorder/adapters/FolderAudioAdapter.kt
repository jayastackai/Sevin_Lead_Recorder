package org.fossify.voicerecorder.adapters

import android.annotation.SuppressLint
import android.text.format.DateUtils
import android.content.res.ColorStateList
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.ItemFolderAudioBinding
import org.fossify.voicerecorder.helpers.SEND_FAILED
import org.fossify.voicerecorder.helpers.SEND_NOT_SENT
import org.fossify.voicerecorder.helpers.SEND_SENDING
import org.fossify.voicerecorder.helpers.SEND_SENT
import org.fossify.voicerecorder.models.FolderAudio

/** Lists the audio files of the call recordings folder, with a checkbox and the CRM send state of each. */
class FolderAudioAdapter(
    private val onSelectionChanged: () -> Unit
) : RecyclerView.Adapter<FolderAudioAdapter.ViewHolder>() {

    private var items: List<FolderAudio> = emptyList()
    private val selected = LinkedHashSet<String>()
    private val statuses = HashMap<String, Int>()
    private val messages = HashMap<String, String>()
    private var textColor = 0

    val selectedItems: List<FolderAudio> get() = items.filter { it.uri in selected }

    private val isAllSelected get() = items.isNotEmpty() && selected.size == items.size

    @SuppressLint("NotifyDataSetChanged")
    fun setItems(newItems: List<FolderAudio>, sentUris: Set<String>) {
        items = newItems
        val known = newItems.map { it.uri }.toSet()
        selected.retainAll(known)
        statuses.keys.retainAll(known)
        messages.keys.retainAll(known)
        sentUris.filter { it in known }.forEach { statuses.putIfAbsent(it, SEND_SENT) }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateTextColor(color: Int) {
        textColor = color
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun toggleSelectAll() {
        if (isAllSelected) selected.clear() else selected.addAll(items.map { it.uri })
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun setStatus(uri: String, status: Int, message: String? = null) {
        statuses[uri] = status
        if (message.isNullOrEmpty()) messages.remove(uri) else messages[uri] = message
        val index = items.indexOfFirst { it.uri == uri }
        if (index != -1) {
            notifyItemChanged(index)
        }
    }

    fun deselect(uri: String) {
        selected.remove(uri)
        val index = items.indexOfFirst { it.uri == uri }
        if (index != -1) {
            notifyItemChanged(index)
        }
        onSelectionChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        ViewHolder(ItemFolderAudioBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(items[position])

    override fun getItemCount() = items.size

    inner class ViewHolder(private val binding: ItemFolderAudioBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(file: FolderAudio) {
            val context = binding.root.context
            binding.folderAudioName.text = file.name
            val date = DateUtils.formatDateTime(
                context,
                file.lastModified,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
            )
            binding.folderAudioInfo.text = "$date · ${Formatter.formatShortFileSize(context, file.size)}"
            binding.folderAudioCheck.isChecked = file.uri in selected
            binding.folderAudioName.setTextColor(textColor)
            binding.folderAudioInfo.setTextColor(textColor)
            bindStatus(file.uri)
            binding.folderAudioMessage.text = messages[file.uri].orEmpty()
            binding.folderAudioMessage.beVisibleIf(messages.containsKey(file.uri))

            binding.folderAudioHolder.setOnClickListener {
                if (!selected.remove(file.uri)) {
                    selected.add(file.uri)
                }
                notifyItemChanged(bindingAdapterPosition)
                onSelectionChanged()
            }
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
