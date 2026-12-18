package org.fossify.voicerecorder.activities

import android.os.Bundle
import org.fossify.voicerecorder.databinding.ActivityCrmConnectBinding

/** Hosts the CRM connect page, opened from the three-dot menu of the main screen. */
class CrmConnectActivity : SimpleActivity() {
    private lateinit var binding: ActivityCrmConnectBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCrmConnectBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupEdgeToEdge(padTopSystem = listOf(binding.crmContent), padBottomImeAndSystem = listOf(binding.crmContent))
    }

    override fun onResume() {
        super.onResume()
        binding.crmPage.root.onResume()
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.crmPage.root.onDestroy()
    }
}
