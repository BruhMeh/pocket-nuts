package com.brumeh.pocketnuts.tdp

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * What the charge limit did, for the device report: one line per change, with the level it came at. Kept by
 * the app, since the system log may be gone in minutes with a game open. Lasts as long as the process.
 */
class ChargeHistory(private val now: () -> LocalDateTime = LocalDateTime::now) {
    private val lines = ArrayDeque<String>()
    private var last: String? = null

    @Synchronized fun add(level: Int, state: String) {
        if (state == last) return
        last = state
        if (lines.size == MAX) lines.removeFirst()
        lines += "${now().format(TIME)} level=$level $state"
    }

    @Synchronized fun text() = lines.joinToString("\n")

    companion object {
        const val MAX = 40
        private val TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    }
}
