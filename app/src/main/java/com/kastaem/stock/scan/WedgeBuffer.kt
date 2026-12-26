package com.kastaem.stock.scan

/**
 * Turns a "keyboard wedge" scanner's keystrokes back into one code.
 *
 * Most handheld scanners can type what they read, as if from a keyboard, usually ending
 * with Enter. They type far faster than a person: a few milliseconds per character. So
 * characters closer together than [maxGapMs] build one code, and the code ends at Enter or
 * Tab, or after [idleMs] with nothing more (for scanners set up without an ending key).
 * Anything shorter than [minLength] is dropped as a stray key press.
 *
 * Plain Kotlin, no Android types, so it can be tested on the JVM.
 */
class WedgeBuffer(
    private val maxGapMs: Long = 300,
    val idleMs: Long = 150,
    private val minLength: Int = 4,
) {
    private val buffer = StringBuilder()
    private var lastAt = 0L

    /** A typed character. Starts a new code when the previous one is too old. */
    fun onChar(c: Char, nowMs: Long) {
        if (buffer.isNotEmpty() && nowMs - lastAt > maxGapMs) buffer.clear()
        buffer.append(c)
        lastAt = nowMs
    }

    /** Enter or Tab: the code if one was being typed, else null. */
    fun onTerminator(): String? = take()

    /** Called [idleMs] after the last character: the code, if it's complete. */
    fun onIdle(nowMs: Long): String? =
        if (buffer.isNotEmpty() && nowMs - lastAt >= idleMs) take() else null

    val isCollecting: Boolean get() = buffer.isNotEmpty()

    private fun take(): String? {
        val code = buffer.toString().trim()
        buffer.clear()
        return code.takeIf { it.length >= minLength }
    }
}
