package com.mnnbridge.app

import android.app.Application
import com.mnnbridge.app.shizuku.ShizukuSessionCoordinator

class MnnBridgeApp : Application() {

    lateinit var sessionCoordinator: ShizukuSessionCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        sessionCoordinator = ShizukuSessionCoordinator(this)
    }
}
