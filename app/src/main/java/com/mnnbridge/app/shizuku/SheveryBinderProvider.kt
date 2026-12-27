package com.mnnbridge.app.shizuku

import android.annotation.SuppressLint
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import androidx.core.os.BundleCompat
import moe.shizuku.api.BinderContainer
import rikka.shizuku.Shizuku

class SheveryBinderProvider : ContentProvider() {

    override fun attachInfo(context: Context, info: ProviderInfo) {
        super.attachInfo(context, info)
        if (info.multiprocess) {
            throw IllegalStateException("android:multiprocess must be false")
        }
        if (!info.exported) {
            throw IllegalStateException("android:exported must be true")
        }
    }

    override fun onCreate(): Boolean = true

    @SuppressLint("RestrictedApi")
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        return when (method) {
            METHOD_SEND_BINDER -> {
                enforceTrustedCallingUid(Binder.getCallingUid(), Process.myUid())
                if (extras == null) return null
                val binder = extractBinderFromBundle(extras)
                val ctx = context
                if (binder != null && ctx != null && (!Shizuku.pingBinder() || Shizuku.getBinder() !== binder)) {
                    Shizuku.onBinderReceived(binder, ctx.packageName)
                }
                Bundle()
            }

            METHOD_GET_BINDER -> {
                enforceTrustedCallingUid(Binder.getCallingUid(), Process.myUid())
                val binder = Shizuku.getBinder()
                if (binder == null || !binder.pingBinder()) return null
                val container = BinderContainer(binder)
                Bundle().apply {
                    putParcelable(EXTRA_BINDER_SHEVERY, container)
                    putParcelable(EXTRA_BINDER_SHIZUKU, container)
                }
            }

            else -> null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        const val METHOD_SEND_BINDER = "sendBinder"
        const val METHOD_GET_BINDER = "getBinder"
        const val METHOD_REQUEST_BINDER = "requestBinder"

        const val EXTRA_BINDER_SHEVERY = "com.hamondev.shevery.intent.extra.BINDER"
        const val EXTRA_BINDER_SHIZUKU = "moe.shizuku.privileged.api.intent.extra.BINDER"

        const val SHEVERY_PACKAGE = "com.hamondev.shevery"
        const val SHEVERY_MANAGER_AUTHORITY = "com.hamondev.shevery.shevery"
        const val SHEVERY_MANAGER_LEGACY_AUTHORITY = "com.hamondev.shevery.shizuku"

        const val ATTACH_APPLICATION_PACKAGE_NAME = "shizuku:attach-package-name"
        const val ATTACH_APPLICATION_CLIENT_CHANNEL = "shevery:attach-client-channel"
        const val CHANNEL_SHEVERY_NATIVE = "shevery_native"

        fun isTrustedCallingUid(callingUid: Int, myUid: Int): Boolean {
            return callingUid == 0 || callingUid == 2000 || callingUid == myUid
        }

        private fun enforceTrustedCallingUid(callingUid: Int, myUid: Int) {
            if (!isTrustedCallingUid(callingUid, myUid)) {
                throw SecurityException("Unauthorized binder delivery from uid=$callingUid")
            }
        }

        @SuppressLint("RestrictedApi")
        fun extractBinderFromBundle(extras: Bundle): IBinder? {
            extras.classLoader = BinderContainer::class.java.classLoader
            val sheveryContainer = BundleCompat.getParcelable(
                extras,
                EXTRA_BINDER_SHEVERY,
                BinderContainer::class.java
            )
            if (sheveryContainer?.binder != null) {
                return sheveryContainer.binder
            }
            val shizukuContainer = BundleCompat.getParcelable(
                extras,
                EXTRA_BINDER_SHIZUKU,
                BinderContainer::class.java
            )
            return shizukuContainer?.binder
        }
    }
}
