package org.fossify.voicerecorder.services

import android.app.job.JobParameters
import android.app.job.JobService
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.voicerecorder.helpers.AutoSendHelper

/** Runs the automatic send of new call recordings when the phone indexes new audio, and every 15 minutes. */
class AutoSendJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val context = applicationContext
        ensureBackgroundThread {
            AutoSendHelper.sweep(context)
            // a content-triggered job fires once per change, so arm it again
            AutoSendHelper.scheduleTrigger(context)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
