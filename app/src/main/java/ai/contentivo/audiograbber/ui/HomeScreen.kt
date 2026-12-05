@file:OptIn(ExperimentalMaterial3Api::class)

package ai.contentivo.audiograbber.ui

import ai.contentivo.audiograbber.App
import ai.contentivo.audiograbber.Format
import ai.contentivo.audiograbber.GrabberState
import ai.contentivo.audiograbber.JobStatus
import ai.contentivo.audiograbber.RecordingStatus
import ai.contentivo.audiograbber.data.Recording
import ai.contentivo.audiograbber.data.TranscriptState
import ai.contentivo.audiograbber.service.GrabberService
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

/** Asks the background service to transcribe a recording. */
fun startTranscription(context: Context, id: String, language: String? = null) {
    ContextCompat.startForegroundService(context, GrabberService.transcribeIntent(context, id, language))
}

@Composable
fun HomeScreen(app: App, recordings: List<Recording>, onOpen: (String) -> Unit, onSettings: () -> Unit) {
    val status by GrabberState.recording.collectAsStateWithLifecycle()
    val jobs by GrabberState.jobs.collectAsStateWithLifecycle()
    val message by GrabberState.message.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AudioGrabber", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                RecorderPanel(
                    status = status,
                    message = message,
                    onToggle = {
                        if (status == null) {
                            context.startActivity(Intent(context, ConsentActivity::class.java))
                        } else {
                            context.startService(GrabberService.stopIntent(context))
                        }
                    },
                )
            }
            item {
                Text(
                    text = if (recordings.isEmpty()) "No recordings yet" else "Recent",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                )
            }
            items(recordings, key = { it.id }) { recording ->
                RecordingRow(
                    recording = recording,
                    job = jobs[recording.id],
                    onOpen = { onOpen(recording.id) },
                    onTranscribe = { startTranscription(context, recording.id) },
                )
            }
        }
    }
}

@Composable
private fun RecorderPanel(status: RecordingStatus?, message: String?, onToggle: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RecordButton(recording = status != null, onClick = onToggle)
        Spacer(Modifier.height(18.dp))
        if (status != null) {
            ElapsedTime(startedElapsedMs = status.startedElapsedMs)
            Spacer(Modifier.height(12.dp))
            LevelMeter(level = status.level)
            Spacer(Modifier.height(12.dp))
            Text(
                text = if (status.silent) {
                    "No sound yet. Play something. If this stays, the app that is playing blocks capture."
                } else {
                    "Recording what's playing. Switch to your video; stop from here or the notification."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (status.silent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        } else {
            Text(
                text = "Tap to record what your phone is playing",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (message != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
        }
    }
}

/** An orange circle that becomes a rounded square while recording. */
@Composable
private fun RecordButton(recording: Boolean, onClick: () -> Unit) {
    val innerSize by animateDpAsState(if (recording) 46.dp else 92.dp, label = "size")
    val corner by animateIntAsState(if (recording) 22 else 50, label = "corner")
    Box(
        modifier = Modifier
            .size(132.dp)
            .clip(CircleShape)
            .border(3.dp, Orange.copy(alpha = 0.35f), CircleShape)
            .clickable(
                role = Role.Button,
                onClickLabel = if (recording) "Stop recording" else "Start recording",
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(innerSize).clip(RoundedCornerShape(percent = corner)).background(Orange))
    }
}

@Composable
private fun ElapsedTime(startedElapsedMs: Long) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(startedElapsedMs) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(250)
        }
    }
    Text(
        text = Format.clock(now - startedElapsedMs),
        style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.Light,
    )
}

@Composable
private fun LevelMeter(level: Float) {
    val shown by animateFloatAsState(level.coerceIn(0f, 1f), label = "level")
    Box(
        modifier = Modifier
            .fillMaxWidth(0.6f)
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(shown).background(Orange))
    }
}

@Composable
private fun RecordingRow(recording: Recording, job: JobStatus?, onOpen: () -> Unit, onTranscribe: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = recording.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = job?.label
                    ?: "${Format.dateTime(recording.startedAt)} · ${Format.clock(recording.durationMs)} · ${Format.size(recording.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        when {
            job != null -> JobIndicator(job, Modifier.padding(end = 12.dp).size(22.dp))
            recording.state == TranscriptState.DONE -> Text(
                text = "Transcript",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            else -> TextButton(onClick = onTranscribe) {
                Text(if (recording.state == TranscriptState.FAILED) "Retry" else "Transcribe")
            }
        }
    }
}

/** A ring that fills when the progress is known and spins when it is not. */
@Composable
fun JobIndicator(job: JobStatus, modifier: Modifier = Modifier) {
    val fraction = job.fraction
    if (fraction == null) {
        CircularProgressIndicator(modifier = modifier, strokeWidth = 2.5.dp)
    } else {
        CircularProgressIndicator(progress = { fraction }, modifier = modifier, strokeWidth = 2.5.dp)
    }
}
