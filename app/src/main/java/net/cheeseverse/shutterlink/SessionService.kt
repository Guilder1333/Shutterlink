package net.cheeseverse.shutterlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service for both modes. It keeps the process (and so the connection, the background
 * link's servers and any batch download) alive while the app is in the background or the screen is
 * off, holds a Wi-Fi lock for the session and a CPU wake lock while a batch download runs, and shows
 * the state in an ongoing notification.
 */
class SessionService : Service() {
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopLink(this)
            stopDownloadSession(this)
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Background link", NotificationManager.IMPORTANCE_LOW))
        startForeground(NOTIFICATION_ID, buildNotification(notificationText()), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        scope.cancel() //a repeated start must not leave the old collectors running
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            snapshotFlow { notificationText() }.collect { text -> nm.notify(NOTIFICATION_ID, buildNotification(text)) }
        }
        scope.launch { //CPU stays awake only while a batch download runs
            snapshotFlow { DownloadState.batchRunning }.collect { running -> setWakeLock(running) }
        }
        if (wifiLock?.isHeld != true) {
            val wifi = applicationContext.getSystemService(WIFI_SERVICE) as android.net.wifi.WifiManager
            wifiLock = wifi.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "shutterlink-session").also {
                it.setReferenceCounted(false)
                it.acquire()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        setWakeLock(false)
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        super.onDestroy()
    }

    private fun setWakeLock(hold: Boolean) {
        if (hold) {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(android.os.PowerManager::class.java)
            wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "shutterlink:batch").also { it.acquire(6 * 60 * 60 * 1000L) }
        } else {
            runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        }
    }

    private fun notificationText(): String {
        if (DownloadState.active) {
            return when {
                DownloadState.batchRunning -> "Downloading ${DownloadState.batchDone} of ${DownloadState.batchTotal}"
                DownloadState.connected && DownloadState.remote -> "Remote shutter ready"
                DownloadState.connected -> "Connected to camera ($numPicsOnCamera pictures)"
                else -> NetworkHint.text ?: DownloadState.message
            }
        }
        val count = LinkState.received.count { it.error == null }
        val summary = if (count == 0) "" else " ($count received)"
        return when (LinkState.phase) {
            LinkPhase.Receiving -> "Receiving ${LinkState.currentName ?: "picture"}$summary"
            LinkPhase.Stopped -> "Stopped"
            else -> (NetworkHint.text ?: LinkState.message) + summary
        }
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SessionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.camera_transfer)
            .setContentTitle(if (DownloadState.active) "Shutterlink" else "Shutterlink background link")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        const val ACTION_STOP = "net.cheeseverse.shutterlink.STOP_LINK"
        private const val CHANNEL_ID = "link"
        private const val NOTIFICATION_ID = 1
    }
}
