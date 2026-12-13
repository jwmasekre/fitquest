package com.fitquest.game

import kotlin.math.floor
import kotlin.math.pow

/** Old School RuneScape experience curve: level 15 = 2,411 XP, level 99 = 13,034,431 XP. */
object XpTable {
    const val MAX_LEVEL = 99

    /** thresholds[L] = XP needed to reach level L (index 0 unused). */
    private val thresholds: LongArray = LongArray(MAX_LEVEL + 1).also { t ->
        var points = 0.0
        t[1] = 0
        for (level in 1 until MAX_LEVEL) {
            points += floor(level + 300.0 * 2.0.pow(level / 7.0))
            t[level + 1] = floor(points / 4).toLong()
        }
    }

    fun xpForLevel(level: Int): Long = thresholds[level.coerceIn(1, MAX_LEVEL)]

    fun levelForXp(xp: Double): Int {
        var level = 1
        while (level < MAX_LEVEL && xp >= thresholds[level + 1]) level++
        return level
    }

    /** 0.0..1.0 progress through the current level. */
    fun progressInLevel(xp: Double): Float {
        val level = levelForXp(xp)
        if (level >= MAX_LEVEL) return 1f
        val start = thresholds[level].toDouble()
        val end = thresholds[level + 1].toDouble()
        return ((xp - start) / (end - start)).toFloat().coerceIn(0f, 1f)
    }
}
