package com.fritz.gilomonitor.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.fritz.gilomonitor.MainActivity
import com.fritz.gilomonitor.R
import com.fritz.gilomonitor.sync.SyncScheduler

class GitMonTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val status = getSharedPreferences("gitmon_tile", Context.MODE_PRIVATE)
            .getString("status", "No recent builds") ?: "No recent builds"
        qsTile?.apply {
            label = "GitMon"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = status
            state = if (status == "All passed") Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            contentDescription = "GitMon status: $status"
            icon = Icon.createWithResource(this@GitMonTileService, R.drawable.ic_tile)
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        SyncScheduler.refresh(this)
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        fun requestRefresh(context: Context) {
            TileService.requestListeningState(context, ComponentName(context, GitMonTileService::class.java))
        }
    }
}
