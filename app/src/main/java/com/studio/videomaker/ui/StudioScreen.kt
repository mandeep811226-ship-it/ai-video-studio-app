package com.studio.videomaker.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.studio.videomaker.data.AiRouter
import com.studio.videomaker.data.ExportHelper
import com.studio.videomaker.data.GitHubRenderClient
import com.studio.videomaker.data.KeyVault
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(
    vault: KeyVault,
    router: AiRouter,
    ghClient: GitHubRenderClient
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showKeysDialog by remember { mutableStateOf(false) }
    var pat by remember { mutableStateOf(vault.githubPat) }
    var gemini by remember { mutableStateOf(vault.geminiKey) }
    var groq by remember { mutableStateOf(vault.groqKey) }
    var openRouter by remember { mutableStateOf(vault.openRouterKey) }

    var exportTreeUri by remember { mutableStateOf(vault.exportTreeUri) }
    var quality by remember { mutableStateOf("preview_720p") }
    var topic by remember { mutableStateOf("3 habits that double your focus") }
    var jobJson by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Idle — exports to Downloads/AIVideoStudio unless folder chosen") }
    var busy by remember { mutableStateOf(false) }
    var lastExportUri by remember { mutableStateOf<Uri?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            vault.exportTreeUri = uri.toString()
            exportTreeUri = uri.toString()
            status = "Export folder updated."
        }
    }

    if (showKeysDialog) {
        Dialog(onDismissRequest = { showKeysDialog = false }) {
            androidx.compose.material3.Surface(shape = androidx.compose.material3.MaterialTheme.shapes.large) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("API Keys & PAT")
                        IconButton(onClick = { showKeysDialog = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    }
                    OutlinedTextField(
                        value = pat,
                        onValueChange = { pat = it },
                        label = { Text("GitHub Fine-Grained PAT") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = gemini,
                        onValueChange = { gemini = it },
                        label = { Text("Google AI Studio Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = groq,
                        onValueChange = { groq = it },
                        label = { Text("Groq API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = openRouter,
                        onValueChange = { openRouter = it },
                        label = { Text("OpenRouter API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            vault.githubPat = pat
                            vault.geminiKey = gemini
                            vault.groqKey = groq
                            vault.openRouterKey = openRouter
                            showKeysDialog = false
                            status = "Keys saved locally."
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save & Close")
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AI Video Studio") },
                actions = {
                    IconButton(onClick = { showKeysDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Keys")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = quality == "preview_720p",
                    onClick = { quality = "preview_720p" },
                    label = { Text("720p") }
                )
                FilterChip(
                    selected = quality == "final_1080p",
                    onClick = { quality = "final_1080p" },
                    label = { Text("1080p") }
                )
                OutlinedButton(onClick = { folderPicker.launch(null) }) {
                    Text(if (exportTreeUri.isBlank()) "Choose Folder" else "Change Folder")
                }
            }

            OutlinedTextField(
                value = topic,
                onValueChange = { topic = it },
                label = { Text("Reel Topic") },
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            status = "Generating script JSON..."
                            try {
                                jobJson = router.generateJobJson(topic, quality)
                                status = "Script ready. Review or tap Render."
                            } catch (e: Exception) {
                                status = "AI error: ${e.message}"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Generate")
                }

                Button(
                    enabled = !busy && jobJson.isNotBlank(),
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                val startMs = System.currentTimeMillis()
                                status = "Uploading current_job.json..."
                                ghClient.uploadJobJson("jobs/current_job.json", jobJson, "Update job from app")

                                status = "Dispatching build-reel ($quality)..."
                                ghClient.dispatchBuildReel(quality)

                                val runId = ghClient.waitForLatestRunId(startMs)
                                status = "Rendering + TTS in cloud (run #$runId)..."
                                val conclusion = ghClient.pollRunConclusion(runId)
                                if (conclusion != "success") {
                                    status = "Render failed: $conclusion"
                                    return@launch
                                }

                                val zipFile = File(context.cacheDir, "reel.zip")
                                val rawMp4 = File(context.cacheDir, "output.mp4")
                                status = "Downloading artifact..."
                                ghClient.downloadArtifactZip(runId, zipFile)
                                ghClient.extractMp4(zipFile, rawMp4)

                                val fileName = "reel_${System.currentTimeMillis()}.mp4"
                                val savedUri = ExportHelper.saveMp4(context, rawMp4, exportTreeUri, fileName)
                                lastExportUri = savedUri
                                status = "Saved to: $savedUri"
                            } catch (e: Exception) {
                                status = "Error: ${e.message}"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Render")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    enabled = lastExportUri != null,
                    onClick = {
                        val uri = lastExportUri ?: return@OutlinedButton
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "video/mp4")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "Preview Reel"))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Preview")
                }

                OutlinedButton(
                    enabled = lastExportUri != null,
                    onClick = {
                        val uri = lastExportUri ?: return@OutlinedButton
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "video/mp4"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share Reel"))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Share")
                }
            }

            OutlinedTextField(
                value = jobJson,
                onValueChange = { jobJson = it },
                label = { Text("current_job.json") },
                minLines = 8,
                modifier = Modifier.fillMaxWidth()
            )

            Text("Status: $status")
        }
    }
}
