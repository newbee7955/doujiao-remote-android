package com.doujiao.remote.session

/** Main-thread admission of a user-initiated HTTP lease request, before a guard exists. */
internal class TrustedRequestLifecycle {
    var foreground = false
        private set
    private var generation = 0
    private var pending: Int? = null
    fun resume() { foreground = true }
    fun begin(): Int? = if (foreground && pending == null) (++generation).also { pending = it } else null
    fun current(attempt: Int) = foreground && pending == attempt
    fun finish(attempt: Int) { if (pending == attempt) pending = null }
    fun invalidate() { pending = null }
    fun pause(): Boolean {
        foreground = false
        val wasPending = pending != null
        invalidate()
        return wasPending
    }
}
