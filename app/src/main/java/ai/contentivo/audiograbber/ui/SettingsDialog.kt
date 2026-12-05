package ai.contentivo.audiograbber.ui

import ai.contentivo.audiograbber.App
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Transcript quality, language and auto-transcribe. Every change is saved straight away. */
@Composable
fun SettingsDialog(app: App, onDismiss: () -> Unit) {
    val settings by app.settings.data.collectAsStateWithLifecycle()
    var languageMenuOpen by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SectionLabel("Transcript quality")
                for (model in app.catalog.models) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = model.id == settings.modelId,
                                role = Role.RadioButton,
                                onClick = { app.settings.update { it.copy(modelId = model.id) } },
                            )
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = model.id == settings.modelId, onClick = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(model.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                model.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text(
                    "Each quality level downloads its speech model once, the first time it is used.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(16.dp))
                SectionLabel("Language spoken")
                Box {
                    OutlinedButton(onClick = { languageMenuOpen = true }) {
                        Text(app.catalog.languages.firstOrNull { it.code == settings.language }?.label ?: settings.language)
                    }
                    DropdownMenu(expanded = languageMenuOpen, onDismissRequest = { languageMenuOpen = false }) {
                        for (language in app.catalog.languages) {
                            DropdownMenuItem(
                                text = { Text(language.label) },
                                onClick = {
                                    languageMenuOpen = false
                                    app.settings.update { it.copy(language = language.code) }
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = settings.autoTranscribe,
                            role = Role.Switch,
                            onValueChange = { on -> app.settings.update { it.copy(autoTranscribe = on) } },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Transcribe automatically", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Start a transcript as soon as each recording is saved.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = settings.autoTranscribe, onCheckedChange = null)
                }
            }
        },
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}
