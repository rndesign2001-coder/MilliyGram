package org.milliygram.diag

import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.MgConfig
import org.telegram.ui.LaunchActivity
import java.util.concurrent.locks.LockSupport

/**
 * MilliyGram: catches UI freezes that never become a crash — while the app is in front, the main thread did not run
 * a tiny posted task for [FreezePolicy.freezeMs]. Users feel that as "the screen froze", and nothing else records it
 * (an ANR needs 5 s of unanswered input; a shorter freeze leaves no trace). Each one is written to [FreezeLog] with the
 * main thread's stack at that moment, so it can be fixed.
 *
 * Costs nothing and cannot hurt the app:
 *  - one daemon thread, parked (no CPU, no wake-ups) while the app is in the background; [onAppResumed] wakes it;
 *  - in front: one Runnable posted to the main thread every [CHECK_MS], never two in flight, no allocation per tick;
 *  - at most a few records per process ([FreezePolicy]), never during cold start or with a debugger attached;
 *  - every step is inside try/catch; after [MAX_ERRORS] unexpected errors it stops for good.
 * Off switch: Settings → MilliyGram → "Qotishlarni aniqlash" ([KEY]).
 */
object FreezeWatchdog {
    const val KEY = "mg_freeze_watch"

    private const val CHECK_MS = 500L
    private const val PARK_NANOS = 60_000L * 1_000_000L
    private const val MAX_ERRORS = 5
    private const val MB = 1024L * 1024L

    private val policy = FreezePolicy()

    @Volatile private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var installedAt = 0L

    // Bumped only by the main thread (the posted task), read by the watchdog thread.
    @Volatile private var tick = 0
    private val tickTask = Runnable { tick++ }

    @JvmStatic
    fun isEnabled(): Boolean = MgConfig.getBool(KEY, true)

    /** Settings switch; starts or stops the thread right away. */
    @JvmStatic
    fun setEnabled(enabled: Boolean) {
        MgConfig.setBool(KEY, enabled)
        if (enabled) install() else running = false
    }

    /** ApplicationLoader.onCreate, main process. */
    @JvmStatic
    fun install() {
        if (!isEnabled()) return
        if (thread != null) {
            running = true // switched off and on again before the thread noticed: it just keeps going
            return
        }
        try {
            running = true
            if (installedAt == 0L) installedAt = SystemClock.uptimeMillis()
            val t = Thread({ loop() }, "mg-freeze-watch")
            t.isDaemon = true
            thread = t
            t.start()
        } catch (e: Throwable) {
            running = false
            thread = null
            FileLog.e(e)
        }
    }

    /** LaunchActivity.onResume, right after ApplicationLoader.mainInterfacePaused became false. */
    @JvmStatic
    fun onAppResumed() {
        val t = thread ?: return
        try {
            LockSupport.unpark(t)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun loop() {
        val main = Handler(Looper.getMainLooper())
        var errors = 0
        try {
            while (running) {
                try {
                    if (ApplicationLoader.mainInterfacePaused) {
                        LockSupport.parkNanos(PARK_NANOS)
                        continue
                    }
                    val seen = tick
                    val postedAt = SystemClock.uptimeMillis()
                    main.post(tickTask)
                    var handled = false
                    while (running) {
                        Thread.sleep(CHECK_MS)
                        if (tick != seen) break
                        val now = SystemClock.uptimeMillis()
                        if (!handled && policy.isFreeze(postedAt, now)) {
                            handled = true // one record per freeze, however long it lasts
                            val debugger = Debug.isDebuggerConnected() || Debug.waitingForDebugger()
                            if (!ApplicationLoader.mainInterfacePaused && policy.tryReport(now, postedAt, installedAt, debugger)) {
                                record(now - postedAt)
                            }
                        }
                    }
                } catch (e: Throwable) {
                    if (++errors >= MAX_ERRORS) return
                    try {
                        Thread.sleep(5_000L)
                    } catch (ignore: Throwable) {
                    }
                }
            }
        } finally {
            thread = null
        }
    }

    private fun record(blockedMs: Long) {
        // Read while the main thread is stuck, so its stack cannot change under us.
        val stack = Looper.getMainLooper().thread.stackTrace
        if (stack.isEmpty()) return
        val screen = try {
            LaunchActivity.getLastFragmentIncludeMainTabs()?.javaClass?.simpleName
        } catch (e: Throwable) {
            null
        }
        val rt = Runtime.getRuntime()
        FreezeLog.add(blockedMs, screen, stack, (rt.totalMemory() - rt.freeMemory()) / MB, rt.maxMemory() / MB)
        FileLog.d("FreezeWatchdog: $blockedMs ms freeze on $screen")
    }
}
