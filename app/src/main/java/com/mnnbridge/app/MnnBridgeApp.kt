package com.mnnbridge.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.mnnbridge.app.adb.AdbSessionCoordinator

class MnnBridgeApp : Application() {

    lateinit var sessionCoordinator: AdbSessionCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        sessionCoordinator = AdbSessionCoordinator(this)
        createPairingNotificationChannel()
    }

    private fun createPairingNotificationChannel() {
        val channel = NotificationChannel(
            PAIRING_CHANNEL_ID,
            getString(R.string.pairing_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.pairing_channel_desc)
            setShowBadge(false)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(channel)
    }

    companion object {
        const val PAIRING_CHANNEL_ID = "wireless_pairing"
    }
}
