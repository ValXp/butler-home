package dev.butlerhome.launcher

import android.app.job.JobParameters
import android.app.job.JobService

/** Android may defer the job in Doze. The visible home screen catches up without a wake lock. */
class WallpaperRotationJob : JobService() {
    private var rotation: WallpaperRotation? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val job = WallpaperRotation(this)
        rotation = job
        val width = job.prefs.getInt("width", 1080)
        val height = job.prefs.getInt("height", 2400)
        job.refresh(width, height) {
            jobFinished(params, false)
            rotation = null
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        rotation?.close()
        rotation = null
        return false
    }
}
