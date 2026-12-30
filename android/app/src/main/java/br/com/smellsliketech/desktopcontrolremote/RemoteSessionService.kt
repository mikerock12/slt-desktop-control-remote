package br.com.smellsliketech.desktopcontrolremote

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import br.com.smellsliketech.desktopcontrolremote.protocol.RemoteDesktopClient

class RemoteSessionService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Sessão de controle remoto",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantém a conexão criptografada com o PC ativa em segundo plano"
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            client.disconnect()
            isRunning = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action != ACTION_START) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).setFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnect = PendingIntent.getService(
            this,
            1,
            Intent(this, RemoteSessionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("SLT Desktop Control Remote")
            .setContentText("Conexão com o PC ativa nesta rede local")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Desconectar", disconnect)
            .build()

        startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        )
        isRunning = true
        acquireNetworkLocks()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        try { wifiLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        wakeLock = null
        wifiLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireNetworkLocks() {
        try {
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SltDcr:RemoteSession"
                )?.apply { setReferenceCounted(false) }
            }
            if (wifiLock == null) {
                @Suppress("DEPRECATION")
                wifiLock = getSystemService(WifiManager::class.java)?.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                    "SltDcr:RemoteSession"
                )?.apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld == false) wakeLock?.acquire()
            if (wifiLock?.isHeld == false) wifiLock?.acquire()
        } catch (_: Exception) {
            // Device policy denied optional power/Wi-Fi lock; keep session running
        }
    }

    companion object {
        val client = RemoteDesktopClient()

        @Volatile
        private var isRunning = false

        private const val CHANNEL_ID = "remote_session"
        private const val NOTIFICATION_ID = 59420
        private const val ACTION_START = "br.com.smellsliketech.desktopcontrolremote.START_SESSION"
        private const val ACTION_STOP = "br.com.smellsliketech.desktopcontrolremote.STOP_SESSION"

        fun start(context: Context) {
            if (isRunning) return
            try {
                ContextCompat.startForegroundService(
                    context.applicationContext,
                    Intent(context.applicationContext, RemoteSessionService::class.java).setAction(ACTION_START)
                )
            } catch (_: Exception) {
                // Keep active session working even if OS delays FGS start
            }
        }

        fun stop(context: Context) {
            client.disconnect()
            if (!isRunning) return
            isRunning = false
            try {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, RemoteSessionService::class.java)
                )
            } catch (_: Exception) {
                // Ignore if already stopped
            }
        }
    }
}
