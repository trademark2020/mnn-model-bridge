package com.mnnbridge.app.shizuku

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.annotation.Keep
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import kotlin.system.exitProcess

/**
 * Shizuku UserService running in a privileged process (`uid=2000` ADB shell or `uid=0` root).
 */
class MnnShellUserService : IMnnShellService.Stub {

    @Keep
    constructor()

    @Keep
    constructor(@Suppress("UNUSED_PARAMETER") context: Context)

    override fun destroy() {
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun execShell(command: String): String {
        return try {
            val proc = ProcessBuilder("/system/bin/sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = proc.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val exitCode = proc.waitFor()
            "$exitCode\n$output"
        } catch (e: Throwable) {
            "-1\n${e.message ?: e.javaClass.simpleName}"
        }
    }

    override fun copyLocalFile(
        srcPath: String,
        destPath: String,
        callback: ITransferCallback?
    ): String? {
        return try {
            val destFile = File(destPath)
            destFile.parentFile?.mkdirs()

            FileInputStream(srcPath).use { input ->
                FileOutputStream(destFile).use { output ->
                    streamWithProgress(input, output, callback)
                }
            }
            null
        } catch (e: Throwable) {
            e.message ?: e.javaClass.simpleName
        }
    }

    override fun writeFromFd(
        destPath: String,
        pfd: ParcelFileDescriptor,
        callback: ITransferCallback?
    ): String? = writeFromFdInternal(destPath, pfd, append = false, callback = callback)

    override fun appendFromFd(
        destPath: String,
        pfd: ParcelFileDescriptor,
        callback: ITransferCallback?
    ): String? = writeFromFdInternal(destPath, pfd, append = true, callback = callback)

    private fun writeFromFdInternal(
        destPath: String,
        pfd: ParcelFileDescriptor,
        append: Boolean,
        callback: ITransferCallback?
    ): String? {
        return try {
            val destFile = File(destPath)
            destFile.parentFile?.mkdirs()

            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                FileOutputStream(destFile, append).use { output ->
                    streamWithProgress(input, output, callback)
                }
            }
            null
        } catch (e: Throwable) {
            runCatching { pfd.close() }
            e.message ?: e.javaClass.simpleName
        }
    }

    override fun writeBytes(destPath: String, data: ByteArray): String? {
        return try {
            val destFile = File(destPath)
            destFile.parentFile?.mkdirs()
            destFile.writeBytes(data)
            null
        } catch (e: Throwable) {
            e.message ?: e.javaClass.simpleName
        }
    }

    private fun streamWithProgress(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        callback: ITransferCallback?
    ) {
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        var lastCallbackMs = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            total += read
            val now = System.currentTimeMillis()
            if (callback != null && now - lastCallbackMs >= CALLBACK_INTERVAL_MS) {
                lastCallbackMs = now
                runCatching { callback.onBytesWritten(total) }
            }
        }
        output.flush()
        runCatching { callback?.onBytesWritten(total) }
    }

    companion object {
        private const val BUFFER_SIZE = 1024 * 1024
        private const val CALLBACK_INTERVAL_MS = 150L
    }
}
