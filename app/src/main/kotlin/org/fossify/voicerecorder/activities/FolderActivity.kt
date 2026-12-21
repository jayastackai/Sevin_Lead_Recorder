package org.fossify.voicerecorder.activities

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import org.fossify.voicerecorder.databinding.ActivityFolderBinding

/** Hosts the call recordings list, opened from the three-dot menu of the main screen. */
class FolderActivity : SimpleActivity() {
    override var isSearchBarEnabled = true

    private lateinit var binding: ActivityFolderBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFolderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupEdgeToEdge(padBottomSystem = listOf(binding.folderContent))

        binding.folderMenu.setupMenu()
        binding.folderMenu.toggleHideOnScroll(false)
        binding.folderMenu.onSearchTextChangedListener = { text ->
            binding.folderPage.root.onSearchTextChanged(text)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.folderMenu.isSearchOpen) {
                    binding.folderMenu.closeSearch()
                } else if (!binding.folderPage.root.onBackPressed()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        binding.folderMenu.updateColors()
        binding.folderPage.root.onResume()
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.folderPage.root.onDestroy()
    }
}
