package org.fossify.voicerecorder.fragments

import android.content.Context
import android.content.res.ColorStateList
import android.net.Uri
import android.util.AttributeSet
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setDebouncedClickListener
import org.fossify.commons.extensions.value
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.FragmentCrmConnectBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.WebhookUploader

/**
 * CRM connect tab: the user pastes the CRM webhook URL and Integration Token.
 * Recordings from the Folder tab are sent there.
 */
@Suppress("TooManyFunctions")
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
        binding.crmDisconnect.setDebouncedClickListener { clear() }
        binding.crmEdit.setDebouncedClickListener { showForm(true) }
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
        binding.crmConnectedTitle.setTextColor(textColor)
        binding.crmConnectedInfo.setTextColor(textColor)
        binding.crmEdit.setTextColor(textColor)
        binding.crmDisconnect.setTextColor(textColor)
        setupInputColors(textColor)
    }

    /** The fields use dark text and a dark gray hint, so they stay readable on the light background. */
    private fun setupInputColors(textColor: Int) {
        val hintColor = ColorStateList.valueOf(HINT_COLOR)
        listOf(binding.webhookUrl, binding.webhookToken).forEach {
            it.setTextColor(textColor)
            it.setHintTextColor(hintColor)
        }
        listOf(binding.webhookUrlLayout, binding.webhookTokenLayout).forEach {
            it.defaultHintTextColor = hintColor
            it.hintTextColor = hintColor
            it.placeholderTextColor = hintColor
        }
    }

    /** Fills the fields from the saved values. The token is never shown again, only its saved state. */
    private fun showSaved() {
        val config = context.config
        binding.webhookUrl.setText(config.webhookUrl)
        binding.webhookToken.setText("")
        val hasToken = config.webhookToken.isNotEmpty()
        binding.webhookTokenLayout.hint = context.getString(
            if (hasToken) R.string.webhook_token_saved else R.string.webhook_token
        )
        binding.webhookStatus.setText(
            if (config.isWebhookConfigured) R.string.webhook_ready else R.string.webhook_not_set
        )
        val host = Uri.parse(config.webhookUrl).host.orEmpty()
        binding.crmConnectedInfo.text = if (config.loginUniqueId.isEmpty()) {
            context.getString(R.string.webhook_connected_no_unique_id, host)
        } else {
            context.getString(R.string.webhook_connected_info, host, config.loginUniqueId)
        }
        showForm(!config.isWebhookConfigured)
    }

    /** The form is for connecting or editing. Once connected, a card says so instead. */
    private fun showForm(show: Boolean) {
        binding.crmForm.beVisibleIf(show)
        binding.crmConnectedCard.beVisibleIf(!show)
    }

    private fun save() {
        val config = context.config
        val url = WebhookUploader.normalizeUrl(binding.webhookUrl.value)
        val token = WebhookUploader.normalizeToken(binding.webhookToken.value).ifEmpty { config.webhookToken }

        binding.webhookUrlLayout.error = errorIf(url == null, R.string.webhook_url_invalid)
        binding.webhookTokenLayout.error = errorIf(token.isEmpty(), R.string.webhook_token_missing)
        if (url == null || token.isEmpty()) {
            return
        }

        config.webhookUrl = url
        config.webhookToken = token
        showSaved()
    }

    private fun errorIf(failed: Boolean, messageRes: Int) = if (failed) context.getString(messageRes) else null

    private fun clear() {
        context.config.clearWebhook()
        listOf(binding.webhookUrlLayout, binding.webhookTokenLayout)
            .forEach { it.error = null }
        showSaved()
    }
}

private const val HINT_COLOR = 0xFF475569.toInt()
