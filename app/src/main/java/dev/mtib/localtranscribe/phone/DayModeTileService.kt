package dev.mtib.localtranscribe.phone

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.mtib.localtranscribe.R
import dev.mtib.localtranscribe.core.RecordingController

/** Quick settings tile: one tap starts or stops the all-day recording (and the ears for Jarvis). */
class DayModeTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val active = RecordingController.dayMode.value || RecordingController.storedDayMode(this)
        qsTile?.apply {
            state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = getString(R.string.app_name)
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val active = RecordingController.dayMode.value || RecordingController.storedDayMode(this)
        if (active) {
            RecordingService.stop(this)
        } else {
            if (!isLocked) {
                // Unlocking first is required for the microphone foreground service on Android 12+.
                unlockAndRun { RecordingService.start(this, dayMode = true) }
            } else {
                RecordingService.start(this, dayMode = true)
            }
        }
        qsTile?.apply {
            state = if (active) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            updateTile()
        }
    }
}
