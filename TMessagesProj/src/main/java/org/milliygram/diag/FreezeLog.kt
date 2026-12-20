package org.milliygram.diag

import android.os.Build
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildVars
import org.telegram.messenger.FileLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * MilliyGram: where caught freezes are kept — a small text file on the phone (newest first, at most [MAX_ENTRIES]).
 * Nothing leaves the phone by itself: Settings → "Qotishlar jurnali" shows it, and the user can copy it to send it.
 * Only technical data: the time, the screen class, how long, heap, and the main thread's stack.
 */
object FreezeLog {
    private const val FILE = "mg_freezes.txt"
    private const val SEPARATOR = "\n=====\n"
    private const val MAX_ENTRIES = 10
    private const val MAX_STACK = 40

    private val lock = Any()

    private fun file(): File? = try {
        File(ApplicationLoader.getFilesDirFixed(), FILE)
    } catch (e: Throwable) {
        null
    }

    fun add(blockedMs: Long, screen: String?, stack: Array<StackTraceElement>, heapUsedMb: Long, heapMaxMb: Long) {
        val sb = StringBuilder()
        sb.append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            .append(" · ").append(blockedMs).append(" ms")
            .append(" · ").append(screen ?: "?").append('\n')
        sb.append("MilliyGram ").append(org.telegram.messenger.MgUpdater.versionName()).append(" (Telegram ").append(BuildVars.BUILD_VERSION_STRING).append(')')
            .append(" · Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(") · ")
            .append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(" · heap ").append(heapUsedMb).append('/').append(heapMaxMb).append(" MB\n")
        for ((i, el) in stack.withIndex()) {
            if (i >= MAX_STACK) {
                sb.append("  …\n")
                break
            }
            sb.append("  at ").append(el.toString()).append('\n')
        }
        synchronized(lock) {
            try {
                val f = file() ?: return
                val old = if (f.exists()) f.readText().split(SEPARATOR).filter { it.isNotBlank() } else emptyList()
                val all = (listOf(sb.toString().trimEnd()) + old).take(MAX_ENTRIES)
                f.writeText(all.joinToString(SEPARATOR))
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }
    }

    @JvmStatic
    fun count(): Int = synchronized(lock) {
        try {
            val f = file()
            if (f == null || !f.exists()) 0 else f.readText().split(SEPARATOR).count { it.isNotBlank() }
        } catch (e: Throwable) {
            0
        }
    }

    @JvmStatic
    fun read(): String = synchronized(lock) {
        try {
            val f = file()
            if (f == null || !f.exists()) "" else f.readText().replace(SEPARATOR, "\n\n")
        } catch (e: Throwable) {
            ""
        }
    }

    @JvmStatic
    fun clear() {
        synchronized(lock) {
            try {
                file()?.delete()
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }
    }
}
