package org.fossify.voicerecorder.helpers

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.provider.MediaStore
import androidx.core.net.toUri
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.services.AutoSendJobService
import java.util.concurrent.TimeUnit

/**
 * Sends new recordings from the call folder to the CRM while the option is on. A job that fires when the
 * phone indexes new audio does the work without the app open, and a 15 minute job covers anything missed.
 */
object AutoSendHelper {
    const val JOB_TRIGGER = 7101
    const val JOB_PERIODIC = 7102
    private const val TRIGGER_DELAY_SECONDS = 10L
    private const val TRIGGER_MAX_DELAY_SECONDS = 60L
    private const val PERIODIC_MINUTES = 15L
    private const val SETTLE_SECONDS = 15L
    private const val HTTP_BAD_REQUEST = 400
    private const val HTTP_TOO_LARGE = 413
    private val lock = Any()

    /** True when the CRM and a folder are set up, which automatic sending needs. */
    fun canRun(context: Context): Boolean {
        val config = context.config
        return config.isWebhookConfigured && CallFolderHelper.fromConfig(context, config.callFolderUri) != null
    }

    /** Turns the jobs on or off to match the setting. */
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (context.config.autoSendRecordings) {
            scheduleTrigger(context, scheduler)
            if (scheduler.getPendingJob(JOB_PERIODIC) == null) {
                scheduler.schedule(
                    JobInfo.Builder(JOB_PERIODIC, component(context))
                        .setPeriodic(TimeUnit.MINUTES.toMillis(PERIODIC_MINUTES))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build()
                )
            }
        } else {
            scheduler.cancel(JOB_TRIGGER)
            scheduler.cancel(JOB_PERIODIC)
        }
    }

    /** The trigger job runs once per change, so it has to be scheduled again after each run. */
    fun scheduleTrigger(
        context: Context,
        scheduler: JobScheduler = context.getSystemService(JobScheduler::class.java)
    ) {
        if (!context.config.autoSendRecordings) {
            return
        }

        val uri = JobInfo.TriggerContentUri(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
        )
        scheduler.schedule(
            JobInfo.Builder(JOB_TRIGGER, component(context))
                .addTriggerContentUri(uri)
                .setTriggerContentUpdateDelay(TimeUnit.SECONDS.toMillis(TRIGGER_DELAY_SECONDS))
                .setTriggerContentMaxDelay(TimeUnit.SECONDS.toMillis(TRIGGER_MAX_DELAY_SECONDS))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
        )
    }

    /** Called when the app opens: keeps the jobs armed and sends anything that arrived meanwhile. */
    fun onAppOpened(context: Context) {
        val appContext = context.applicationContext
        if (appContext.config.autoSendRecordings) {
            schedule(appContext)
            ensureBackgroundThread { sweep(appContext) }
        }
    }

    private fun component(context: Context) = ComponentName(context, AutoSendJobService::class.java)

    /** Sends every new, settled recording that was not sent yet. Must run off the main thread. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun sweep(context: Context) {
        synchronized(lock) {
            val config = context.config
            val treeUri = CallFolderHelper.fromConfig(context, config.callFolderUri)
            if (!config.autoSendRecordings || !config.isWebhookConfigured || treeUri == null) {
                return
            }

            val settledBefore = System.currentTimeMillis() - TimeUnit.SECONDS.toMillis(SETTLE_SECONDS)
            val pending = CallFolderHelper.listAudio(context, treeUri).orEmpty().filter {
                it.lastModified in (config.autoSendSince + 1)..settledBefore && it.size > 0 &&
                    it.uri !in config.sentCallFiles && it.uri !in config.skippedCallFiles
            }.sortedBy { it.lastModified }

            for (file in pending) {
                if (!sendOne(context, file.uri, file.name, file.size)) {
                    break
                }
            }
        }
    }

    /** Returns false if sending should stop for now, for example when the CRM is unreachable. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun sendOne(context: Context, uri: String, name: String, size: Long): Boolean {
        val config = context.config
        if (WebhookUploader.validateFile(context, name, size) != null) {
            config.skippedCallFiles = config.skippedCallFiles + uri
            return true
        }

        return try {
            WebhookUploader.sendNow(context, uri.toUri(), name)
            config.sentCallFiles = config.sentCallFiles + uri
            true
        } catch (e: WebhookHttpException) {
            val fileProblem = e.status == HTTP_BAD_REQUEST || e.status == HTTP_TOO_LARGE
            if (fileProblem) {
                config.skippedCallFiles = config.skippedCallFiles + uri
            }
            fileProblem
        } catch (e: Exception) {
            false
        }
    }
}
