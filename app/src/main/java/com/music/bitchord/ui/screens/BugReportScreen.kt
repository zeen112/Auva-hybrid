package com.music.bitchord.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.BugReportType
import com.music.bitchord.data.ErrorReporter
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BugReportScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val crashPolicy by ErrorReporter.crashPolicy.collectAsStateWithLifecycle()
    var type by remember { mutableStateOf(BugReportType.OTHER) }
    var description by remember { mutableStateOf("") }
    var image by remember { mutableStateOf<Uri?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var showResult by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        image = it
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.bug_report_title))
        Text(
            text = stringResource(R.string.bug_report_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!ErrorReporter.destinationConfigured()) {
            Text(
                text = stringResource(R.string.bug_report_not_configured),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = type.label,
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.bug_report_type)) },
                leadingIcon = { Icon(Icons.Rounded.BugReport, contentDescription = null) },
                modifier = Modifier.fillMaxWidth().clickable { menuExpanded = true },
            )
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                BugReportType.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text("${option.icon}  ${option.label}") },
                        onClick = {
                            type = option
                            menuExpanded = false
                        },
                    )
                }
            }
        }
        OutlinedTextField(
            value = description,
            onValueChange = { description = it.take(3_000) },
            label = { Text(stringResource(R.string.bug_report_details)) },
            placeholder = { Text(stringResource(R.string.bug_report_details_hint)) },
            minLines = 5,
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = { imagePicker.launch("image/*") }) {
            Icon(Icons.Rounded.AttachFile, contentDescription = null)
            Text(
                text = if (image == null) stringResource(R.string.bug_report_add_image)
                else stringResource(R.string.bug_report_change_image),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        image?.let { selected ->
            AsyncImage(
                model = selected,
                contentDescription = stringResource(R.string.bug_report_image_preview),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
        }
        Text(
            text = stringResource(
                R.string.bug_report_metadata_notice,
                crashPolicy.localizedPolicy(),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (sending) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Button(
            onClick = {
                sending = true
                resultMessage = null
                scope.launch {
                    val result = ErrorReporter.submitBugReport(context, type, description, image)
                    resultMessage = result.fold(
                        onSuccess = { context.getString(R.string.bug_report_sent) },
                        onFailure = { it.message ?: context.getString(R.string.bug_report_failed) },
                    )
                    showResult = true
                    sending = false
                }
            },
            enabled = !sending && ErrorReporter.destinationConfigured() && description.trim().length >= 10,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Rounded.Send, contentDescription = null)
            Text(stringResource(R.string.bug_report_send), modifier = Modifier.padding(start = 8.dp))
        }
    }

    if (showResult) {
        AlertDialog(
            onDismissRequest = { showResult = false },
            title = { Text(stringResource(R.string.bug_report_title)) },
            text = { Text(resultMessage.orEmpty()) },
            confirmButton = {
                TextButton(onClick = { showResult = false }) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
}

@Composable
private fun com.music.bitchord.data.CrashReportPolicy.localizedPolicy(): String = when (this) {
    com.music.bitchord.data.CrashReportPolicy.ALWAYS -> stringResource(R.string.crash_policy_always)
    com.music.bitchord.data.CrashReportPolicy.ASK -> stringResource(R.string.crash_policy_ask)
    com.music.bitchord.data.CrashReportPolicy.NEVER -> stringResource(R.string.crash_policy_never)
}
