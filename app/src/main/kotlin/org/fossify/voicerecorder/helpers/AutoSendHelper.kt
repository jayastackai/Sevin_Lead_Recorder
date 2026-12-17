package org.fossify.voicerecorder.helpers

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.net.toUri
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.models.Events
import org.fossify.voicerecorder.services.AutoSendJobService
import org.greenrobot.eventbus.EventBus
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * Sends new recordings from the call folder to the CRM while the option is on. A job that fires when the
 * phone indexes new audio does the work without the app open, and a 15 minute job covers anything missed.
 * While the app is open the folder is also checked every 15 seconds.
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
    private const val POLL_SECONDS = 15L
    private val lock = ReentrantLock()
    private val handler = Handler(Looper.getMainLooper())
    private var poller: Runnable? = null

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

    /** Called when the option is turned on: sends the recordings already in the folder and keeps watching. */
    fun onTurnedOn(context: Context) {
        context.config.autoSendSince = 0L
        onAppOpened(context)
    }

    /** Called when the app is shown: keeps the jobs armed, sends anything waiting and checks every 15 seconds. */
    fun onAppOpened(context: Context) {
        val appContext = context.applicationContext
        if (!appContext.config.autoSendRecordings) {
            return
        }

        schedule(appContext)
        stopWatching()
        val task = object : Runnable {
            override fun run() {
                ensureBackgroundThread { sweep(appContext) }
                handler.postDelayed(this, TimeUnit.SECONDS.toMillis(POLL_SECONDS))
            }
        }
        poller = task
        handler.post(task)
    }

    /** Called when the app is hidden. The background jobs keep working. */
    fun stopWatching() {
        poller?.let { handler.removeCallbacks(it) }
        poller = null
    }

    private fun component(context: Context) = ComponentName(context, AutoSendJobService::class.java)

    /** Sends every new, settled recording that was not sent yet. Must run off the main thread. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun sweep(context: Context) {
        // a run already in progress covers everything, so a second one is not needed
        if (!lock.tryLock()) {
            return
        }

        try {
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
        } finally {
            lock.unlock()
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
            EventBus.getDefault().post(Events.CallFilesSent())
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
