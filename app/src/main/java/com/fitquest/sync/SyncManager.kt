package com.fitquest.sync

import android.content.Context
import com.fitquest.data.gameStore
import com.fitquest.game.DayLedger
import com.fitquest.game.GameEngine
import com.fitquest.game.GameEvent
import com.fitquest.health.EnergyTotals
import com.fitquest.health.HealthRepository
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pulls new health data into the game.
 *
 * Rather than "everything since last sync" (which misses watch data that arrives late), it re-reads
 * the full totals for yesterday and today and credits only the difference from what's already
 * been credited for each day (the ledger).
 */
class SyncManager(context: Context) {
    private val health = HealthRepository(context)
    private val store = context.gameStore
    private val engine = GameEngine()

    suspend fun sync(now: Instant = Instant.now()): List<GameEvent> {
        if (!health.hasCorePermissions()) return emptyList()

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val startedAt = Instant.ofEpochMilli(store.data.first().startedAtEpochMs)

        // Read outside the DataStore transaction: Health Connect calls can be slow.
        val readings: Map<String, EnergyTotals> = listOf(today.minusDays(1), today).mapNotNull { day ->
            val from = maxOf(day.atStartOfDay(zone).toInstant(), startedAt)
            val to = minOf(day.plusDays(1).atStartOfDay(zone).toInstant(), now)
            if (from.isBefore(to)) day.toString() to health.readTotals(from, to) else null
        }.toMap()

        var events: List<GameEvent> = emptyList()
        store.updateData { state ->
            var dTotal = 0.0
            var dActive = 0.0
            var dDist = 0.0
            val ledger = state.ledger.toMutableMap()
            for ((day, t) in readings) {
                val prev = ledger[day] ?: DayLedger()
                dTotal += (t.totalKcal - prev.totalKcal).coerceAtLeast(0.0)
                dActive += (t.activeKcal - prev.activeKcal).coerceAtLeast(0.0)
                dDist += (t.distanceM - prev.distanceM).coerceAtLeast(0.0)
                ledger[day] = DayLedger(
                    totalKcal = maxOf(prev.totalKcal, t.totalKcal),
                    activeKcal = maxOf(prev.activeKcal, t.activeKcal),
                    distanceM = maxOf(prev.distanceM, t.distanceM),
                )
            }
            val keepFrom = today.minusDays(2).toString()
            val pruned = ledger.filterKeys { it >= keepFrom } // ISO dates sort lexically

            val result = engine.applyEnergy(
                state.copy(ledger = pruned, lastSyncEpochMs = now.toEpochMilli(), healthLinked = true),
                totalKcal = dTotal,
                activeKcal = dActive,
                distanceM = dDist,
                nowMs = now.toEpochMilli(),
            )
            events = result.events
            result.state
        }
        return events
    }
}
