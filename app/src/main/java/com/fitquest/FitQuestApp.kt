package com.fitquest

import android.app.Application
import com.fitquest.notify.Notifier
import com.fitquest.sync.SyncWorker

class FitQuestApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.createChannel(this)
        SyncWorker.schedule(this)
    }
}
