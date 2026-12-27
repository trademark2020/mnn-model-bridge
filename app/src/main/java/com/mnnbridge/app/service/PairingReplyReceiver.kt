package com.mnnbridge.app.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.mnnbridge.app.MnnBridgeApp
import com.mnnbridge.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles inline 6-digit pairing codes submitted from the WirelessPairingService notification.
 */
class PairingReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val code = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(WirelessPairingService.KEY_PAIRING_CODE)
            ?.toString()
            ?.filter { it.isDigit() }
            ?: return

        val host = intent.getStringExtra(WirelessPairingService.EXTRA_HOST) ?: "127.0.0.1"
        val port = intent.getIntExtra(WirelessPairingService.EXTRA_PORT, -1)
        val manager = context.getSystemService(NotificationManager::class.java)
        val app = context.applicationContext as MnnBridgeApp
        val coordinator = app.sessionCoordinator

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (port !in 1..65535 || code.length != 6) {
                    notifyRetry(
                        context = context,
                        manager = manager,
                        host = host,
                        port = port,
                        title = "Invalid pairing code",
                        text = "Enter all 6 digits shown in Wireless Debugging."
                    )
                    return@launch
                }

                updateProgress(context, manager, "Pairing with port $port…")
                val pairResult = coordinator.pair(host, port, code)
                if (pairResult.isFailure) {
                    val reason = pairResult.exceptionOrNull()?.message ?: "Check the 6-digit code and try again."
                    notifyRetry(
                        context = context,
                        manager = manager,
                        host = host,
                        port = port,
                        title = "Pairing failed — tap to retry",
                        text = reason
                    )
                    return@launch
                }

                updateProgress(context, manager, "Paired! Connecting to Wireless ADB…")
                val connectResult = coordinator.autoConnect(context)
                val openAppIntent = PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val finalNotification = NotificationCompat.Builder(context, MnnBridgeApp.PAIRING_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setContentIntent(openAppIntent)
                    .setAutoCancel(true)
                    .setContentTitle(
                        if (connectResult.isSuccess) "Paired & Connected to Wireless ADB!"
                        else "Paired — ready to connect"
                    )
                    .setContentText(
                        if (connectResult.isSuccess) "Return to MNN Model Bridge to add your model."
                        else "Return to MNN Model Bridge and tap Auto-Connect."
                    )
                    .build()

                // Stop foreground service first so final notification persists cleanly
                context.stopService(Intent(context, WirelessPairingService::class.java))
                manager?.notify(RESULT_NOTIFICATION_ID, finalNotification)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun updateProgress(
        context: Context,
        manager: NotificationManager?,
        text: String
    ) {
        val notification = NotificationCompat.Builder(context, MnnBridgeApp.PAIRING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("MNN Model Bridge")
            .setContentText(text)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .build()
        manager?.notify(WirelessPairingService.NOTIFICATION_ID, notification)
    }

    private fun notifyRetry(
        context: Context,
        manager: NotificationManager?,
        host: String,
        port: Int,
        title: String,
        text: String
    ) {
        val builder = NotificationCompat.Builder(context, MnnBridgeApp.PAIRING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (port in 1..65535) {
            builder.addAction(WirelessPairingService.buildReplyAction(context, host, port))
        }
        manager?.notify(WirelessPairingService.NOTIFICATION_ID, builder.build())
    }

    companion object {
        private const val RESULT_NOTIFICATION_ID = 4202
    }
}
