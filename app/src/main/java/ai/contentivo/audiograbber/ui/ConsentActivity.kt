package ai.contentivo.audiograbber.ui

import ai.contentivo.audiograbber.GrabberState
import ai.contentivo.audiograbber.R
import ai.contentivo.audiograbber.service.GrabberService
import android.Manifest
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * An invisible screen with one job: get the user's permission, then start the recording.
 *
 * Android only hands out the capture permission through a system prompt that an Activity must
 * launch, and it must be asked again for every recording. Both the app's record button and the
 * quick-settings tile come through here, so there is a single way a recording can begin.
 */
class ConsentActivity : ComponentActivity() {

    private val permissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // Notifications are optional; the audio permission is not.
            if (hasPermission(Manifest.permission.RECORD_AUDIO)) askToCapture() else finishWith(R.string.need_audio_permission)
        }

    private val captureRequest =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val permission = result.data
            if (result.resultCode == RESULT_OK && permission != null) {
                ContextCompat.startForegroundService(this, GrabberService.recordIntent(this, result.resultCode, permission))
                finish()
            } else {
                finishWith(R.string.capture_declined)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // re-created mid-prompt: the pending result still arrives
        if (GrabberState.recording.value != null) {
            finish()
            return
        }

        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filterNot(::hasPermission)

        if (wanted.isEmpty()) askToCapture() else permissionRequest.launch(wanted.toTypedArray())
    }

    private fun askToCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val prompt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Ask for the whole device, so audio from every app is included.
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        captureRequest.launch(prompt)
    }

    private fun hasPermission(name: String): Boolean =
        ContextCompat.checkSelfPermission(this, name) == PackageManager.PERMISSION_GRANTED

    private fun finishWith(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }
}
