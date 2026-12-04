package com.fritz.gilomonitor

import android.app.Application
import com.fritz.gilomonitor.sync.SyncScheduler

class GitMonApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SyncScheduler.schedule(this)
    }
}
