package org.fossify.voicerecorder.fragments

import android.content.Context
import android.net.Uri
import android.util.AttributeSet
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.widget.doAfterTextChanged
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setDebouncedClickListener
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.adapters.FolderAudioAdapter
import org.fossify.voicerecorder.databinding.FragmentFolderBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.CallFolderHelper
import org.fossify.voicerecorder.helpers.CallMeta
import org.fossify.voicerecorder.helpers.CallRecordingInfo
import org.fossify.voicerecorder.helpers.FolderAudioPlayer
import org.fossify.voicerecorder.helpers.WebhookUploader
import org.fossify.voicerecorder.helpers.SEND_FAILED
import org.fossify.voicerecorder.helpers.SEND_SENDING
import org.fossify.voicerecorder.helpers.SEND_SENT
import org.fossify.voicerecorder.models.Events
import org.fossify.voicerecorder.models.FolderAudio
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

/**
 * Folder tab: lists the audio files of the folder the user chose in Settings, where the phone's call recorder
 * saves its files. Only the audio files in it are listed, and the selected ones are sent to the CRM.
 */
@Suppress("TooManyFunctions")
class FolderFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment(context, attributeSet) {

    private lateinit var binding: FragmentFolderBinding
    private val adapter: FolderAudioAdapter = FolderAudioAdapter(
        ::updateSelectionState,
        { player.toggle(it.uri) },
        { player.isPlaying(it) },
        { player.positionOf(it) },
        { uri, positionMs -> player.seekTo(uri, positionMs) }
    )
    private val progressTicker: Runnable = object : Runnable {
        override fun run() {
            player.currentUri?.let { uri ->
                adapter.updateProgress(uri)
                postDelayed(this, PROGRESS_INTERVAL_MS)
            }
        }
    }
    private val player: FolderAudioPlayer = FolderAudioPlayer(
        context,
        onChanged = {
            adapter.refreshPlayback()
            removeCallbacks(progressTicker)
            if (player.currentUri != null) post(progressTicker)
        },
        onError = { context.toast(R.string.call_folder_play_error) }
    )
    private var bus: EventBus? = null
    private var allFiles: List<FolderAudio> = emptyList()
    private var searchQuery = ""
    private val sendQueue = ArrayDeque<FolderAudio>()
    private var isSending = false

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentFolderBinding.bind(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        bus = EventBus.getDefault().also {
            if (!it.isRegistered(this)) {
                it.register(this)
            }
        }
        binding.folderList.adapter = adapter
        binding.folderSelectAll.setDebouncedClickListener { adapter.toggleSelectAll() }
        binding.folderCancel.setDebouncedClickListener { adapter.clearSelection() }
        binding.folderSearch.doAfterTextChanged { onSearchTextChanged(it?.toString().orEmpty().trim()) }
        binding.folderSend.setDebouncedClickListener { sendSelected() }
        setupColors()
        loadFolder()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(progressTicker)
        unregisterFromBus()
        super.onDetachedFromWindow()
    }

    override fun onResume() {
        setupColors()
        if (!isSending) {
            loadFolder()
        }
    }

    /** The first back press leaves selection mode. */
    override fun onBackPressed(): Boolean {
        if (!adapter.isSelecting) {
            return false
        }

        adapter.clearSelection()
        return true
    }

    override fun onPause() {
        player.stop()
    }

    override fun onDestroy() {
        player.stop()
        unregisterFromBus()
    }

    private fun unregisterFromBus() {
        bus?.takeIf { it.isRegistered(this) }?.unregister(this)
        bus = null
    }

    fun onSearchTextChanged(text: String) {
        searchQuery = text
        showFiles()
    }

    private fun setupColors() {
        val textColor = context.getProperTextColor()
        binding.folderPlaceholder.setTextColor(textColor)
        binding.folderSearch.setTextColor(textColor)
        binding.folderSearchIcon.setColorFilter(context.getProperPrimaryColor())
        binding.folderLoading.setIndicatorColor(context.getProperPrimaryColor())
        adapter.updateTextColor(textColor)
    }

