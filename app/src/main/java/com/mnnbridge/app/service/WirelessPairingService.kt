package com.mnnbridge.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.mnnbridge.app.MnnBridgeApp
import com.mnnbridge.app.R
import com.mnnbridge.app.adb.LogLevel
import com.mnnbridge.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service that listens for `_adb-tls-pairing._tcp` via mDNS and surfaces
 * an inline RemoteInput notification so the user can enter the 6-digit pairing code
 * without dismissing Android's Wireless Debugging dialog.
 */
class WirelessPairingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(host = null, port = null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val coordinator = (application as MnnBridgeApp).sessionCoordinator
        coordinator.discoveryController.start()
        coordinator.log(LogLevel.INFO, "Pairing notification started. Open Wireless Debugging › Pair with code.")

        collectorJob?.cancel()
        collectorJob = serviceScope.launch {
            coordinator.discoveryController.ports.collectLatest { ports ->
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(
                    NOTIFICATION_ID,
                    buildNotification(
                        host = ports.pairingHost,
                        port = ports.pairingPort
                    )
                )
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(host: String?, port: Int?): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WirelessPairingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, MnnBridgeApp.PAIRING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.pairing_action_stop),
                stopIntent
            )

        if (port != null && port > 0) {
            val resolvedHost = host ?: "127.0.0.1"
            builder
                .setContentTitle(getString(R.string.pairing_found_title, port))
                .setContentText(getString(R.string.pairing_found_text))
                .addAction(buildReplyAction(this, resolvedHost, port))
        } else {
            builder
                .setContentTitle(getString(R.string.pairing_waiting_title))
                .setContentText(getString(R.string.pairing_waiting_text))
        }

        return builder.build()
    }

    companion object {
        const val NOTIFICATION_ID = 4201
        const val ACTION_STOP = "com.mnnbridge.app.action.STOP_PAIRING"
        const val KEY_PAIRING_CODE = "key_pairing_code"
        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PORT = "extra_port"

        fun buildReplyAction(
            serviceContext: android.content.Context,
            host: String,
            port: Int
        ): NotificationCompat.Action {
            val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
                .setLabel(serviceContext.getString(R.string.pairing_action_hint))
                .build()

            val replyIntent = Intent(serviceContext, PairingReplyReceiver::class.java).apply {
                putExtra(EXTRA_HOST, host)
                putExtra(EXTRA_PORT, port)
            }
            val replyPendingIntent = PendingIntent.getBroadcast(
                serviceContext,
                port,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )

            return NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                serviceContext.getString(R.string.pairing_action_reply),
                replyPendingIntent
            )
                .addRemoteInput(remoteInput)
                .setAllowGeneratedReplies(false)
                .build()
        }
    }
}
