package com.dsh.ears.util

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only crash log recorder. Persists uncaught exceptions into app-private storage
 * so Android 14-16 startup or runtime crashes can be inspected and copied right inside the app
 * without requiring ADB/computer access. Never uploads anything off-device.
 */
object CrashReporter {
    private const val FILE_NAME = "last_crash.txt"
    private const val UNREAD_FLAG = "last_crash.unread"
    private const val MAX_CHARS = 16_000

    @Volatile
    private var appFilesDir: File? = null
    @Volatile
    private var installed = false

    fun install(context: Context) {
        appFilesDir = context.applicationContext.filesDir
        if (installed) return
        installed = true

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            record(throwable, contextTag = "Uncaught on thread '${thread.name}'")
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun record(throwable: Throwable, contextTag: String) {
        val dir = appFilesDir ?: return
        try {
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val report = buildString {
                append("Time: ").append(timestamp).append('\n')
                append("Tag: ").append(contextTag).append('\n')
                append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
                append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                append("ABIs: ").append(Build.SUPPORTED_ABIS.joinToString(",")).append('\n')
                append("---\n")
                append(sw.toString())
            }.take(MAX_CHARS)

            File(dir, FILE_NAME).writeText(report, Charsets.UTF_8)
            File(dir, UNREAD_FLAG).writeText("1", Charsets.UTF_8)
        } catch (_: Throwable) {
            // Never throw from inside crash handler
        }
    }

    fun readUnreadCrash(context: Context): String? {
        return try {
            val dir = appFilesDir ?: context.applicationContext.filesDir
            val flag = File(dir, UNREAD_FLAG)
            val file = File(dir, FILE_NAME)
            if (flag.exists() && file.exists()) file.readText(Charsets.UTF_8) else null
        } catch (_: Throwable) {
            null
        }
    }

    fun readLastCrash(context: Context): String? {
        return try {
            val dir = appFilesDir ?: context.applicationContext.filesDir
            val file = File(dir, FILE_NAME)
            if (file.exists()) file.readText(Charsets.UTF_8) else null
        } catch (_: Throwable) {
            null
        }
    }

    fun markRead(context: Context) {
        try {
            val dir = appFilesDir ?: context.applicationContext.filesDir
            File(dir, UNREAD_FLAG).delete()
        } catch (_: Throwable) {
        }
    }

    fun clear(context: Context) {
        try {
            val dir = appFilesDir ?: context.applicationContext.filesDir
            File(dir, UNREAD_FLAG).delete()
            File(dir, FILE_NAME).delete()
        } catch (_: Throwable) {
        }
    }
}
