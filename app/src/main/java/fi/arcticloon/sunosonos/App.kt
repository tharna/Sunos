package fi.arcticloon.sunosonos

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class App : Application() {
    lateinit var settings: Settings
        private set
    lateinit var auth: fi.arcticloon.sunosonos.suno.SunoAuth
        private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        auth = fi.arcticloon.sunosonos.suno.SunoAuth(this, settings)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(RELAY_CHANNEL, getString(R.string.relay_channel),
                NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        const val RELAY_CHANNEL = "relay"

        /** Shared HTTP client. No read timeout: audio streams are long-lived. */
        val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .build()
    }
}
