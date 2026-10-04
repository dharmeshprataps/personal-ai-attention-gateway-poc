package com.example.personalaigateway

import java.util.concurrent.ConcurrentHashMap

object RecentMessageTracker {
    private val arrivals = ConcurrentHashMap<String, MutableList<Long>>()

    @Synchronized
    fun record(key: String, now: Long = System.currentTimeMillis()): Int {
        val recent = arrivals.getOrPut(key) { mutableListOf() }
        recent.removeIf { now - it > PocConfig.REPEAT_WINDOW_MS }
        recent += now
        return recent.size
    }
}