    private fun loadFolder() {
        val treeUri = CallFolderHelper.fromConfig(context, context.config.callFolderUri)
        if (treeUri == null) {
            binding.folderLoading.hide()
            allFiles = emptyList()
            showPlaceholder(R.string.call_folder_pick_hint)
            showFiles()
            return
        }

        binding.folderLoading.show()
        ensureBackgroundThread {
            val files = CallFolderHelper.listAudio(context, treeUri)?.let { CallRecordingInfo.enrich(context, it) }
            post { onFilesLoaded(files) }
        }
    }

    private fun onFilesLoaded(files: List<FolderAudio>?) {
        binding.folderLoading.hide()
        allFiles = files.orEmpty()
        if (files == null) {
            showPlaceholder(R.string.call_folder_unreadable)
        } else if (files.isEmpty()) {
            showPlaceholder(R.string.call_folder_no_audio)
        }

        showFiles()
    }

    private fun showPlaceholder(textRes: Int) {
        binding.folderPlaceholder.setText(textRes)
    }

    private fun showFiles() {
        val shown = allFiles.filter { 
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.number.contains(searchQuery) ||
                it.contactName.contains(searchQuery, ignoreCase = true)
        }
        adapter.setItems(shown, context.config.sentCallFiles)
        binding.folderPlaceholder.beVisibleIf(shown.isEmpty())
        binding.folderList.beVisibleIf(shown.isNotEmpty())
    }

    private fun updateSelectionState() {
        if (!::binding.isInitialized) {
            return
        }

        binding.folderFooter.beVisibleIf(adapter.isSelecting)
        val count = adapter.selectedItems.size
        binding.folderSend.text = context.getString(R.string.send_to_crm_count, count)
        binding.folderSend.isEnabled = count > 0 && !isSending
        binding.folderSelectAll.isEnabled = adapter.itemCount > 0
    }

    private fun sendSelected() {
        if (isSending) {
            return
        }

        if (!context.config.isWebhookConfigured) {
            adapter.selectedItems.forEach { adapter.setStatus(it.uri, SEND_FAILED) }
            return
        }

        sendQueue.clear()
        sendQueue.addAll(adapter.selectedItems)
        isSending = true
        updateSelectionState()
        sendNext()
    }

    private fun sendNext() {
        val file = sendQueue.removeFirstOrNull()
        if (file == null) {
            isSending = false
            updateSelectionState()
            return
        }

        val problem = WebhookUploader.validateFile(context, file.name, file.size)
        if (problem != null) {
            adapter.setStatus(file.uri, SEND_FAILED)
            sendNext()
            return
        }

        adapter.setStatus(file.uri, SEND_SENDING)
        WebhookUploader.send(
            context,
            file.uri.toUri(),
            file.name,
            CallMeta(file.number, file.contactName)
        ) { result ->
            if (result.isSuccess) {
                context.config.sentCallFiles = context.config.sentCallFiles + file.uri
                adapter.deselect(file.uri)
            }

            result.exceptionOrNull()?.let {
                Log.e(TAG, "Sending ${file.name} to the CRM failed", it)
                context.toast(it.message ?: it.javaClass.simpleName, Toast.LENGTH_LONG)
            }

            adapter.setStatus(file.uri, if (result.isSuccess) SEND_SENT else SEND_FAILED)
            sendNext()
        }
    }

    @Suppress("unused")
    @Subscribe(threadMode = ThreadMode.MAIN)
    fun callFolderSelected(@Suppress("UNUSED_PARAMETER") event: Events.CallFolderSelected) {
        loadFolder()
    }

    @Suppress("unused")
    @Subscribe(threadMode = ThreadMode.MAIN)
    fun callFilesSent(@Suppress("UNUSED_PARAMETER") event: Events.CallFilesSent) {
        if (!isSending) {
            showFiles()
        }
    }
}

private const val PROGRESS_INTERVAL_MS = 300L
private const val TAG = "FolderFragment"
