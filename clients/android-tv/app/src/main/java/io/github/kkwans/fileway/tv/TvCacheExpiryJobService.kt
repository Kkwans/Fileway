package io.github.kkwans.fileway.tv

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** A wakeup carries no cache keys or deletion authority. The process-wide
 * cache owner always rechecks current leases and the persisted deadline. */
internal object TvCacheExpiry {
    private const val ID = 7318101
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scheduled: Long? = null
    private var initialized = false
    private var running = false
    private var deadline: Long? = null

    @Synchronized fun schedule(app: Context, next: Long?) {
        deadline = next
        if (!running) scope.launch { reconcile(app) }
    }

    @Synchronized fun started() {
        running = true
        initialized = false
    }

    @Synchronized fun finished(app: Context, success: Boolean) {
        running = false
        if (success) scope.launch { reconcile(app) }
    }

    @Synchronized private fun reconcile(app: Context) {
        val next = deadline
        if (running || initialized && scheduled == next) return
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        // System quota restrictions must not interfere with opening a source.
        initialized = runCatching {
            if (next == null) {
                scheduler.cancel(ID)
                true
            } else {
                val job = JobInfo.Builder(ID, ComponentName(app, TvCacheExpiryJobService::class.java))
                    .setMinimumLatency((next - System.currentTimeMillis()).coerceAtLeast(1L))
                    .build()
                scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
            }
        }.getOrDefault(false)
        if (initialized) scheduled = next
    }
}

class TvCacheExpiryJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var inspection: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        TvCacheExpiry.started()
        inspection = scope.launch {
            val success = TvVideoCache.shared(applicationContext).inspectNow()
            inspection = null
            jobFinished(params, !success)
            TvCacheExpiry.finished(applicationContext, success)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        inspection?.cancel()
        inspection = null
        TvCacheExpiry.finished(applicationContext, false)
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
