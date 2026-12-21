package org.fossify.voicerecorder.helpers

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaRecorder
import androidx.core.content.edit
import org.fossify.commons.helpers.BaseConfig
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.extensions.getDefaultRecordingsFolder

class Config(context: Context) : BaseConfig(context) {
    companion object {
        fun newInstance(context: Context) = Config(context)
    }

    var saveRecordingsFolder: String
        get() = prefs.getString(SAVE_RECORDINGS, context.getDefaultRecordingsFolder())!!
        set(saveRecordingsFolder) = prefs.edit().putString(SAVE_RECORDINGS, saveRecordingsFolder)
            .apply()

    var extension: Int
        get() = prefs.getInt(EXTENSION, EXTENSION_M4A)
        set(extension) = prefs.edit().putInt(EXTENSION, extension).apply()

    var microphoneMode: Int
        get() = prefs.getInt(MICROPHONE_MODE, MediaRecorder.AudioSource.DEFAULT)
        set(audioSource) = prefs.edit { putInt(MICROPHONE_MODE, audioSource) }

    fun getMicrophoneModeText(mode: Int) = context.getString(
        when (mode) {
            MediaRecorder.AudioSource.CAMCORDER -> R.string.microphone_mode_camcorder
            MediaRecorder.AudioSource.VOICE_COMMUNICATION -> R.string.microphone_mode_voice_communication
            MediaRecorder.AudioSource.VOICE_PERFORMANCE -> R.string.microphone_mode_voice_performance
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> R.string.microphone_mode_voice_recognition
            MediaRecorder.AudioSource.UNPROCESSED -> R.string.microphone_mode_unprocessed
            else -> org.fossify.commons.R.string.system_default
        }
    )

    var bitrate: Int
        get() = prefs.getInt(BITRATE, DEFAULT_BITRATE)
        set(bitrate) = prefs.edit().putInt(BITRATE, bitrate).apply()

    var samplingRate: Int
        get() = prefs.getInt(SAMPLING_RATE, DEFAULT_SAMPLING_RATE)
        set(samplingRate) = prefs.edit().putInt(SAMPLING_RATE, samplingRate).apply()

    var recordAfterLaunch: Boolean
        get() = prefs.getBoolean(RECORD_AFTER_LAUNCH, false)
        set(recordAfterLaunch) = prefs.edit().putBoolean(RECORD_AFTER_LAUNCH, recordAfterLaunch)
            .apply()

    fun getExtensionText() = context.getString(
        when (extension) {
            EXTENSION_M4A -> R.string.m4a
            EXTENSION_OGG -> R.string.ogg_opus
            else -> R.string.mp3_experimental
        }
    )

    fun getExtension() = context.getString(
        when (extension) {
            EXTENSION_M4A -> R.string.m4a
            EXTENSION_OGG -> R.string.ogg
            else -> R.string.mp3
        }
    )

    @SuppressLint("InlinedApi")
    fun getOutputFormat() = when (extension) {
        EXTENSION_OGG -> MediaRecorder.OutputFormat.OGG
        else -> MediaRecorder.OutputFormat.MPEG_4
    }

    @SuppressLint("InlinedApi")
    fun getAudioEncoder() = when (extension) {
        EXTENSION_OGG -> MediaRecorder.AudioEncoder.OPUS
        else -> MediaRecorder.AudioEncoder.AAC
    }

    var useRecycleBin: Boolean
        get() = prefs.getBoolean(USE_RECYCLE_BIN, true)
        set(useRecycleBin) = prefs.edit().putBoolean(USE_RECYCLE_BIN, useRecycleBin).apply()

    var lastRecycleBinCheck: Long
        get() = prefs.getLong(LAST_RECYCLE_BIN_CHECK, 0L)
        set(lastRecycleBinCheck) = prefs.edit().putLong(LAST_RECYCLE_BIN_CHECK, lastRecycleBinCheck)
            .apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean(KEEP_SCREEN_ON, true)
        set(keepScreenOn) = prefs.edit().putBoolean(KEEP_SCREEN_ON, keepScreenOn).apply()

    var noiseReduction: Boolean
        get() = prefs.getBoolean(NOISE_REDUCTION, false)
        set(noiseReduction) = prefs.edit { putBoolean(NOISE_REDUCTION, noiseReduction) }

    var autoSendLeadAudio: Boolean
        get() = prefs.getBoolean(AUTO_SEND_LEAD_AUDIO, false)
        set(autoSendLeadAudio) = prefs.edit { putBoolean(AUTO_SEND_LEAD_AUDIO, autoSendLeadAudio) }

