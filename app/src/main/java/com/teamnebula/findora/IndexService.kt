package com.teamnebula.findora
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps indexing alive after you leave the app. Shows a quiet progress notification while it works. */
class IndexService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val ch = "indexing"

    override fun onBind(i: Intent?): IBinder? = null

    private fun notif(text: String, done: Int, total: Int): Notification =
        Notification.Builder(this, ch).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Findora is indexing your gallery").setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true)
            .apply { if (total > 0) setProgress(total, done, false) }.build()

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        Engine.init(application)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ch, "Indexing", NotificationManager.IMPORTANCE_LOW))
        val n = notif("Getting ready…", 0, 0)
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(1, n)
        if (job?.isActive != true) {
            job = scope.launch {
                try {
                    Engine.runIndex { d, t -> if (d % 25 == 0 || d == t) nm.notify(1, notif("$d of $t", d, t)) }
                } finally {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
