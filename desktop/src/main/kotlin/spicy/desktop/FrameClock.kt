package spicy.desktop

import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.LongByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.EventQueue
import java.util.concurrent.atomic.AtomicBoolean

/** Schedules fractional-millisecond frame intervals while keeping one callback pending on Swing. */
internal class FrameClock(private val frame: () -> Unit) {
    private var worker: Thread? = null
    private var active: AtomicBoolean? = null
    private var rate = 0

    fun start(fps: Int) {
        if (worker != null && rate == fps) return
        stop()
        rate = fps
        val pending = AtomicBoolean()
        active = pending
        val interval = 1_000_000_000L / fps
        worker = Thread({
            // Windows JVM sleeps can be rounded to a roughly 16 ms tick.
            val timer = if (fps >= 60 && Platform.isWindows()) WindowsFrameTimer.open() else null
            var deadline = System.nanoTime() + interval
            try {
                while (!Thread.currentThread().isInterrupted) {
                    var remaining = deadline - System.nanoTime()
                    while (remaining > 0 && !Thread.currentThread().isInterrupted) {
                        if (timer?.waitFor(remaining) != true) {
                            Thread.sleep(remaining / 1_000_000L, (remaining % 1_000_000L).toInt())
                        }
                        remaining = deadline - System.nanoTime()
                    }
                    if (Thread.currentThread().isInterrupted) break
                    val lateness = -remaining
                    deadline += (lateness / interval + 1) * interval
                    if (pending.compareAndSet(false, true)) {
                        EventQueue.invokeLater {
                            try {
                                if (active === pending) frame()
                            } finally {
                                pending.set(false)
                            }
                        }
                    }
                }
            } catch (_: InterruptedException) {
                // The stage hid, stopped animating, or selected a different limit.
            } finally {
                timer?.close()
            }
        }, "spicy-frame-clock").apply { isDaemon = true; start() }
    }

    fun stop() {
        active = null
        worker?.interrupt()
        worker = null
    }
}

private class WindowsFrameTimer(private val api: TimerApi, private val handle: Pointer) {
    private val due = LongByReference()
    private var usable = true

    fun waitFor(nanos: Long): Boolean {
        if (!usable) return false
        due.value = -((nanos + 99) / 100) // Negative times are relative, in 100 ns units.
        usable = api.SetWaitableTimer(handle, due, 0, null, null, false) &&
            api.WaitForSingleObject(handle, 50) == 0
        return usable
    }

    fun close() { api.CloseHandle(handle) }

    interface TimerApi : StdCallLibrary {
        fun CreateWaitableTimerExW(attributes: Pointer?, name: WString?, flags: Int, access: Int): Pointer?
        fun SetWaitableTimer(handle: Pointer, due: LongByReference, period: Int, callback: Pointer?, argument: Pointer?, resume: Boolean): Boolean
        fun WaitForSingleObject(handle: Pointer, timeout: Int): Int
        fun CloseHandle(handle: Pointer): Boolean
    }

    companion object {
        private const val HIGH_RESOLUTION = 0x00000002
        private const val SYNCHRONIZE = 0x00100000
        private const val TIMER_MODIFY_STATE = 0x00000002
        private val api by lazy {
            try {
                Native.load("kernel32", TimerApi::class.java)
            } catch (_: LinkageError) {
                null
            }
        }

        fun open(): WindowsFrameTimer? {
            val kernel = api ?: return null
            return try {
                kernel.CreateWaitableTimerExW(null, null, HIGH_RESOLUTION, SYNCHRONIZE or TIMER_MODIFY_STATE)
                    ?.let { WindowsFrameTimer(kernel, it) }
            } catch (_: LinkageError) {
                null
            }
        }
    }
}