    /** The Audit AI session cookies. They are stored encrypted and never written to plain preferences. */
    var conversaCookies: String
        get() = SecureStore.decrypt(prefs.getString(CONVERSA_COOKIES_ENCRYPTED, "")!!).orEmpty()
        set(conversaCookies) = prefs.edit {
            putString(
                CONVERSA_COOKIES_ENCRYPTED,
                if (conversaCookies.isEmpty()) "" else SecureStore.encrypt(conversaCookies)
            )
        }

    /** The Audit AI server address, for example a local server shared through ngrok. */
    var conversaOrigin: String
        get() = prefs.getString(CONVERSA_ORIGIN, ConversaApi.DEFAULT_ORIGIN)!!
        set(conversaOrigin) = prefs.edit { putString(CONVERSA_ORIGIN, conversaOrigin) }

    /** The signed-in user as JSON, stored encrypted. */
    var conversaUser: String
        get() = SecureStore.decrypt(prefs.getString(CONVERSA_USER_ENCRYPTED, "")!!).orEmpty()
        set(conversaUser) = prefs.edit {
            putString(CONVERSA_USER_ENCRYPTED, if (conversaUser.isEmpty()) "" else SecureStore.encrypt(conversaUser))
        }

    val isLoggedIn: Boolean
        get() = conversaCookies.isNotEmpty() && conversaUser.isNotEmpty()

    fun clearSession() {
        prefs.edit {
            remove(CONVERSA_COOKIES_ENCRYPTED)
            remove(CONVERSA_USER_ENCRYPTED)
        }
    }

    /** The CRM webhook address: POST /api/integration/crm/webhook/{orgId}. */
    var webhookUrl: String
        get() = prefs.getString(WEBHOOK_URL, "")!!
        set(webhookUrl) = prefs.edit { putString(WEBHOOK_URL, webhookUrl) }

    /** The webhook Integration Token. It is stored encrypted and never written to plain preferences. */
    var webhookToken: String
        get() = SecureStore.decrypt(prefs.getString(WEBHOOK_TOKEN_ENCRYPTED, "")!!).orEmpty()
        set(webhookToken) = prefs.edit {
            putString(WEBHOOK_TOKEN_ENCRYPTED, if (webhookToken.isEmpty()) "" else SecureStore.encrypt(webhookToken))
        }

    var webhookUniqueId: String
        get() = prefs.getString(WEBHOOK_UNIQUE_ID, "")!!
        set(webhookUniqueId) = prefs.edit { putString(WEBHOOK_UNIQUE_ID, webhookUniqueId) }

    /** The Unique ID of the signed-in agent, from the login details. Empty when the platform did not give one. */
    val loginUniqueId: String
        get() = ConversaUser.fromJson(conversaUser)?.uniqueId.orEmpty()

    /** The Unique ID sent with recordings: the signed-in agent's own, else the one typed in CRM connect. */
    val effectiveUniqueId: String
        get() = loginUniqueId.ifEmpty { webhookUniqueId }

    val isWebhookConfigured: Boolean
        get() = webhookUrl.isNotEmpty() && webhookToken.isNotEmpty() && effectiveUniqueId.isNotEmpty()

    fun clearWebhook() {
        prefs.edit {
            remove(WEBHOOK_URL)
            remove(WEBHOOK_TOKEN_ENCRYPTED)
            remove(WEBHOOK_UNIQUE_ID)
        }
    }

    var crmApiUrl: String
        get() = prefs.getString(CRM_API_URL, "")!!
        set(crmApiUrl) = prefs.edit { putString(CRM_API_URL, crmApiUrl) }

    /** The CRM access token. It is stored encrypted and never written to plain preferences. */
    var crmToken: String
        get() = SecureStore.decrypt(prefs.getString(CRM_TOKEN_ENCRYPTED, "")!!).orEmpty()
        set(crmToken) = prefs.edit {
            putString(CRM_TOKEN_ENCRYPTED, if (crmToken.isEmpty()) "" else SecureStore.encrypt(crmToken))
        }

    var crmWorkspace: String
        get() = prefs.getString(CRM_WORKSPACE, "")!!
        set(crmWorkspace) = prefs.edit { putString(CRM_WORKSPACE, crmWorkspace) }

    var crmUserName: String
        get() = prefs.getString(CRM_USER_NAME, "")!!
        set(crmUserName) = prefs.edit { putString(CRM_USER_NAME, crmUserName) }

    var crmUserEmail: String
        get() = prefs.getString(CRM_USER_EMAIL, "")!!
        set(crmUserEmail) = prefs.edit { putString(CRM_USER_EMAIL, crmUserEmail) }

