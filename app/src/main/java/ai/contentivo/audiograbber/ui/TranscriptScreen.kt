@file:OptIn(ExperimentalMaterial3Api::class)

package ai.contentivo.audiograbber.ui

import ai.contentivo.audiograbber.App
import ai.contentivo.audiograbber.Format
import ai.contentivo.audiograbber.GrabberState
import ai.contentivo.audiograbber.Naming
import ai.contentivo.audiograbber.audio.MediaFiles
import ai.contentivo.audiograbber.data.Recording
import ai.contentivo.audiograbber.data.TranscriptState
import ai.contentivo.audiograbber.service.GrabberService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** One recording: play it, read its transcript, and rename, share or delete it. */
@Composable
fun TranscriptScreen(app: App, recording: Recording, onBack: () -> Unit) {
    val context = LocalContext.current
    val jobs by GrabberState.jobs.collectAsStateWithLifecycle()
    val job = jobs[recording.id]
    val busy = job != null

    val player = remember(recording.uri) { AudioPlayer(context.applicationContext, Uri.parse(recording.uri)) }
    DisposableEffect(player) { onDispose { player.release() } }

    var menuOpen by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val hasText = recording.state == TranscriptState.DONE && recording.segments.isNotEmpty()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(recording.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (hasText) {
                        IconButton(onClick = { shareText(context, recording) }) {
                            Icon(Icons.Filled.Share, contentDescription = "Share transcript")
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (hasText) {
                                DropdownMenuItem(
                                    text = { Text("Copy transcript") },
                                    onClick = { menuOpen = false; copyText(context, recording) },
                                )
                            }
                            if (recording.state != TranscriptState.NONE) {
                                DropdownMenuItem(
                                    text = { Text("Transcribe again") },
                                    enabled = !busy,
                                    onClick = { menuOpen = false; startTranscription(context, recording.id) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Share audio") },
                                onClick = { menuOpen = false; shareAudio(context, recording) },
                            )
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                enabled = !busy,
                                onClick = { menuOpen = false; renaming = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                enabled = !busy,
                                onClick = { menuOpen = false; deleting = true },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PlayerBar(player, recording)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            when {
                job != null -> CenteredMessage {
                    JobIndicator(job, Modifier.size(40.dp))
                    Spacer(Modifier.height(16.dp))
                    Text(job.fraction?.let { "${job.label} ${(it * 100).toInt()}%" } ?: job.label)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "This runs on your phone. You can leave the app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = { context.startService(GrabberService.cancelIntent(context, recording.id)) }) {
                        Text("Cancel")
                    }
                }
                recording.state == TranscriptState.NONE -> CenteredMessage {
                    Text("No transcript yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { startTranscription(context, recording.id) }) { Text("Transcribe") }
                }
                recording.state == TranscriptState.FAILED -> CenteredMessage {
                    Text("Transcription failed", color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        recording.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { startTranscription(context, recording.id) }) { Text("Try again") }
                }
                recording.segments.isEmpty() -> CenteredMessage {
                    Text("No speech was found in this recording", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(recording.segments) { segment ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClickLabel = "Play from here") { player.playFrom(segment.startMs) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = Format.clock(segment.startMs),
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(56.dp).padding(top = 2.dp),
                            )
                            Text(segment.text, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }

    if (renaming) {
        RenameDialog(
            current = recording.title,
            onDismiss = { renaming = false },
            onConfirm = { title ->
                renaming = false
                rename(app, recording, title)
            },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this recording?") },
            text = { Text("The audio and its transcript are removed from this phone. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    player.release()
                    MediaFiles.delete(context.contentResolver, Uri.parse(recording.uri))
                    app.store.delete(recording.id)
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PlayerBar(player: AudioPlayer, recording: Recording) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FilledTonalButton(onClick = { player.toggle() }) { Text(if (player.isPlaying) "Pause" else "Play") }
        Column(Modifier.weight(1f)) {
            Text(
                text = "${Format.dateTime(recording.startedAt)} · ${Format.clock(recording.durationMs)} · ${Format.size(recording.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val problem = player.error
            Text(
                text = problem ?: "Music › AudioGrabber › ${recording.fileName}",
                style = MaterialTheme.typography.bodySmall,
                color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CenteredMessage(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) { content() }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Plays one recording. Compose redraws when [isPlaying] or [error] change. */
private class AudioPlayer(private val context: Context, private val uri: Uri) {

    var isPlaying by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private var player: MediaPlayer? = null

    fun toggle() {
        val active = ready() ?: return
        if (active.isPlaying) {
            active.pause()
            isPlaying = false
        } else {
            active.start()
            isPlaying = true
        }
    }

    fun playFrom(positionMs: Long) {
        val active = ready() ?: return
        active.seekTo(positionMs.toInt())
        active.start()
        isPlaying = true
    }

    fun release() {
        player?.release()
        player = null
        isPlaying = false
    }

    private fun ready(): MediaPlayer? {
        player?.let { return it }
        val created = MediaPlayer()
        return try {
            created.setDataSource(context, uri)
            created.prepare()
            created.setOnCompletionListener { isPlaying = false }
            player = created
            error = null
            created
        } catch (e: Exception) {
            created.release()
            error = "The audio file can't be opened. It may have been moved or deleted."
            null
        }
    }
}

private fun rename(app: App, recording: Recording, newTitle: String) {
    val title = newTitle.trim()
    if (title.isEmpty() || title == recording.title) return
    val wanted = Naming.renamed(recording.fileName, title)
    val renamed = MediaFiles.rename(app.contentResolver, Uri.parse(recording.uri), wanted)
    app.store.save(recording.copy(title = title, fileName = if (renamed) wanted else recording.fileName))
}

private fun shareText(context: Context, recording: Recording) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, recording.title)
        .putExtra(Intent.EXTRA_TEXT, Format.transcriptText(recording.title, recording.segments))
    context.startActivity(Intent.createChooser(send, "Share transcript"))
}

private fun shareAudio(context: Context, recording: Recording) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("audio/mp4")
        .putExtra(Intent.EXTRA_STREAM, Uri.parse(recording.uri))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share audio"))
}

private fun copyText(context: Context, recording: Recording) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText(recording.title, Format.transcriptText(recording.title, recording.segments)))
    Toast.makeText(context, "Transcript copied", Toast.LENGTH_SHORT).show()
}
