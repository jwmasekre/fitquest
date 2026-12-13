package com.fitquest.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.fitquest.game.Balance
import java.time.Duration
import java.time.Instant

data class EnergyTotals(val totalKcal: Double, val activeKcal: Double, val distanceM: Double)

data class CardioSession(
    val id: String,
    val title: String,
    val start: Instant,
    val end: Instant,
    val recordedDistanceM: Double,
) {
    val minutes: Double get() = Duration.between(start, end).seconds / 60.0
    val travelMeters: Double get() = minutes * Balance.CARDIO_TRAVEL_METERS_PER_MINUTE
}

class HealthRepository(private val context: Context) {

    private val client: HealthConnectClient by lazy { HealthConnectClient.getOrCreate(context) }

    val corePermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
    )

    /** Needed for the WorkManager sync to read while the app is closed. Not supported on every device. */
    val allPermissions: Set<String> = corePermissions + BACKGROUND_READ_PERMISSION

    fun sdkStatus(): Int = HealthConnectClient.getSdkStatus(context)
    fun isAvailable(): Boolean = sdkStatus() == HealthConnectClient.SDK_AVAILABLE

    suspend fun hasCorePermissions(): Boolean =
        isAvailable() && client.permissionController.getGrantedPermissions().containsAll(corePermissions)

    suspend fun readTotals(start: Instant, end: Instant): EnergyTotals {
        val result = client.aggregate(
            AggregateRequest(
                metrics = setOf(
                    TotalCaloriesBurnedRecord.ENERGY_TOTAL,
                    ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                    DistanceRecord.DISTANCE_TOTAL,
                ),
                timeRangeFilter = TimeRangeFilter.between(start, end),
            )
        )
        return EnergyTotals(
            totalKcal = result[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories ?: 0.0,
            activeKcal = result[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories ?: 0.0,
            distanceM = result[DistanceRecord.DISTANCE_TOTAL]?.inMeters ?: 0.0,
        )
    }

    private suspend fun distanceBetween(start: Instant, end: Instant): Double =
        client.aggregate(
            AggregateRequest(setOf(DistanceRecord.DISTANCE_TOTAL), TimeRangeFilter.between(start, end))
        )[DistanceRecord.DISTANCE_TOTAL]?.inMeters ?: 0.0

    /**
     * Cardio sessions with (almost) no recorded distance: bike trainer, rower, elliptical...
     * Sessions that did record distance already moved the player via normal sync, so they're excluded.
     */
    suspend fun readStationaryCardio(since: Instant, until: Instant): List<CardioSession> {
        val records = client.readRecords(
            ReadRecordsRequest(ExerciseSessionRecord::class, TimeRangeFilter.between(since, until))
        ).records
        return records
            .filter { it.exerciseType in CARDIO_TYPES }
            .map { rec ->
                CardioSession(
                    id = rec.metadata.id,
                    title = rec.title ?: CARDIO_TYPES.getValue(rec.exerciseType),
                    start = rec.startTime,
                    end = rec.endTime,
                    recordedDistanceM = distanceBetween(rec.startTime, rec.endTime),
                )
            }
            .filter { it.recordedDistanceM < Balance.STATIONARY_DISTANCE_THRESHOLD_M }
    }

    companion object {
        const val BACKGROUND_READ_PERMISSION = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"

        val CARDIO_TYPES: Map<Int, String> = mapOf(
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY to "Stationary bike",
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE to "Rowing machine",
            ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL to "Elliptical",
            ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE to "Stair climber",
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL to "Treadmill",
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL to "Pool swim",
            ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING to "HIIT",
        )
    }
}
