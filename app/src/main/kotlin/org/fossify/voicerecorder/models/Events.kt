package org.fossify.voicerecorder.models

import android.net.Uri
import org.fossify.voicerecorder.helpers.NO_LEAD_ID

class Events {
    class RecordingDuration internal constructor(val duration: Int)
    class RecordingStatus internal constructor(val status: Int)
    class RecordingAmplitude internal constructor(val amplitude: Int)
    class RecordingCompleted internal constructor()
    class RecordingTrashUpdated internal constructor()
    class RecordingSaved internal constructor(
        val uri: Uri?,
        val leadId: Long = NO_LEAD_ID,
        val duration: Int = 0
    )
    class ActiveLeadChanged internal constructor()
    class LeadSendStatusChanged internal constructor(val leadId: Long)
    class CrmQrScanned internal constructor(val text: String)
    class CrmConnectionChanged internal constructor()
    class CallFolderSelected internal constructor()
    class CallFilesSent internal constructor()
    class CardImageCaptured internal constructor(val uri: Uri, val backUri: Uri? = null)
}