    var crmExpiresAt: String
        get() = prefs.getString(CRM_EXPIRES_AT, "")!!
        set(crmExpiresAt) = prefs.edit { putString(CRM_EXPIRES_AT, crmExpiresAt) }

    val isCrmConnected: Boolean
        get() = crmApiUrl.isNotEmpty() && crmToken.isNotEmpty()

    fun clearCrmConnection() {
        prefs.edit {
            remove(CRM_API_URL)
            remove(CRM_TOKEN_ENCRYPTED)
            remove(CRM_WORKSPACE)
            remove(CRM_USER_NAME)
            remove(CRM_USER_EMAIL)
            remove(CRM_EXPIRES_AT)
        }
    }

    var wasMicModeWarningShown: Boolean
        get() = prefs.getBoolean(WAS_MIC_MODE_WARNING_SHOWN, false)
        set(wasMicModeWarningShown) = prefs.edit {
            putBoolean(WAS_MIC_MODE_WARNING_SHOWN, wasMicModeWarningShown)
        }

    var filenamePattern: String
        get() = prefs.getString(FILENAME_PATTERN, DEFAULT_FILENAME_PATTERN)!!
        set(filenamePattern) = prefs.edit { putString(FILENAME_PATTERN, filenamePattern) }

    var uploadApiUrl: String
        get() = prefs.getString(UPLOAD_API_URL, "")!!
        set(uploadApiUrl) = prefs.edit { putString(UPLOAD_API_URL, uploadApiUrl) }

    /** The tree URI of the folder that holds the phone's call recordings, or empty if none is chosen. */
    var callFolderUri: String
        get() = prefs.getString(CALL_FOLDER_URI, "")!!
        set(callFolderUri) = prefs.edit { putString(CALL_FOLDER_URI, callFolderUri) }

    /** When on, new recordings in the call folder are sent to the CRM without opening the app. */
    var autoSendRecordings: Boolean
        get() = prefs.getBoolean(AUTO_SEND_RECORDINGS, false)
        set(autoSendRecordings) = prefs.edit { putBoolean(AUTO_SEND_RECORDINGS, autoSendRecordings) }

    /** Only recordings changed after this time (ms) are sent automatically, so old ones are never sent in bulk. */
    var autoSendSince: Long
        get() = prefs.getLong(AUTO_SEND_SINCE, 0L)
        set(autoSendSince) = prefs.edit { putLong(AUTO_SEND_SINCE, autoSendSince) }

    /** Recordings the CRM refused for good (wrong type or size), so automatic sending does not retry them. */
    var skippedCallFiles: Set<String>
        get() = prefs.getStringSet(SKIPPED_CALL_FILES, emptySet())!!.toSet()
        set(skippedCallFiles) = prefs.edit { putStringSet(SKIPPED_CALL_FILES, skippedCallFiles) }

    /** Document URIs of call recordings that were already sent to the CRM. */
    var sentCallFiles: Set<String>
        get() = prefs.getStringSet(SENT_CALL_FILES, emptySet())!!.toSet()
        set(sentCallFiles) = prefs.edit { putStringSet(SENT_CALL_FILES, sentCallFiles) }

    var leadsJson: String
        get() = prefs.getString(LEADS, "[]")!!
        set(leadsJson) = prefs.edit { putString(LEADS, leadsJson) }

    var activeLeadId: Long
        get() = prefs.getLong(ACTIVE_LEAD_ID, NO_LEAD_ID)
        set(activeLeadId) = prefs.edit { putLong(ACTIVE_LEAD_ID, activeLeadId) }

    var profileName: String
        get() = prefs.getString(PROFILE_NAME, "")!!
        set(profileName) = prefs.edit { putString(PROFILE_NAME, profileName) }

    var profileTitle: String
        get() = prefs.getString(PROFILE_TITLE, "")!!
        set(profileTitle) = prefs.edit { putString(PROFILE_TITLE, profileTitle) }

    var profileCompany: String
        get() = prefs.getString(PROFILE_COMPANY, "")!!
        set(profileCompany) = prefs.edit { putString(PROFILE_COMPANY, profileCompany) }

    var profilePhone: String
        get() = prefs.getString(PROFILE_PHONE, "")!!
        set(profilePhone) = prefs.edit { putString(PROFILE_PHONE, profilePhone) }

    var profileEmail: String
        get() = prefs.getString(PROFILE_EMAIL, "")!!
        set(profileEmail) = prefs.edit { putString(PROFILE_EMAIL, profileEmail) }
}
