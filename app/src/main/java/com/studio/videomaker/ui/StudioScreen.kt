package com.studio.videomaker.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.studio.videomaker.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.studio.videomaker.data.AiRouter
import com.studio.videomaker.data.ExportHelper
import com.studio.videomaker.data.GitHubRenderClient
import com.studio.videomaker.data.KeyVault
import com.studio.videomaker.data.EventLogger
import kotlinx.coroutines.launch
import java.io.File

private val StudioBackground = Color(0xFF080D18)
private val StudioSurface = Color(0xFF111A2B)
private val StudioSurfaceRaised = Color(0xFF172338)
private val StudioText = Color(0xFFF3F6FC)
private val StudioMuted = Color(0xFF91A0B8)
private val StudioAccent = Color(0xFF8B7CFF)
private val StudioCyan = Color(0xFF55D6E8)
private val StudioBorder = Color(0xFF26344C)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(
    vault: KeyVault,
    router: AiRouter,
    ghClient: GitHubRenderClient,
    logger: EventLogger
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showKeysDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var showClearLogsConfirmation by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var pat by remember { mutableStateOf(vault.githubPat) }
    var gemini by remember { mutableStateOf(vault.geminiKey) }
    var groq by remember { mutableStateOf(vault.groqKey) }
    var openRouter by remember { mutableStateOf(vault.openRouterKey) }
    var exportTreeUri by remember { mutableStateOf(vault.exportTreeUri) }
    var topic by remember { mutableStateOf("") }
    var jobJson by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Your studio is ready. Start with an idea.") }
    var isGeneratingPlan by remember { mutableStateOf(false) }
    var isRendering by remember { mutableStateOf(false) }
    val busy = isGeneratingPlan || isRendering
    var stage by remember { mutableStateOf("Ready") }
    var lastExportUri by remember { mutableStateOf<Uri?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            vault.exportTreeUri = uri.toString()
            exportTreeUri = uri.toString()
            status = "Export location updated."
        }
    }

    if (showLogsDialog) {
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            title = { Text("Diagnostic logs") },
            text = { Text(logger.all(), modifier = Modifier.verticalScroll(rememberScrollState()), fontSize = 11.sp) },
            confirmButton = { TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, logger.all()) }
                context.startActivity(Intent.createChooser(send, "Share diagnostic logs"))
            }) { Text("Export / share") } },
            dismissButton = { TextButton(onClick = { showClearLogsConfirmation = true }) { Text("Clear history") } }
        )
    }

    if (showClearLogsConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearLogsConfirmation = false },
            title = { Text("Clear diagnostic history?") },
            text = { Text("This permanently removes saved diagnostic events from this device. Export or share them first if you may need them later.") },
            confirmButton = { TextButton(onClick = {
                logger.clear()
                logger.log("INFO", "Diagnostics", "History cleared by user after confirmation")
                showClearLogsConfirmation = false
                showLogsDialog = false
            }) { Text("Clear permanently") } },
            dismissButton = { TextButton(onClick = { showClearLogsConfirmation = false }) { Text("Cancel") } }
        )
    }

    if (showKeysDialog) {
        Dialog(onDismissRequest = { showKeysDialog = false }) {
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(28.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder)
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Connections", color = StudioText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text("Your provider credentials", color = StudioMuted, fontSize = 12.sp)
                        }
                        TextButton(onClick = { showKeysDialog = false }) { Text("Close", color = StudioMuted) }
                    }
                    KeyField("GitHub token", pat) { pat = it }
                    KeyField("Gemini API key", gemini) { gemini = it }
                    KeyField("Groq API key", groq) { groq = it }
                    KeyField("OpenRouter API key", openRouter) { openRouter = it }
                    Text(
                        "Prototype note: credentials are stored on this device. A production release should move privileged GitHub access behind a secure backend.",
                        color = StudioMuted, fontSize = 11.sp, lineHeight = 16.sp
                    )
                    Button(
                        onClick = {
                            vault.githubPat = pat
                            vault.geminiKey = gemini
                            vault.groqKey = groq
                            vault.openRouterKey = openRouter
                            showKeysDialog = false
                            status = "Connections saved on this device."
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = StudioAccent),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Save connections", color = Color.White, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            background = StudioBackground,
            surface = StudioSurface,
            onBackground = StudioText,
            onSurface = StudioText,
            primary = StudioAccent
        )
    ) {
        Scaffold(
            containerColor = StudioBackground,
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Image(
                                painter = painterResource(R.drawable.ic_motion_logo),
                                contentDescription = "MOTION app logo",
                                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(11.dp))
                            )
                            Column {
                                Text("MOTION", color = StudioText, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                                Text("AI VIDEO STUDIO", color = StudioMuted, fontSize = 9.sp, letterSpacing = 1.6.sp)
                            }
                        }
                    },
                    actions = {
                        TextButton(onClick = { showLogsDialog = true }) { Text("Logs", color = StudioCyan) }
                        TextButton(onClick = { showKeysDialog = true }) { Text("⚙ Settings", color = StudioText, fontWeight = FontWeight.SemiBold) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = StudioBackground)
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("CREATE SOMETHING", color = StudioCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.2.sp)
                    Text("Ideas into videos.", color = StudioText, fontSize = 31.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp)
                    Text("Build a vertical reel with AI, then render it in your studio.", color = StudioMuted, fontSize = 14.sp, lineHeight = 21.sp)
                }

                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder)
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("01", color = StudioAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(10.dp))
                            Text("Your video idea", color = StudioText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("9:16  •  VERTICAL", color = StudioMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedTextField(
                            value = topic,
                            onValueChange = { topic = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("e.g. 5 habits that build confidence", color = StudioMuted) },
                            label = { Text("What should the reel be about?") },
                            minLines = 3,
                            shape = RoundedCornerShape(16.dp),
                            colors = studioFieldColors()
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Render quality", color = StudioText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("720p preview · faster generation", color = StudioMuted, fontSize = 11.sp)
                            }
                            Surface(color = Color(0xFF242347), shape = RoundedCornerShape(10.dp)) {
                                Text("720p", modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = StudioCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    isGeneratingPlan = true
                                    stage = "Preparing script"
                                    status = "Generating scenes and narration…"
                                    val planStartedMs = System.currentTimeMillis()
                                    logger.log("INFO", "AI", "Plan generation started")
                                    try {
                                        jobJson = router.generateJobJson(topic.trim(), "preview_720p")
                                        val planDurationMs = System.currentTimeMillis() - planStartedMs
                                        stage = "Script ready"
                                        status = "Your video plan is ready. Review it, then render."
                                        logger.log("SUCCESS", "AI", "Plan generated in ${planDurationMs}ms; JSON characters: " + jobJson.length)
                                    } catch (e: Exception) {
                                        stage = "Needs attention"
                                        status = "Script generation failed: ${e.message}"
                                        logger.log("ERROR", "AI", "Plan generation failed: " + e.javaClass.simpleName + ": " + e.message)
                                    } finally { isGeneratingPlan = false }
                                }
                            },
                            enabled = !busy && topic.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StudioAccent, disabledContainerColor = Color(0xFF3B3B55))
                        ) {
                            Text("✦   Generate video plan", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }

                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = StudioSurfaceRaised),
                    border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder)
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("02", color = StudioCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(10.dp))
                            Text("Render your reel", color = StudioText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                        Text("The renderer creates your scenes, voiceover and final MP4.", color = StudioMuted, fontSize = 12.sp, lineHeight = 18.sp)
                        Button(
                            onClick = {
                                scope.launch {
                                    isRendering = true
                                    val pipelineStartedMs = System.currentTimeMillis()
                                    logger.log("INFO", "Render", "Render pipeline started")
                                    stage = "Uploading"
                                    try {
                                        status = "Sending your video plan to the renderer…"
                                        val uploadStartedMs = System.currentTimeMillis()
                                        ghClient.uploadJobJson("jobs/current_job.json", jobJson, "Render video from Android studio")
                                        logger.log("SUCCESS", "GitHub", "Job JSON upload duration: ${System.currentTimeMillis() - uploadStartedMs}ms")
                                        stage = "Queueing render"
                                        status = "Starting cloud render…"
                                        val dispatchStartedMs = System.currentTimeMillis()
                                        ghClient.dispatchBuildReel("preview_720p")
                                        logger.log("SUCCESS", "GitHub", "Workflow dispatch duration: ${System.currentTimeMillis() - dispatchStartedMs}ms")
                                        val runMatchStartedMs = System.currentTimeMillis()
                                        val runId = ghClient.waitForLatestRunId(pipelineStartedMs)
                                        logger.log("SUCCESS", "GitHub", "Workflow run detected: " + runId + "; run-match duration: ${System.currentTimeMillis() - runMatchStartedMs}ms")
                                        stage = "Rendering"
                                        status = "Rendering scenes and narration…"
                                        val renderWaitStartedMs = System.currentTimeMillis()
                                        val conclusion = ghClient.pollRunConclusion(runId)
                                        logger.log(if (conclusion == "success") "SUCCESS" else "ERROR", "Renderer", "Workflow conclusion: " + conclusion + "; queue+render wait: ${System.currentTimeMillis() - renderWaitStartedMs}ms; workflow_id: " + runId)
                                        if (conclusion != "success") {
                                            stage = "Render failed"
                                            status = "Cloud render finished with: $conclusion"
                                            return@launch
                                        }
                                        stage = "Downloading"
                                        status = "Downloading your finished MP4…"
                                        val zipFile = File(context.cacheDir, "reel_${runId}.zip")
                                        val rawMp4 = File(context.cacheDir, "reel_${runId}.mp4")
                                        val downloadStartedMs = System.currentTimeMillis()
                                        ghClient.downloadArtifactZip(runId, zipFile)
                                        logger.log("SUCCESS", "Artifacts", "Artifact download duration: ${System.currentTimeMillis() - downloadStartedMs}ms; bytes: " + zipFile.length())
                                        val extractStartedMs = System.currentTimeMillis()
                                        ghClient.extractMp4(zipFile, rawMp4)
                                        logger.log("SUCCESS", "Artifacts", "MP4 extraction duration: ${System.currentTimeMillis() - extractStartedMs}ms; bytes: " + rawMp4.length())
                                        val fileName = "motion_reel_${System.currentTimeMillis()}.mp4"
                                        val exportStartedMs = System.currentTimeMillis()
                                        val savedUri = ExportHelper.saveMp4(context, rawMp4, exportTreeUri, fileName)
                                        logger.log("SUCCESS", "Export", "Export duration: ${System.currentTimeMillis() - exportStartedMs}ms")
                                        lastExportUri = savedUri
                                        stage = "Complete"
                                        status = "Your reel is ready and saved to your device."
                                        logger.log("SUCCESS", "Export", "MP4 saved: " + fileName + "; total pipeline duration: ${System.currentTimeMillis() - pipelineStartedMs}ms; workflow_id: " + runId)
                                    } catch (e: Exception) {
                                        stage = "Needs attention"
                                        status = "Render error: ${e.message}"
                                        logger.log("ERROR", "Render", "Pipeline failed: " + e.javaClass.simpleName + ": " + e.message)
                                    } finally { isRendering = false }
                                }
                            },
                            enabled = !busy && jobJson.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = Color(0xFF07131D), disabledContainerColor = Color(0xFF344452))
                        ) {
                            if (isRendering) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(if (isRendering) "Rendering…" else "▶   Render video", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(if (stage == "Complete") StudioCyan else StudioAccent))
                            Spacer(Modifier.width(8.dp))
                            Text(stage.uppercase(), color = StudioMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        }
                        Text(status, color = StudioText, fontSize = 12.sp, lineHeight = 18.sp)
                        if (lastExportUri != null) {
                            Divider(color = StudioBorder)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(lastExportUri, "video/mp4")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "Preview reel"))
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text("Preview") }
                                Button(
                                    onClick = {
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "video/mp4"
                                            putExtra(Intent.EXTRA_STREAM, lastExportUri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "Share reel"))
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = StudioAccent)
                                ) { Text("Share") }
                            }
                        }
                    }
                }

                Surface(
                    color = StudioSurface,
                    shape = RoundedCornerShape(18.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder)
                ) {
                    Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Export location", color = StudioText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(if (exportTreeUri.isBlank()) "Default: Downloads / Motion Studio" else "Custom folder selected", color = StudioMuted, fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = { folderPicker.launch(null) }, shape = RoundedCornerShape(11.dp)) {
                                Text("Choose", fontSize = 12.sp)
                            }
                        }
                    }
                }

                Surface(
                    color = StudioSurface,
                    shape = RoundedCornerShape(18.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder)
                ) {
                    Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Advanced job JSON", color = StudioText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { showAdvanced = !showAdvanced }) {
                                Text(if (showAdvanced) "Hide" else "Edit", color = StudioCyan)
                            }
                        }
                        if (showAdvanced) {
                            OutlinedTextField(
                                value = jobJson,
                                onValueChange = { jobJson = it },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 7,
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp, color = StudioText),
                                shape = RoundedCornerShape(12.dp),
                                colors = studioFieldColors()
                            )
                        } else {
                            Text(if (jobJson.isBlank()) "Generate a plan to see the scene data here." else "Scene plan generated. Open Edit to inspect or adjust the JSON.", color = StudioMuted, fontSize = 11.sp)
                        }
                    }
                }

                Text("MOTION STUDIO  •  CREATE WITH INTENTION", color = Color(0xFF64738D), fontSize = 9.sp, letterSpacing = 1.3.sp, modifier = Modifier.padding(bottom = 16.dp))
            }
        }
    }
}

@Composable
private fun KeyField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(13.dp),
        colors = studioFieldColors()
    )
}

@Composable
private fun studioFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = StudioText,
    unfocusedTextColor = StudioText,
    focusedBorderColor = StudioAccent,
    unfocusedBorderColor = StudioBorder,
    focusedLabelColor = StudioAccent,
    unfocusedLabelColor = StudioMuted,
    cursorColor = StudioCyan
)
