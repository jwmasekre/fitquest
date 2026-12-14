package com.fitquest.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.fitquest.MainActivity
import com.fitquest.R
import com.fitquest.game.GameEvent

class Notifier(private val context: Context) {

    @SuppressLint("MissingPermission") // checked in canPost()
    fun post(events: List<GameEvent>) {
        if (!canPost()) return
        val manager = NotificationManagerCompat.from(context)
        events.filter { it.notify }.forEach { event ->
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(event.title)
                .setContentText(event.body)
                .setContentIntent(openAppIntent())
                .setAutoCancel(true)
                .setGroup(GROUP)
                .build()
            manager.notify(notificationId(event), notification)
        }
    }

    private fun canPost(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /** One notification per skill / destination, so repeat level-ups replace rather than stack. */
    private fun notificationId(event: GameEvent): Int = when (event) {
        is GameEvent.LevelUp -> 1_000 + event.skill.ordinal
        is GameEvent.Arrived -> 2_000
        is GameEvent.ItemsGained -> 3_000 // one "inventory full" notification, replaced each time
        is GameEvent.JobComplete -> 4_000 + Math.floorMod(event.activityId.hashCode(), 1_000)
        is GameEvent.Defeated -> 5_000
        is GameEvent.BuildingComplete -> 6_000 + Math.floorMod(event.buildingId.hashCode(), 1_000)
        is GameEvent.StructureRuined -> 7_000 + Math.floorMod(event.buildingId.hashCode(), 1_000)
        is GameEvent.HomeMoved -> 8_000
        is GameEvent.Kills -> 9_000
        is GameEvent.QuestComplete -> 10_000
        is GameEvent.BuffExpired -> 11_000 + Math.floorMod(event.potionId.hashCode(), 1_000)
    }

    companion object {
        const val CHANNEL_ID = "game_events"
        private const val GROUP = "com.fitquest.EVENTS"

        fun createChannel(context: Context) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.channel_events),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.channel_events_desc) }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
