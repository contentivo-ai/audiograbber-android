package ai.contentivo.audiograbber.service

import ai.contentivo.audiograbber.GrabberState
import ai.contentivo.audiograbber.ui.ConsentActivity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * The "Record audio" button in the phone's quick-settings shade, so a recording can be started
 * and stopped without leaving the app that is playing.
 */
class RecordTile : TileService() {

    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = if (GrabberState.recording.value != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        if (GrabberState.recording.value != null) {
            // The service is running while a recording exists, so this start cannot be refused.
            runCatching { startService(GrabberService.stopIntent(this)) }
            return
        }
        val consent = Intent(this, ConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, consent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(consent)
        }
    }

    companion object {
        /** Asks Android to redraw the tile after recording starts or stops. */
        fun refresh(context: Context) {
            runCatching { TileService.requestListeningState(context, ComponentName(context, RecordTile::class.java)) }
        }
    }
}
