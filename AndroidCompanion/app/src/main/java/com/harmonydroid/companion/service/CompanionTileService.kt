package com.harmonydroid.companion.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * 控制中心快捷磁贴：一键启停 HarmonyDroid 无线服务，无需打开 App 页面。
 */
class CompanionTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val running = CompanionServiceState.state.value.isRunning
        if (running) {
            CompanionForegroundService.stop(this)
            updateTile(active = false)
        } else {
            CompanionForegroundService.start(this)
            updateTile(active = true)
        }
    }

    private fun syncTileState() {
        updateTile(active = CompanionServiceState.state.value.isRunning)
    }

    private fun updateTile(active: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(com.harmonydroid.companion.R.string.tile_label)
        tile.subtitle = if (active) {
            CompanionServiceState.state.value.addressLabel ?: "无线连接已开启"
        } else {
            "点击开启无线连接"
        }
        tile.updateTile()
    }
}
