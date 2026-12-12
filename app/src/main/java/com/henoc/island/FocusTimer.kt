package com.henoc.island

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.max

/** Minuteur focus (type Pomodoro) partagé entre l'écran de réglages et la pilule. */
object FocusTimer {
    var totalMs = 0L
        private set
    var active = false
        private set
    var paused = false
        private set

    private var endAt = 0L
    private var remainingAtPause = 0L
    private val h = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            if (!active || paused) return
            if (remaining() <= 0L) {
                active = false
                IslandBus.timerChanged()
                IslandBus.timerFinished()
                return
            }
            IslandBus.timerChanged()
            h.postDelayed(this, 500)
        }
    }

    private fun now() = SystemClock.elapsedRealtime()

    fun remaining(): Long = if (paused) remainingAtPause else max(0L, endAt - now())

    fun start(minutes: Int) {
        totalMs = minutes * 60_000L
        endAt = now() + totalMs
        active = true
        paused = false
        h.removeCallbacks(tick)
        h.post(tick)
    }

    fun togglePause() {
        if (!active) return
        if (paused) {
            endAt = now() + remainingAtPause
            paused = false
            h.post(tick)
        } else {
            remainingAtPause = remaining()
            paused = true
            h.removeCallbacks(tick)
        }
        IslandBus.timerChanged()
    }

    fun stop() {
        active = false
        paused = false
        h.removeCallbacks(tick)
        IslandBus.timerChanged()
    }

    fun progress(): Float = if (totalMs == 0L) 0f else 1f - remaining().toFloat() / totalMs

    fun label(): String {
        val s = (remaining() + 999) / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}
