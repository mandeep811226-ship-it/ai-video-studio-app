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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.FileProvider
import androidx.media3.common.util.UnstableApi
import com.studio.videomaker.data.AiRouter
import com.studio.videomaker.data.ExportHelper
import com.studio.videomaker.data.GitHubRenderClient
import com.studio.videomaker.data.KeyVault
import com.studio.videomaker.data.LocalMediaRecord
import com.studio.videomaker.data.LocalMediaStore
import com.studio.videomaker.data.LocalRenderEngine
import com.studio.videomaker.data.LocalProjectStore
import com.studio.videomaker.data.RenderRequest
import com.studio.videomaker.data.EventLogger
import kotlinx.coroutines.launch
import java.io.File

private const val ACTIVE_RENDER_PREFS = "motion_active_render"
private const val PREF_REQUEST_ID = "request_id"
private const val PREF_BRANCH = "branch"
private const val PREF_DIGEST = "payload_sha256"
private const val PREF_RUN_ID = "run_id"

private val StudioBackground = Color(0xFF080D18)
private val StudioSurface = Color(0xFF111A2B)
private val StudioSurfaceRaised = Color(0xFF172338)
private val StudioText = Color(0xFFF3F6FC)
private val StudioMuted = Color(0xFF91A0B8)
private val StudioAccent = Color(0xFF8B7CFF)
private val StudioCyan = Color(0xFF55D6E8)
private val StudioBorder = Color(0xFF26344C)

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
fun StudioScreen(
    vault: KeyVault,
    router: AiRouter,
    ghClient: GitHubRenderClient,
    logger: EventLogger
) {
    val context = LocalContext.current
    val activeProject = remember(context) { LocalProjectStore(context).getOrCreateActiveProject() }
    val scope = rememberCoroutineScope()
    val renderPrefs = remember(context) {
        context.getSharedPreferences(ACTIVE_RENDER_PREFS, android.content.Context.MODE_PRIVATE)
    }
    var activeRequestId by remember { mutableStateOf(renderPrefs.getString(PREF_REQUEST_ID, "").orEmpty()) }
    var activeBranch by remember { mutableStateOf(renderPrefs.getString(PREF_BRANCH, "").orEmpty()) }
    var activeDigest by remember { mutableStateOf(renderPrefs.getString(PREF_DIGEST, "").orEmpty()) }
    var activeRunId by remember { mutableStateOf(renderPrefs.getLong(PREF_RUN_ID, 0L)) }

    var showKeysDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var showDiscardRenderDialog by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var showEditor by remember { mutableStateOf(false) }
    var pat by remember { mutableStateOf(vault.githubPat) }
    var gemini by remember { mutableStateOf(vault.geminiKey) }
    var groq by remember { mutableStateOf(vault.groqKey) }
    var openRouter by remember { mutableStateOf(vault.openRouterKey) }
    var exportTreeUri by remember { mutableStateOf(vault.exportTreeUri) }
    var topic by remember { mutableStateOf("") }
    var jobJson by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (activeRequestId.isNotBlank()) "A render request was restored. You can resume checking it." else "Your studio is ready. Start with an idea.") }
    var isGeneratingPlan by remember { mutableStateOf(false) }
    var isRendering by remember { mutableStateOf(false) }
    val busy = isGeneratingPlan || isRendering
    var stage by remember { mutableStateOf(if (activeRequestId.isNotBlank()) "Render saved" else "Ready") }
    var lastExportUri by remember { mutableStateOf<Uri?>(null) }
    var localMediaRecords by remember { mutableStateOf<List<LocalMediaRecord>>(emptyList()) }
    var mediaImportBusy by remember { mutableStateOf(false) }
    var localRenderingMediaId by remember { mutableStateOf<String?>(null) }
    var lastLocalRender by remember { mutableStateOf<LocalRenderEngine.RenderResult?>(null) }

    fun persistActiveRender(requestId: String, branch: String, digest: String, runId: Long) {
        renderPrefs.edit().putString(PREF_REQUEST_ID, requestId).putString(PREF_BRANCH, branch)
            .putString(PREF_DIGEST, digest).putLong(PREF_RUN_ID, runId).commit()
        activeRequestId = requestId
        activeBranch = branch
        activeDigest = digest
        activeRunId = runId
    }

    fun clearActiveRender() {
        renderPrefs.edit().clear().commit()
        activeRequestId = ""
        activeBranch = ""
        activeDigest = ""
        activeRunId = 0L
    }

    suspend fun continueActiveRender() {
        isRendering = true
        val pipelineStartedMs = System.currentTimeMillis()
        logger.log("INFO", "Render", "Render resume/check started")
        try {
            val request = if (activeRequestId.isBlank()) {
                stage = "Uploading"
                status = "Sending your video plan to the renderer…"
                val created = ghClient.createRenderRequest(jobJson, "preview_720p")
                persistActiveRender(created.requestId, created.branch, created.payloadSha256, 0L)
                logger.log("SUCCESS", "GitHub", "Saved request_id=${created.requestId}; branch=${created.branch}; digest=${created.payloadSha256}")
                created
            } else {
                require(activeBranch.isNotBlank() && activeDigest.isNotBlank()) { "Saved render metadata is incomplete." }
                RenderRequest(activeRequestId, activeBranch, "jobs/requests/$activeRequestId.json", activeDigest)
            }
            var runId = activeRunId
            if (runId <= 0L) {
                stage = "Queueing render"
                status = "Starting or resuming cloud render…"
                runId = ghClient.dispatchBuildReel(request, "preview_720p")
                persistActiveRender(request.requestId, request.branch, request.payloadSha256, runId)
                logger.log("SUCCESS", "GitHub", "Saved workflow run_id=$runId for request_id=${request.requestId}")
            }
            stage = "Rendering"
            status = "Checking GitHub run $runId…"
            val waitStarted = System.currentTimeMillis()
            val conclusion = ghClient.pollRunConclusion(runId)
            logger.log(if (conclusion == "success") "SUCCESS" else "INFO", "Renderer",
                "Workflow check result=$conclusion; wait_ms=${System.currentTimeMillis() - waitStarted}; run_id=$runId")
            if (conclusion == "timeout") {
                stage = "Still running"
                status = "This check window ended. Your request ID, branch, digest and run ID remain saved. Tap Check run again."
                return
            }
            if (conclusion != "success") {
                clearActiveRender()
                val readableConclusion = conclusion.replaceFirstChar { it.uppercase() }
                stage = if (conclusion == "cancelled") "Render cancelled" else "Render failed"
                status = "Cloud render $readableConclusion (run #$runId). The saved request was cleared; you can start a new video."
                logger.log("WARN", "Renderer", "Terminal workflow conclusion=$conclusion; cleared saved request; run_id=$runId")
                return
            }
            stage = "Downloading"
            status = "Downloading your finished MP4…"
            val zipFile = File(context.cacheDir, "reel_${runId}.zip")
            val rawMp4 = File(context.cacheDir, "reel_${runId}.mp4")
            ghClient.downloadArtifactZip(runId, zipFile)
            ghClient.extractAndVerifyMp4(zipFile, rawMp4, request, runId)
            val fileName = "motion_reel_${System.currentTimeMillis()}.mp4"
            val savedUri = ExportHelper.saveMp4(context, rawMp4, exportTreeUri, fileName)
            runCatching { ghClient.deleteRequestBranch(request.branch) }
                .onFailure { logger.log("WARN", "GitHub", "Export succeeded; branch cleanup failed: ${it.message}") }
            lastExportUri = savedUri
            clearActiveRender()
            stage = "Complete"
            status = "Your reel is ready and saved to your device."
            logger.log("SUCCESS", "Export", "MP4 saved: $fileName; run_id=$runId; total_ms=${System.currentTimeMillis() - pipelineStartedMs}")
        } catch (e: Exception) {
            stage = "Needs attention"
            status = "Render error: ${e.message}. Saved render details are retained when available."
            logger.log("ERROR", "Render", "Pipeline failed: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            isRendering = false
        }
    }

    LaunchedEffect(Unit) {
        localMediaRecords = LocalMediaStore(context).listMedia(activeProject.projectId)
        lastLocalRender = LocalRenderEngine.latestRender(context, activeProject)
        if (lastLocalRender != null) {
            logger.log("INFO", "Local renderer", "Restored latest local export: ${lastLocalRender!!.outputFile.name}")
        }
    }

    fun renderLocally(media: LocalMediaRecord) {
        if (localRenderingMediaId != null) return
        localRenderingMediaId = media.mediaId
        stage = "Rendering locally"
        status = "Rendering ${media.displayName} on this device. Source media is not uploaded."
        logger.log("INFO", "Local renderer", "Started local render for media_id=${media.mediaId}")
        scope.launch {
            val startedAt = System.currentTimeMillis()
            try {
                val result = LocalRenderEngine.renderSingleSourceVideo(context, activeProject, media)
                lastLocalRender = result
                stage = "Local render complete"
                status = "Saved ${result.outputFile.name} locally (${result.sizeBytes / 1_048_576} MB)."
                logger.log("SUCCESS", "Local renderer", "Completed ${result.outputFile.name}; duration_ms=${result.durationMs}; sha256=${result.sha256}; elapsed_ms=${System.currentTimeMillis() - startedAt}; source_uploaded=false")
            } catch (error: Exception) {
                stage = "Local render failed"
                status = "Local render failed: ${error.message}"
                logger.log("ERROR", "Local renderer", "${error.javaClass.simpleName}: ${error.message}")
            } finally {
                localRenderingMediaId = null
            }
        }
    }

    fun openLocalRender(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/mp4")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        }.onFailure {
            status = "Could not open the rendered video: ${it.message}"
            logger.log("ERROR", "Local renderer", "Open output failed: ${it.message}")
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            mediaImportBusy = true
            status = "Importing video into local project storage…"
            scope.launch {
                try {
                    val record = LocalMediaStore(context).importVideo(activeProject.projectId, uri)
                    localMediaRecords = LocalMediaStore(context).listMedia(activeProject.projectId)
                    status = "Video imported locally: ${record.displayName}"
                    logger.log("SUCCESS", "Local media", "Imported ${record.displayName}; bytes=${record.sizeBytes}; sha256=${record.sha256}")
                } catch (error: Exception) {
                    status = "Local video import failed: ${error.message}"
                    logger.log("ERROR", "Local media", "Import failed: ${error.javaClass.simpleName}: ${error.message}")
                } finally {
                    mediaImportBusy = false
                }
            }
        }
    }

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

    if (showEditor) {
        EditorWorkspace(
            projectId = activeProject.projectId,
            projectName = activeProject.name,
            mediaRecords = localMediaRecords,
            onClose = { showEditor = false }
        )
        return
    }

    if (showDiscardRenderDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardRenderDialog = false },
            title = { Text("Discard saved render?") },
            text = { Text("This clears the saved request so you can start a new video. The renderer request branch will also be deleted if possible.") },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardRenderDialog = false
                    val branchToDelete = activeBranch
                    clearActiveRender()
                    stage = "Ready"
                    status = "Saved render discarded. You can start a new video."
                    if (branchToDelete.isNotBlank()) {
                        scope.launch {
                            runCatching { ghClient.deleteRequestBranch(branchToDelete) }
                                .onFailure { logger.log("WARN", "GitHub", "Discarded render; request branch cleanup failed for $branchToDelete: ${it.message}") }
                        }
                    }
                }) { Text("Discard render") }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardRenderDialog = false }) { Text("Keep render") }
            }
        )
    }

    if (showLogsDialog) {
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            title = { Text("Diagnostic logs") },
            text = { Text(logger.all(), modifier = Modifier.verticalScroll(rememberScrollState()), fontSize = 11.sp) },
            confirmButton = { TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, logger.all()) }
                context.startActivity(Intent.createChooser(send, "Share diagnostic logs"))
            }) { Text("Share logs") } },
            dismissButton = { TextButton(onClick = { logger.clear(); logger.log("INFO", "Diagnostics", "Log history cleared"); showLogsDialog = false }) { Text("Clear") } }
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
                    colors = CardDefaults.cardColors(containerColor = StudioSurfaceRaised),
                    border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder)
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("LOCAL PROJECT MEDIA", color = StudioText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text("Videos stay on this device. No cloud upload.", color = StudioMuted, fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = { videoPicker.launch(arrayOf("video/*")) }, enabled = !mediaImportBusy, shape = RoundedCornerShape(11.dp)) {
                                if (mediaImportBusy) CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                                else Text("Import video", fontSize = 12.sp)
                            }
                        }
                        if (localMediaRecords.isEmpty()) {
                            Text("No video imported yet. Choose a video to copy it into local project storage.", color = StudioMuted, fontSize = 12.sp)
                        } else {
                            Divider(color = StudioBorder)
                            localMediaRecords.forEach { media ->
                                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Text(media.displayName, color = StudioText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${media.durationMs?.let { "${it / 1000}s" } ?: "Duration unavailable"}  •  ${media.width ?: "?"} × ${media.height ?: "?"}  •  ${media.sizeBytes / 1_048_576} MB", color = StudioMuted, fontSize = 11.sp)
                                    Text("Stored privately on device · SHA-256 recorded", color = StudioCyan, fontSize = 10.sp)
                                    Button(onClick = { renderLocally(media) }, enabled = localRenderingMediaId == null && !mediaImportBusy, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(11.dp), colors = ButtonDefaults.buttonColors(containerColor = StudioAccent)) {
                                        if (localRenderingMediaId == media.mediaId) {
                                            CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.White)
                                            Spacer(Modifier.width(8.dp))
                                            Text("Rendering on device…")
                                        } else Text("Render locally")
                                    }
                                }
                                Divider(color = StudioBorder)
                            }
                            lastLocalRender?.let { result ->
                                Text("Latest local export", color = StudioText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("${result.outputFile.name} · ${result.durationMs / 1000}s · ${result.width} × ${result.height}", color = StudioMuted, fontSize = 11.sp)
                                OutlinedButton(onClick = { openLocalRender(result.outputFile) }, modifier = Modifier.fillMaxWidth()) { Text("Play rendered video") }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = { showEditor = true },
                    enabled = localMediaRecords.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Open editing workspace  →", fontWeight = FontWeight.SemiBold)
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
                            onClick = { scope.launch { continueActiveRender() } },
                            enabled = !busy && (jobJson.isNotBlank() || activeRequestId.isNotBlank()),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = Color(0xFF07131D), disabledContainerColor = Color(0xFF344452))
                        ) {
                            if (isRendering) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(
                                when {
                                    isRendering -> "Checking render…"
                                    activeRequestId.isNotBlank() -> "▶   Resume saved render"
                                    else -> "▶   Render video"
                                },
                                fontWeight = FontWeight.Bold, fontSize = 14.sp
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(if (stage == "Complete") StudioCyan else StudioAccent))
                            Spacer(Modifier.width(8.dp))
                            Text(stage.uppercase(), color = StudioMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        }
                        Text(status, color = StudioText, fontSize = 12.sp, lineHeight = 18.sp)
                        if (activeRequestId.isNotBlank() && !isRendering) {
                            OutlinedButton(
                                onClick = { showDiscardRenderDialog = true },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("Discard saved render") }
                        }
                        if (activeRunId > 0L && !isRendering) {
                            OutlinedButton(
                                onClick = { scope.launch { continueActiveRender() } },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("Check run again · #$activeRunId") }
                        }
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