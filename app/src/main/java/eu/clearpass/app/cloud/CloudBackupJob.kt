package eu.clearpass.app.cloud

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import eu.clearpass.app.ClearPassApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Backs up once there is a network, also when the app has long been closed or the vault is locked. */
class CloudBackupJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as ClearPassApp
        work = app.services.scope.launch {
            val results = app.services.cloud.save()
            jobFinished(params, SaveResult.FAILED in results.values)
        }
        return true
    }

    /** True: Android tries again later. A change that replaces this job brings its own. */
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    companion object {
        private const val ID = 1

        /** Several changes in a row become one backup. */
        private const val WAIT_MILLIS = 60_000L
        private const val RETRY_MILLIS = 10 * 60_000L

        private fun scheduler(context: Context) = context.getSystemService(JobScheduler::class.java)

        fun schedule(context: Context) {
            val job = JobInfo.Builder(ID, ComponentName(context, CloudBackupJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(WAIT_MILLIS)
                .setBackoffCriteria(RETRY_MILLIS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true)
                .build()
            scheduler(context).schedule(job)
        }

        fun cancel(context: Context) = scheduler(context).cancel(ID)
    }
}
