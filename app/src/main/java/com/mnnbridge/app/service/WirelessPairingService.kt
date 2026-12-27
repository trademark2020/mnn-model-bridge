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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service that listens for `_adb-tls-pairing._tcp` via [com.mnnbridge.app.adb.ModernAdbMdns]
 * and keeps an inline RemoteInput reply action available at all times so users can pair from the
 * notification shade without dismissing Android's Wireless Debugging dialog.
 */
class WirelessPairingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private var replyJob: Job? = null
    private var lastAlertedPort: Int? = null
    private var pairingInProgress = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_REPLY -> {
                handleReplyIntent(intent)
                return START_NOT_STICKY
            }

            else -> {
                startListening()
                return START_NOT_STICKY
            }
        }
    }

    private fun startListening() {
        _isRunning.value = true
        pairingInProgress = false
        lastAlertedPort = null

        val coordinator = (application as MnnBridgeApp).sessionCoordinator
        val initial = buildPairingNotification(
            host = null,
            port = null,
            overrideTitle = null,
            overrideText = null,
            alertNow = false
        )
        startInForeground(initial)

        coordinator.discoveryController.restart()
        coordinator.log(
            LogLevel.INFO,
            "Pairing notification active. Open Wireless Debugging › Pair with code and reply in the notification."
        )

        collectorJob?.cancel()
        collectorJob = serviceScope.launch {
            coordinator.discoveryController.ports.collectLatest { ports ->
                if (pairingInProgress) return@collectLatest
                val port = ports.pairingPort?.takeIf { it in 1..65535 }
                val shouldAlert = port != null && port != lastAlertedPort
                if (port != null) {
                    lastAlertedPort = port
                }
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(
                    NOTIFICATION_ID,
                    buildPairingNotification(
                        host = ports.pairingHost,
                        port = port,
                        overrideTitle = null,
                        overrideText = null,
                        alertNow = shouldAlert
                    )
                )
            }
        }
    }

    private fun handleReplyIntent(intent: Intent) {
        val rawReply = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(KEY_PAIRING_CODE)
            ?.toString()
            .orEmpty()

        val coordinator = (application as MnnBridgeApp).sessionCoordinator
        val latestPorts = coordinator.discoveryController.ports.value
        val extraHost = intent.getStringExtra(EXTRA_HOST)
        val extraPort = intent.getIntExtra(EXTRA_PORT, -1).takeIf { it in 1..65535 }

        val activeHost = latestPorts.pairingHost ?: extraHost ?: "127.0.0.1"
        val activePort = latestPorts.pairingPort?.takeIf { it in 1..65535 } ?: extraPort

        startInForeground(buildWorkingNotification("Checking pairing code…"))

        replyJob?.cancel()
        replyJob = serviceScope.launch(Dispatchers.IO) {
            pairingInProgress = true
            try {
                val parsed = PairingInputParser.parse(
                    rawInput = rawReply,
                    detectedHost = activeHost,
                    detectedPort = activePort
                )

                val ready = when (parsed) {
                    is ParsedPairingInput.Ready -> parsed
                    is ParsedPairingInput.MissingPort -> {
                        notifyProgress("Waiting briefly for pairing port…")
                        val discovered = coordinator.discoveryController.awaitPairingEndpoint(2_500L)
                        if (discovered != null) {
                            ParsedPairingInput.Ready(discovered.first, discovered.second, parsed.code)
                        } else {
                            pairingInProgress = false
                            notifyPairingPrompt(
                                host = activeHost,
                                port = null,
                                title = getString(R.string.pairing_port_missing_title),
                                text = getString(R.string.pairing_port_missing_text, parsed.code),
                                alertNow = true
                            )
                            return@launch
                        }
                    }

                    is ParsedPairingInput.Invalid -> {
                        pairingInProgress = false
                        notifyPairingPrompt(
                            host = activeHost,
                            port = activePort,
                            title = "Invalid pairing input",
                            text = parsed.reason,
                            alertNow = true
                        )
                        return@launch
                    }
                }

                notifyProgress("Pairing with ${ready.host}:${ready.port}…")
                val pairResult = coordinator.pairWithFallback(
                    preferredHost = ready.host,
                    port = ready.port,
                    pairingCode = ready.code
                )

                if (pairResult.isFailure) {
                    pairingInProgress = false
                    val reason = pairResult.exceptionOrNull()?.message
                        ?: "Check the 6-digit code and pairing port, then try again."
                    notifyPairingPrompt(
                        host = ready.host,
                        port = ready.port,
                        title = "Pairing failed — tap Enter Code to retry",
                        text = reason,
                        alertNow = true
                    )
                    return@launch
                }

                notifyProgress("Paired! Connecting to Wireless ADB…")
                val connectResult = coordinator.autoConnect(this@WirelessPairingService)

                val openAppIntent = PendingIntent.getActivity(
                    this@WirelessPairingService,
                    0,
                    Intent(this@WirelessPairingService, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val finalNotification = NotificationCompat.Builder(
                    this@WirelessPairingService,
                    MnnBridgeApp.PAIRING_CHANNEL_ID
                )
                    .setSmallIcon(R.drawable.ic_stat_bridge)
                    .setContentIntent(openAppIntent)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentTitle(
                        if (connectResult.isSuccess) getString(R.string.pairing_success_title)
                        else getString(R.string.pairing_partial_title)
                    )
                    .setContentText(
                        if (connectResult.isSuccess) getString(R.string.pairing_success_text)
                        else getString(R.string.pairing_partial_text)
                    )
                    .build()

                val manager = getSystemService(NotificationManager::class.java)
                stopForeground(STOP_FOREGROUND_REMOVE)
                manager?.notify(RESULT_NOTIFICATION_ID, finalNotification)
                stopSelf()
            } finally {
                if (!isActiveOrPaired(coordinator)) {
                    // Leave state intact for retry notification
                }
            }
        }
    }

    private fun isActiveOrPaired(coordinator: com.mnnbridge.app.adb.AdbSessionCoordinator): Boolean =
        coordinator.connectionState.value is com.mnnbridge.app.adb.AdbConnectionState.Connected

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notifyProgress(text: String) {
        getSystemService(NotificationManager::class.java)?.notify(
            NOTIFICATION_ID,
            buildWorkingNotification(text)
        )
    }

    private fun notifyPairingPrompt(
        host: String?,
        port: Int?,
        title: String,
        text: String,
        alertNow: Boolean
    ) {
        getSystemService(NotificationManager::class.java)?.notify(
            NOTIFICATION_ID,
            buildPairingNotification(
                host = host,
                port = port,
                overrideTitle = title,
                overrideText = text,
                alertNow = alertNow
            )
        )
    }

    /**
     * Intentionally omits [NotificationCompat.Builder.setContentIntent] so accidentally tapping
     * the notification body never leaves Settings and dismisses Android's pairing code dialog.
     */
    private fun buildPairingNotification(
        host: String?,
        port: Int?,
        overrideTitle: String?,
        overrideText: String?,
        alertNow: Boolean
    ): Notification {
        val resolvedHost = host?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
        val title = overrideTitle ?: if (port != null && port > 0) {
            getString(R.string.pairing_found_title, port)
        } else {
            getString(R.string.pairing_waiting_title)
        }
        val text = overrideText ?: if (port != null && port > 0) {
            getString(R.string.pairing_found_text)
        } else {
            getString(R.string.pairing_waiting_text)
        }

        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel(
                if (port != null && port > 0) getString(R.string.pairing_action_hint_detected)
                else getString(R.string.pairing_action_hint_manual)
            )
            .build()

        val replyIntent = Intent(this, WirelessPairingService::class.java).apply {
            action = ACTION_REPLY
            putExtra(EXTRA_HOST, resolvedHost)
            putExtra(EXTRA_PORT, port ?: -1)
        }
        val replyPendingIntent = PendingIntent.getForegroundService(
            this,
            REPLY_REQUEST_CODE,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            getString(R.string.pairing_action_reply),
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .setShowsUserInterface(false)
            .build()

        val stopIntent = PendingIntent.getService(
            this,
            STOP_REQUEST_CODE,
            Intent(this, WirelessPairingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, MnnBridgeApp.PAIRING_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(!alertNow)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(replyAction)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.pairing_action_stop),
                stopIntent
            )
            .build()
    }

    private fun buildWorkingNotification(text: String): Notification =
        NotificationCompat.Builder(this, MnnBridgeApp.PAIRING_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

    override fun onDestroy() {
        _isRunning.value = false
        collectorJob?.cancel()
        replyJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 4201
        private const val RESULT_NOTIFICATION_ID = 4202
        private const val REPLY_REQUEST_CODE = 1001
        private const val STOP_REQUEST_CODE = 1002

        const val ACTION_START = "com.mnnbridge.app.action.START_PAIRING"
        const val ACTION_REPLY = "com.mnnbridge.app.action.REPLY_PAIRING"
        const val ACTION_STOP = "com.mnnbridge.app.action.STOP_PAIRING"
        const val KEY_PAIRING_CODE = "key_pairing_code"
        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PORT = "extra_port"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    }
}
