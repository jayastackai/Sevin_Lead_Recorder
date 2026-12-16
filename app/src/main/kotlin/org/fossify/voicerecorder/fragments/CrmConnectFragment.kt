package org.fossify.voicerecorder.fragments

import android.content.Context
import android.util.AttributeSet
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setDebouncedClickListener
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.value
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.FragmentCrmConnectBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.WebhookUploader

/**
 * CRM connect tab: the user pastes the CRM webhook URL and Integration Token and enters the agent's Unique ID.
 * Recordings from the Folder tab are sent there.
 */
class CrmConnectFragment(context: Context, attributeSet: AttributeSet) :
    MyViewPagerFragment(context, attributeSet) {

    private lateinit var binding: FragmentCrmConnectBinding

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentCrmConnectBinding.bind(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        binding.webhookSave.setDebouncedClickListener { save() }
        binding.webhookClear.setDebouncedClickListener { clear() }
        setupColors()
        showSaved()
    }

    override fun onResume() {
        setupColors()
    }

    override fun onDestroy() = Unit

    private fun setupColors() {
        val textColor = context.getProperTextColor()
        binding.crmTitle.setTextColor(textColor)
        binding.crmDescription.setTextColor(textColor)
        binding.webhookStatus.setTextColor(textColor)
        binding.webhookSave.setBackgroundColor(context.getProperPrimaryColor())
        binding.webhookClear.setTextColor(textColor)
    }

    /** Fills the fields from the saved values. The token is never shown again, only its saved state. */
    private fun showSaved() {
        val config = context.config
        binding.webhookUrl.setText(config.webhookUrl)
        binding.webhookAgentId.setText(config.webhookAgentId)
        binding.webhookToken.setText("")
        val hasToken = config.webhookToken.isNotEmpty()
        binding.webhookTokenLayout.hint = context.getString(
            if (hasToken) R.string.webhook_token_saved else R.string.webhook_token
        )
        binding.webhookStatus.setText(
            if (config.isWebhookConfigured) R.string.webhook_ready else R.string.webhook_not_set
        )
    }

    private fun save() {
        val config = context.config
        val url = WebhookUploader.normalizeUrl(binding.webhookUrl.value)
        val token = WebhookUploader.normalizeToken(binding.webhookToken.value).ifEmpty { config.webhookToken }
        val agentId = binding.webhookAgentId.value.trim()

        binding.webhookUrlLayout.error = errorIf(url == null, R.string.webhook_url_invalid)
        binding.webhookTokenLayout.error = errorIf(token.isEmpty(), R.string.webhook_token_missing)
        binding.webhookAgentLayout.error = errorIf(agentId.isEmpty(), R.string.webhook_agent_missing)
        if (url == null || token.isEmpty() || agentId.isEmpty()) {
            return
        }

        config.webhookUrl = url
        config.webhookToken = token
        config.webhookAgentId = agentId
        showSaved()
        context.toast(R.string.webhook_saved)
    }

    private fun errorIf(failed: Boolean, messageRes: Int) = if (failed) context.getString(messageRes) else null

    private fun clear() {
        context.config.clearWebhook()
        listOf(binding.webhookUrlLayout, binding.webhookTokenLayout, binding.webhookAgentLayout)
            .forEach { it.error = null }
        showSaved()
        context.toast(R.string.webhook_cleared)
    }
}
