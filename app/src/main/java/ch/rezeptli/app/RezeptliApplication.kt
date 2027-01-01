package ch.rezeptli.app

import android.app.Application
import ch.rezeptli.app.data.local.PhotoHousekeeping
import ch.rezeptli.app.data.timer.TimerAlerts
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class RezeptliApplication : Application() {
    @Inject
    lateinit var timerAlerts: TimerAlerts

    @Inject
    lateinit var photoHousekeeping: PhotoHousekeeping

    override fun onCreate() {
        super.onCreate()
        // Der Kochtimer gehoert der App, nicht einem Bildschirm - deshalb wird hier gewacht.
        timerAlerts.watch()
        photoHousekeeping.schedule()
    }
}
