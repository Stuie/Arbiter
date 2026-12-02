package ie.stu.arbiter.cli

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference

/**
 * Turns on ANSI escape processing ("virtual terminal processing") for the standard output and error consoles on
 * Windows, so colours and the redrawn progress line show as colours instead of `←[32m` (decision 0914).
 *
 * Windows Terminal and PowerShell usually have it on already; the classic console host does not, and the terminal
 * library Arbiter uses only changes the input mode. Turning it on is what every colour-capable Windows program does,
 * and lasts only while the console is attached to this process tree.
 */
internal object WindowsConsole {

    private const val STD_OUTPUT_HANDLE = -11
    private const val STD_ERROR_HANDLE = -12
    private const val ENABLE_VIRTUAL_TERMINAL_PROCESSING = 0x0004

    @Suppress("FunctionName")
    private interface Kernel32 : Library {
        fun GetStdHandle(nStdHandle: Int): Pointer?
        fun GetConsoleMode(hConsoleHandle: Pointer, lpMode: IntByReference): Boolean
        fun SetConsoleMode(hConsoleHandle: Pointer, dwMode: Int): Boolean
    }

    /**
     * Turns on escape processing where needed. Returns false only when a console that does not process escapes
     * could not be switched (very old Windows); colours must then stay off. True everywhere else, including when
     * the streams are files or pipes (the terminal detection turns colours off there anyway) and off Windows.
     */
    fun enableAnsi(): Boolean {
        if (!System.getProperty("os.name").orEmpty().lowercase().startsWith("windows")) return true
        return try {
            val kernel = Native.load("kernel32", Kernel32::class.java)
            listOf(STD_OUTPUT_HANDLE, STD_ERROR_HANDLE).all { id -> enable(kernel, id) }
        } catch (e: Throwable) {
            // JNA unavailable or blocked: leave the console as it is and trust the terminal detection.
            true
        }
    }

    private fun enable(kernel: Kernel32, handleId: Int): Boolean {
        val handle = kernel.GetStdHandle(handleId) ?: return true
        val mode = IntByReference()
        if (!kernel.GetConsoleMode(handle, mode)) return true // not a console: a file or a pipe
        if (mode.value and ENABLE_VIRTUAL_TERMINAL_PROCESSING != 0) return true
        return kernel.SetConsoleMode(handle, mode.value or ENABLE_VIRTUAL_TERMINAL_PROCESSING)
    }
}
