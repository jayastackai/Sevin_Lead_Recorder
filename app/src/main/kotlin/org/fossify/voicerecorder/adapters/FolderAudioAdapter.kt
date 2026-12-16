package org.fossify.voicerecorder.adapters

import android.annotation.SuppressLint
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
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
    private var textColor = 0

    val selectedItems: List<FolderAudio> get() = items.filter { it.uri in selected }

    private val isAllSelected get() = items.isNotEmpty() && selected.size == items.size

    @SuppressLint("NotifyDataSetChanged")
    fun setItems(newItems: List<FolderAudio>, sentUris: Set<String>) {
        items = newItems
        val known = newItems.map { it.uri }.toSet()
        selected.retainAll(known)
        statuses.keys.retainAll(known)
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

    fun setStatus(uri: String, status: Int) {
        statuses[uri] = status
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
            binding.folderAudioStatus.setTextColor(textColor)
            binding.folderAudioStatus.text = when (statuses[file.uri] ?: SEND_NOT_SENT) {
                SEND_SENDING -> context.getString(R.string.call_file_sending)
                SEND_SENT -> context.getString(R.string.call_file_sent)
                SEND_FAILED -> context.getString(R.string.call_file_failed)
                else -> ""
            }

            binding.folderAudioHolder.setOnClickListener {
                if (!selected.remove(file.uri)) {
                    selected.add(file.uri)
                }
                notifyItemChanged(bindingAdapterPosition)
                onSelectionChanged()
            }
        }
    }
}
