package nz.atboard

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.concurrent.thread

/**
 * Runs [BoardWidgets.refresh] outside the widget's broadcast, so a slow network or location fix can't
 * hold up the next tap. The work starts at once; the job only keeps Android from freezing the app
 * or cutting its network before it is done.
 */
class RefreshJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            val running = work
            // No work: the process was killed in between, so do it here.
            runCatching { if (running != null) running.get() else BoardWidgets.refresh(this) }
            jobFinished(params, false)
        }
        return true
    }

    /** Replaced by a newer tap, or out of time; the alarm catches up. */
    override fun onStopJob(params: JobParameters) = false

    companion object {
        private val pool = Executors.newCachedThreadPool()
        @Volatile private var work: Future<*>? = null

        fun start(ctx: Context, maxAgeSec: Long?) {
            val app = ctx.applicationContext
            work = pool.submit { BoardWidgets.refresh(app, maxAgeSec) }
            val js = app.getSystemService(JobScheduler::class.java)
            fun job() = JobInfo.Builder(1, ComponentName(app, RefreshJob::class.java))
            val fast = Build.VERSION.SDK_INT >= 31 &&
                runCatching { js.schedule(job().setExpedited(true).build()) }.getOrNull() == JobScheduler.RESULT_SUCCESS
            if (!fast) runCatching { js.schedule(job().setOverrideDeadline(0).build()) } // e.g. out of quota
        }
    }
}
