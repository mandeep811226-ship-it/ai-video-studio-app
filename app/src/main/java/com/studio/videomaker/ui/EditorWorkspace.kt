package com.studio.videomaker.ui

import android.net.Uri
import android.content.Intent
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.studio.videomaker.data.LocalMediaRecord
import com.studio.videomaker.data.LocalTimelineRenderer
import com.studio.videomaker.data.TimelineRenderClip
import androidx.media3.common.util.UnstableApi
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val EditBg = Color(0xFF08090D)
private val EditPanel = Color(0xFF17191F)
private val EditTile = Color(0xFF252832)
private val EditText = Color(0xFFF4F5F7)
private val EditMuted = Color(0xFF9297A3)
private val EditPurple = Color(0xFF21D4E8)
private val EditCyan = Color(0xFF21D4E8)

private data class TimelineClip(
    val clipId: String,
    val mediaId: String,
    val startMs: Long,
    val endMs: Long
)

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
fun EditorWorkspace(
    projectId: String,
    projectName: String,
    mediaRecords: List<LocalMediaRecord>,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val draftFile = remember(projectId) {
        File(File(File(context.filesDir, "projects"), projectId), "edit-draft-v1.json")
    }
    val coroutineScope = rememberCoroutineScope()
    var isExporting by remember { mutableStateOf(false) }
    var exportStatus by remember { mutableStateOf("") }
    var latestExportFile by remember { mutableStateOf<File?>(null) }
    var showTextDialog by remember { mutableStateOf(false) }
    var newText by remember { mutableStateOf("") }
    var activeEditControl by remember { mutableStateOf<String?>(null) }
    var imageOverlayOpacity by remember(projectId) { mutableStateOf(loadImageOverlayOpacity(draftFile)) }
    var textSizePx by remember(projectId) { mutableStateOf(loadDraftInt(draftFile, "text_size_px", 54).coerceIn(18, 120)) }
    var textOpacity by remember(projectId) { mutableStateOf(loadDraftFloat(draftFile, "text_opacity", 1f).coerceIn(0f, 1f)) }
    val clips = remember(projectId) {
        mutableStateListOf<TimelineClip>().apply { addAll(loadDraft(draftFile, projectId, mediaRecords)) }
    }
    var selectedClipId by remember { mutableStateOf(clips.firstOrNull()?.clipId) }
    var isPlaying by remember { mutableStateOf(false) }
    var playheadMs by remember { mutableStateOf(0L) }
    var showTrim by remember { mutableStateOf(false) }
    var trimCheckpointCaptured by remember { mutableStateOf(false) }
    var draftStatus by remember { mutableStateOf("Saved on device") }
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var timelineZoom by remember { mutableStateOf(1f) }
    val timelineScrollState = rememberScrollState()
    var fullscreenPreview by remember { mutableStateOf(false) }
    var activePanel by remember { mutableStateOf("Edit") }
    var selectedFilter by remember(projectId) { mutableStateOf("Original") }
    var adjustSection by remember(projectId) { mutableStateOf("Customize") }
    val adjustmentValues = remember(projectId) { androidx.compose.runtime.mutableStateMapOf<String, Float>().apply {
        put("Brightness", 0f); put("Contrast", 1f); put("Saturation", 1f)
        put("Exposure", 0f); put("Highlights", 0f); put("Shadows", 0f)
        put("Blacks", 0f); put("Temperature", 0f); put("Hue", 0f)
        put("Fade", 0f); put("Vignette", 0f); put("Grain", 0f)
    } }
    val overlayItems = remember(projectId) { mutableStateListOf<String>().apply { addAll(loadTextLayers(draftFile)) } }
    val imageOverlayPaths = remember(projectId) { mutableStateListOf<String>().apply { addAll(loadImageOverlays(draftFile)) } }
    val adjustmentByClip = remember(projectId) { androidx.compose.runtime.mutableStateMapOf<String, Map<String, Float>>().apply { putAll(loadClipAdjustments(draftFile)) } }
    LaunchedEffect(selectedClipId) {
        adjustmentValues.keys.toList().forEach { key ->
            adjustmentValues[key] = when (key) {
                "Contrast", "Saturation", "Speed", "Volume" -> 1f
                else -> 0f
            }
        }
        selectedClipId?.let { clipId -> adjustmentByClip[clipId]?.let { saved -> adjustmentValues.putAll(saved) } }
    }
    val undoStack = remember(projectId) { mutableStateListOf<List<TimelineClip>>() }
    val redoStack = remember(projectId) { mutableStateListOf<List<TimelineClip>>() }
    val selectedIndex = clips.indexOfFirst { it.clipId == selectedClipId }
    val selectedClip = clips.getOrNull(selectedIndex)
    val selectedMedia = mediaRecords.firstOrNull { it.mediaId == selectedClip?.mediaId }
    val selectedDuration = selectedClip?.let { (it.endMs - it.startMs).coerceAtLeast(1L) } ?: 1L

    LaunchedEffect(clips.toList(), adjustmentByClip.toMap(), overlayItems.toList(), imageOverlayPaths.toList(), imageOverlayOpacity, textSizePx, textOpacity) {
        runCatching {
            draftFile.parentFile?.mkdirs()
            val json = JSONObject()
                .put("schema_version", "motion-edit-draft-v1")
                .put("project_id", projectId)
                .put("clips", JSONArray().apply {
                    clips.forEach { clip ->
                        put(JSONObject().put("clip_id", clip.clipId).put("media_id", clip.mediaId)
                            .put("start_ms", clip.startMs).put("end_ms", clip.endMs))
                    }
                })
                .put("clip_adjustments", JSONObject().apply {
                    adjustmentByClip.forEach { (clipId, values) ->
                        put(clipId, JSONObject().apply { values.forEach { (key, value) -> put(key, value.toDouble()) } })
                    }
                })
                .put("text_layers", JSONArray().apply { overlayItems.forEach { put(it) } })
                .put("image_overlays", JSONArray().apply { imageOverlayPaths.forEach { put(it) } })
                .put("image_overlay_opacity", imageOverlayOpacity.toDouble())
                .put("text_size_px", textSizePx)
                .put("text_opacity", textOpacity.toDouble())
            val temp = File(draftFile.parentFile, ".edit-draft-v1.tmp")
            temp.writeText(json.toString(2), Charsets.UTF_8)
            check(temp.renameTo(draftFile) || (draftFile.delete() && temp.renameTo(draftFile)))
        }.onSuccess { draftStatus = "Saved on device" }
            .onFailure { draftStatus = "Save failed" }
    }

    LaunchedEffect(isPlaying, selectedClipId) {
        while (isPlaying) {
            val view = videoView
            if (view != null && view.isPlaying) {
                val absolute = view.currentPosition.toLong()
                playheadMs = (absolute - (selectedClip?.startMs ?: 0L)).coerceIn(0L, selectedDuration)
                if (absolute >= (selectedClip?.endMs ?: Long.MAX_VALUE)) {
                    view.pause()
                    view.seekTo(selectedClip?.startMs?.toInt() ?: 0)
                    isPlaying = false
                    playheadMs = 0L
                }
            }
            delay(150L)
        }
    }

    fun checkpoint() {
        undoStack.add(clips.toList())
        if (undoStack.size > 40) undoStack.removeAt(0)
        redoStack.clear()
    }
    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.add(clips.toList())
        val previous = undoStack.removeAt(undoStack.lastIndex)
        clips.clear(); clips.addAll(previous)
        selectedClipId = clips.firstOrNull()?.clipId
        playheadMs = 0L
        isPlaying = false
    }
    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(clips.toList())
        val next = redoStack.removeAt(redoStack.lastIndex)
        clips.clear(); clips.addAll(next)
        selectedClipId = clips.firstOrNull()?.clipId
        playheadMs = 0L
        isPlaying = false
    }
    fun selectClip(clip: TimelineClip) {
        isPlaying = false
        videoView?.pause()
        selectedClipId = clip.clipId
        playheadMs = 0L
    }
    fun addMedia(media: LocalMediaRecord) {
        val duration = media.durationMs ?: 0L
        if (duration < 200L) return
        checkpoint()
        val clip = TimelineClip(UUID.randomUUID().toString(), media.mediaId, 0L, duration)
        clips.add(clip)
        selectClip(clip)
    }
    fun splitAtPlayhead() {
        val clip = selectedClip ?: return
        val splitAt = clip.startMs + playheadMs
        if (splitAt - clip.startMs < 250L || clip.endMs - splitAt < 250L) return
        checkpoint()
        val second = clip.copy(clipId = UUID.randomUUID().toString(), startMs = splitAt)
        clips[selectedIndex] = clip.copy(endMs = splitAt)
        clips.add(selectedIndex + 1, second)
        selectClip(second)
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val overlayDir = File(File(File(context.filesDir, "projects"), projectId), "overlays")
                check(overlayDir.mkdirs() || overlayDir.isDirectory) { "Could not create overlay folder" }
                val extension = context.contentResolver.getType(uri)?.substringAfter("/")?.substringBefore(";")?.take(8) ?: "img"
                val target = File(overlayDir, "overlay-${UUID.randomUUID()}.$extension")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                } ?: error("Could not read selected image")
                require(target.length() > 0L) { "Selected image is empty" }
                imageOverlayPaths.add(target.absolutePath)
                exportStatus = "Photo overlay added to timeline"
            }.onFailure { exportStatus = "Photo import failed: ${it.message}" }
        }
    }

    Scaffold(
        containerColor = EditBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(projectName, color = EditText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(" ", color = EditMuted, fontSize = 1.sp)
                    }
                },
                navigationIcon = { IconButton(onClick = onClose) { Text("×", color = EditText, fontSize = 28.sp) } },
                actions = {
                    TextButton(enabled = !isExporting && clips.isNotEmpty(), onClick = {
                        coroutineScope.launch {
                            isExporting = true
                            exportStatus = "Rendering timeline locally…"
                            try {
                                val renderClips = clips.map { clip ->
                                    val values = adjustmentByClip[clip.clipId].orEmpty()
                                    TimelineRenderClip(
                                        mediaPath = mediaRecords.first { it.mediaId == clip.mediaId }.localPath,
                                        startMs = clip.startMs,
                                        endMs = clip.endMs,
                                        brightness = values["Brightness"] ?: 0f,
                                        contrast = ((values["Contrast"] ?: 1f) - 1f).coerceIn(-1f, 1f),
                                        saturation = ((values["Saturation"] ?: 1f) - 1f).coerceIn(-1f, 1f),
                                        hue = values["Hue"] ?: 0f,
                                        crop = values["Crop"] ?: 0f,
                                        filter = selectedFilter,
                                        speed = values["Speed"] ?: 1f,
                                        volume = values["Volume"] ?: 1f
                                    )
                                }
                                val result = withContext(Dispatchers.IO) {
                                    LocalTimelineRenderer.render(context, projectId, renderClips, overlayItems.toList(), imageOverlayPaths.toList(), imageOverlayOpacity, textSizePx, textOpacity)
                                }
                                latestExportFile = result.outputFile
                                exportStatus = "Export complete: ${result.outputFile.name} · ${formatTime(result.durationMs)}"
                            } catch (error: Exception) {
                                exportStatus = "Export failed: ${error.message}"
                            } finally {
                                isExporting = false
                            }
                        }
                    }) { Text(if (isExporting) "…" else "Export", color = Color.Black, fontWeight = FontWeight.Bold) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = EditBg)
            )
        },
        bottomBar = {
            Surface(color = EditPanel, tonalElevation = 8.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        listOf("Edit" to "✂", "Text" to "T", "Overlay" to "▧", "Adjust" to "☷").forEach { (panel, glyph) ->
                            TextButton(onClick = { activePanel = panel }) {
                                Text(glyph, color = if (activePanel == panel) EditPurple else EditMuted, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        when (activePanel) {
                            "Edit" -> {
                                EditorTool("Trim", null, selectedClip != null) { showTrim = !showTrim }
                                EditorTool("Split", "✂", selectedClip != null && playheadMs >= 250L && selectedDuration - playheadMs >= 250L) { splitAtPlayhead() }
                                EditorTool("Speed", "↗", selectedClip != null) { activeEditControl = if (activeEditControl == "Speed") null else "Speed" }
                                EditorTool("Duplicate", "▣", selectedClip != null) {
                                    selectedClip?.let { clip -> checkpoint(); val copy = clip.copy(clipId = UUID.randomUUID().toString()); clips.add(selectedIndex + 1, copy); selectClip(copy) }
                                }
                                EditorTool("Volume", "♫", selectedClip != null) { activeEditControl = if (activeEditControl == "Volume") null else "Volume" }
                                EditorTool("Crop", "□", selectedClip != null) { activeEditControl = if (activeEditControl == "Crop") null else "Crop" }
                                EditorTool("Adjust", "☷", selectedClip != null) { }
                                EditorTool("Delete", "⌫", selectedClip != null) {
                                    checkpoint(); val removed = selectedIndex; clips.removeAt(removed)
                                    selectedClipId = clips.getOrNull(removed.coerceAtMost(clips.lastIndex))?.clipId
                                    playheadMs = 0L; isPlaying = false
                                }
                            }
                            "Text" -> {
                                EditorTool("Add text", "T", true) { showTextDialog = true }
                                EditorTool("Style", "Aa", overlayItems.isNotEmpty()) { activeEditControl = if (activeEditControl == "Text style") null else "Text style" }
                                EditorTool("Delete", "⌫", overlayItems.any { it.startsWith("Text") }) { overlayItems.removeAll { it.startsWith("Text") } }
                            }
                            "Overlay" -> {
                                EditorTool("Add overlay", "▧", true) { imagePicker.launch(arrayOf("image/*")) }
                                EditorTool("Photos", "▣", true) { imagePicker.launch(arrayOf("image/*")) }
                                EditorTool("Opacity", "◐", imageOverlayPaths.isNotEmpty()) { activeEditControl = if (activeEditControl == "Opacity") null else "Opacity" }
                                EditorTool("Delete", "⌫", imageOverlayPaths.isNotEmpty()) { if (imageOverlayPaths.isNotEmpty()) imageOverlayPaths.removeAt(imageOverlayPaths.lastIndex) }
                            }
                            else -> {
                                EditorTool("Filters", "◉", true) { adjustSection = "Filters" }
                                EditorTool("Customize", "☷", true) { adjustSection = "Customize" }
                                EditorTool("Reset", "↺", true) {
                                    selectedFilter = "Original"
                                    adjustmentValues.keys.toList().forEach { key -> adjustmentValues[key] = when (key) { "Contrast", "Saturation" -> 1f; else -> 0f } }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Compact preview header with undo/redo and full-screen controls.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { undo() }, enabled = undoStack.isNotEmpty()) { Text("↶", color = if (undoStack.isNotEmpty()) EditText else EditMuted, fontSize = 25.sp) }
                IconButton(onClick = { redo() }, enabled = redoStack.isNotEmpty()) { Text("↷", color = if (redoStack.isNotEmpty()) EditText else EditMuted, fontSize = 25.sp) }
                IconButton(onClick = { fullscreenPreview = !fullscreenPreview }) { Text("⛶", color = EditCyan, fontSize = 22.sp) }
            }
            // Preview and transport controls
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(if (fullscreenPreview) 430.dp else 250.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (selectedMedia != null && selectedClip != null) {
                    key(selectedClipId) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoURI(Uri.fromFile(File(selectedMedia.localPath)))
                                setOnPreparedListener {
                                    seekTo(selectedClip.startMs.toInt())
                                    videoView = this
                                    if (isPlaying) start()
                                }
                                setOnCompletionListener {
                                    videoView?.pause()
                                    isPlaying = false
                                    videoView?.seekTo(selectedClip.startMs.toInt())
                                    playheadMs = 0L
                                }
                            }
                        },
                        update = { view ->
                            if (videoView !== view) videoView = view
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    }
                    Surface(
                        color = EditPurple.copy(alpha = 0.92f),
                        shape = CircleShape,
                        modifier = Modifier.size(62.dp).clickable {
                            val view = videoView
                            if (isPlaying) {
                                view?.pause()
                                isPlaying = false
                            } else {
                                if (playheadMs >= selectedDuration) playheadMs = 0L
                                view?.seekTo((selectedClip.startMs + playheadMs).toInt())
                                view?.start()
                                isPlaying = true
                            }
                        }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(if (isPlaying) "Ⅱ" else "▶", color = Color.White, fontSize = 28.sp)
                        }
                    }
                } else {
                    Text("Select a clip or add a video below", color = EditMuted, fontSize = 13.sp)
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(formatTimeFrames(playheadMs), color = EditText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(if (selectedClip != null) formatTimeFrames(selectedDuration) else "00:00:00", color = EditMuted, fontSize = 12.sp)
            }
            if (selectedClip != null && selectedMedia != null) {
                Column(Modifier.padding(horizontal = 14.dp)) {
                    Text("PLAYHEAD", color = EditCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Slider(
                        value = playheadMs.toFloat().coerceIn(0f, selectedDuration.toFloat()),
                        onValueChange = { value ->
                            playheadMs = value.roundToLong().coerceIn(0L, selectedDuration)
                            videoView?.pause()
                            videoView?.seekTo((selectedClip.startMs + playheadMs).toInt())
                            isPlaying = false
                        },
                        valueRange = 0f..selectedDuration.toFloat()
                    )
                }
            }

            if (activeEditControl != null && selectedClip != null) {
                val control = activeEditControl!!
                val range = when (control) {
                    "Speed" -> 0.25f..4f
                    "Volume", "Opacity" -> 0f..1f
                    "Text style" -> 18f..120f
                    else -> 0f..0.45f
                }
                val defaultValue = when (control) {
                    "Speed" -> 1f
                    "Volume", "Opacity" -> if (control == "Opacity") imageOverlayOpacity else 1f
                    "Text style" -> textSizePx.toFloat()
                    else -> 0f
                }
                val currentValue = adjustmentByClip[selectedClip.clipId]?.get(control) ?: defaultValue
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(14.dp))
                        .background(EditPanel).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(control.uppercase(), color = EditText, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Text(if (control == "Speed") "${"%.2f".format(currentValue)}×" else "${(currentValue * 100).roundToInt()}%", color = EditCyan, fontSize = 12.sp)
                    }
                    Slider(
                        value = currentValue.coerceIn(range.start, range.endInclusive),
                        onValueChange = { value ->
                            val next = adjustmentByClip[selectedClip.clipId].orEmpty().toMutableMap().apply { put(control, value) }
                            adjustmentByClip[selectedClip.clipId] = next
                            adjustmentValues[control] = value
                            if (control == "Opacity") imageOverlayOpacity = value
                            if (control == "Text style") textSizePx = value.roundToInt().coerceIn(18, 120)
                        },
                        valueRange = range
                    )
                    if (control == "Text style") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Text opacity", color = EditText, fontSize = 11.sp)
                            Text("${(textOpacity * 100).roundToInt()}%", color = EditCyan, fontSize = 11.sp)
                        }
                        Slider(value = textOpacity, onValueChange = { textOpacity = it }, valueRange = 0f..1f)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { activeEditControl = null }) { Text("Done", color = EditCyan) }
                    }
                }
            }

            // Clip timeline
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp))
                    .background(EditPanel).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("TIMELINE", color = EditText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { timelineZoom = (timelineZoom / 1.25f).coerceAtLeast(0.5f) }) { Text("−", color = EditCyan) }
                        Text("${(timelineZoom * 100).roundToInt()}%", color = EditMuted, fontSize = 10.sp)
                        TextButton(onClick = { timelineZoom = (timelineZoom * 1.25f).coerceAtMost(5f) }) { Text("+", color = EditCyan) }
                        TextButton(onClick = { timelineZoom = 1f }) { Text("Fit", color = EditCyan, fontSize = 10.sp) }
                    }
                }
                Text("${clips.size} clips · ${formatTime(clips.sumOf { it.endMs - it.startMs })}", color = EditMuted, fontSize = 10.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Zoom", color = EditMuted, fontSize = 10.sp)
                    Slider(
                        value = timelineZoom,
                        onValueChange = { timelineZoom = it },
                        valueRange = 0.5f..5f,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(timelineScrollState), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val totalSeconds = (clips.sumOf { it.endMs - it.startMs } / 1000L).coerceIn(1L, 300L)
                    for (second in 0..totalSeconds.toInt()) {
                        Text(formatTime(second * 1000L), color = EditMuted, fontSize = 9.sp)
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(timelineScrollState), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    clips.forEachIndexed { index, clip ->
                        val media = mediaRecords.firstOrNull { it.mediaId == clip.mediaId }
                        val selected = clip.clipId == selectedClipId
                        Surface(
                            color = if (selected) Color(0xFF15343A) else EditTile,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) EditPurple else Color(0xFF353A45)),
                            modifier = Modifier.width((148f * timelineZoom).coerceIn(74f, 520f).dp).height(76.dp).clickable { selectClip(clip) }
                        ) {
                            Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                Text("${index + 1}. ${media?.displayName ?: "Missing media"}", color = EditText, fontSize = 10.sp, maxLines = 2)
                                Text(formatTime(clip.endMs - clip.startMs), color = EditCyan, fontSize = 10.sp)
                            }
                        }
                    }
                }
                // Persistent multi-track lane area; all layer types stay visible together.
                @Composable
                fun TimelineLane(label: String, glyph: String, tint: Color, content: @Composable Row.() -> Unit) {
                    Row(Modifier.fillMaxWidth().height(43.dp).background(Color(0xFF101217), RoundedCornerShape(7.dp)).padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.width(64.dp), verticalArrangement = Arrangement.Center) {
                            Text(glyph, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(label, color = EditMuted, fontSize = 8.sp, maxLines = 1)
                        }
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { content() }
                    }
                }
                TimelineLane("VIDEO", "▰", EditCyan) {
                    clips.forEachIndexed { index, clip ->
                        Surface(color = if (clip.clipId == selectedClipId) Color(0xFF15505A) else Color(0xFF26323A), shape = RoundedCornerShape(5.dp), modifier = Modifier.width((92f * timelineZoom).coerceIn(54f, 250f).dp).height(29.dp).clickable { selectClip(clip) }) {
                            Box(contentAlignment = Alignment.Center) { Text("▥ ${index + 1}", color = Color.White, fontSize = 9.sp) }
                        }
                    }
                    Box(Modifier.width(34.dp).height(29.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF252832)), contentAlignment = Alignment.Center) { Text("+", color = EditText, fontSize = 18.sp) }
                }
                TimelineLane("AUDIO", "♫", Color(0xFF67D7A4)) {
                    if (clips.isEmpty()) Text("＋ Add audio", color = EditMuted, fontSize = 10.sp)
                    else Box(Modifier.width((clips.sumOf { it.endMs - it.startMs } / 1000f * 18f * timelineZoom).coerceAtLeast(80f).coerceAtMost(420f).dp).height(25.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF244B3E)), contentAlignment = Alignment.CenterStart) { Text("  Audio track · add soundtrack", color = Color(0xFFB5F1D2), fontSize = 9.sp) }
                }
                TimelineLane("TEXT", "T", Color(0xFFFFC66D)) {
                    if (overlayItems.isEmpty()) Text("＋ Add text", color = EditMuted, fontSize = 10.sp)
                    overlayItems.forEachIndexed { index, layer -> Box(Modifier.width(110.dp).height(25.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF59442B)).clickable { activePanel = "Text" }, contentAlignment = Alignment.CenterStart) { Text("  T  ${layer.take(15)}", color = Color.White, fontSize = 9.sp, maxLines = 1) } }
                }
                TimelineLane("OVERLAY", "▧", Color(0xFF8FC9FF)) {
                    if (imageOverlayPaths.isEmpty()) Text("＋ Add overlay", color = EditMuted, fontSize = 10.sp)
                    imageOverlayPaths.forEachIndexed { index, path -> Box(Modifier.width(100.dp).height(25.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF254A64)).clickable { activePanel = "Overlay" }, contentAlignment = Alignment.Center) { Text("▧ Photo ${index + 1}", color = Color.White, fontSize = 9.sp) } }
                }
                TimelineLane("EFFECTS", "✧", Color(0xFFC2A0FF)) { Box(Modifier.width(110.dp).height(25.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF3B3154)), contentAlignment = Alignment.Center) { Text("＋ Add effect", color = Color.White, fontSize = 9.sp) } }
                TimelineLane("CAPTIONS", "▤", Color(0xFF8EDBE3)) { Box(Modifier.width(110.dp).height(25.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF24434A)), contentAlignment = Alignment.Center) { Text("＋ Captions", color = Color.White, fontSize = 9.sp) } }
                if (clips.isEmpty()) Text("Add a video from Media below to start editing.", color = EditMuted, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Selected clip", color = EditMuted, fontSize = 10.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = selectedIndex > 0, onClick = {
                        checkpoint()
                        val item = clips.removeAt(selectedIndex); clips.add(selectedIndex - 1, item)
                    }) { Text("Move left", color = EditCyan, fontSize = 10.sp) }
                    TextButton(enabled = selectedIndex in 0 until clips.lastIndex, onClick = {
                        checkpoint()
                        val item = clips.removeAt(selectedIndex); clips.add(selectedIndex + 1, item)
                    }) { Text("Move right", color = EditCyan, fontSize = 10.sp) }
                }
            }

            if (activePanel == "Adjust") {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF17191F)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("ADJUST", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        TextButton(onClick = {
                            selectedFilter = "Original"
                            adjustmentValues.keys.toList().forEach { key -> adjustmentValues[key] = when (key) { "Contrast", "Saturation" -> 1f; else -> 0f } }
                        }) { Text("Reset", color = Color.LightGray) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        listOf("Filters", "Customize").forEach { section ->
                            Column(Modifier.clickable { adjustSection = section }.padding(bottom = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(section, color = if (adjustSection == section) Color.White else Color.Gray, fontWeight = FontWeight.SemiBold)
                                if (adjustSection == section) Box(Modifier.width(42.dp).height(3.dp).background(EditCyan, RoundedCornerShape(2.dp)))
                            }
                        }
                    }
                    if (adjustSection == "Filters") {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            listOf("Original", "Vivid", "Warm", "Cool", "Cinematic", "Mono", "Vintage").forEach { filter ->
                                Column(
                                    Modifier.width(76.dp).clip(RoundedCornerShape(10.dp))
                                        .background(if (selectedFilter == filter) EditCyan.copy(alpha = 0.28f) else Color(0xFF343434))
                                        .clickable { selectedFilter = filter }.padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(Modifier.size(48.dp).clip(CircleShape).background(when (filter) {
                                        "Vivid" -> Color(0xFF4D8B78); "Warm" -> Color(0xFFB77A50); "Cool" -> Color(0xFF587DAD)
                                        "Cinematic" -> Color(0xFF344B54); "Mono" -> Color.Gray; "Vintage" -> Color(0xFF9A8060); else -> Color.DarkGray
                                    }))
                                    Text(filter, color = Color.White, fontSize = 10.sp)
                                }
                            }
                        }
                    } else {
                        val controls = listOf(
                            "Brightness" to (-1f..1f), "Contrast" to (0f..2f), "Saturation" to (0f..2f),
                            "Exposure" to (-2f..2f), "Highlights" to (-1f..1f), "Shadows" to (-1f..1f),
                            "Blacks" to (-1f..1f), "Temperature" to (-1f..1f), "Hue" to (-180f..180f),
                            "Fade" to (0f..1f), "Vignette" to (0f..1f), "Grain" to (0f..1f)
                        )
                        controls.forEach { (label, range) ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(label, color = Color.White, fontSize = 12.sp)
                                    Text("%.2f".format(adjustmentValues[label] ?: 0f), color = Color.LightGray, fontSize = 11.sp)
                                }
                                Slider(
                                    value = (adjustmentValues[label] ?: 0f).coerceIn(range.start, range.endInclusive),
                                    onValueChange = { value ->
                                        adjustmentValues[label] = value
                                        selectedClipId?.let { clipId -> adjustmentByClip[clipId] = adjustmentValues.toMap() }
                                    },
                                    valueRange = range
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            selectedFilter = "Original"
                            adjustmentValues.keys.toList().forEach { key -> adjustmentValues[key] = when (key) { "Contrast", "Saturation" -> 1f; else -> 0f } }
                        }) { Text("↶ Reset", color = Color.LightGray) }
                        TextButton(onClick = {
                            val values = adjustmentValues.toMap()
                            clips.forEach { clip -> adjustmentByClip[clip.clipId] = values }
                            draftStatus = "Adjustments copied to all ${clips.size} clips"
                        }) { Text("◎ Apply to all", color = Color.White, fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { activePanel = "Edit" }) { Text("✓", color = EditCyan, fontSize = 20.sp) }
                    }
                }
            }

            if (showTrim && selectedClip != null && selectedMedia != null) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp))
                        .background(EditPanel).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text("TRIM CLIP", color = EditText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("Drag the sliders to choose where this clip starts and ends.", color = EditMuted, fontSize = 11.sp)
                    Text("Start: ${formatTime(selectedClip.startMs)}", color = EditCyan, fontSize = 11.sp)
                    Slider(
                        value = selectedClip.startMs.toFloat(),
                        onValueChange = { value ->
                            val next = value.roundToLong().coerceIn(0L, selectedClip.endMs - 250L)
                            if (!trimCheckpointCaptured) { checkpoint(); trimCheckpointCaptured = true }
                            clips[selectedIndex] = selectedClip.copy(startMs = next)
                            playheadMs = 0L
                            videoView?.pause(); isPlaying = false
                            videoView?.seekTo(next.toInt())
                        },
                        onValueChangeFinished = { trimCheckpointCaptured = false },
                        valueRange = 0f..(selectedMedia.durationMs ?: selectedClip.endMs).toFloat()
                    )
                    Text("End: ${formatTime(selectedClip.endMs)}", color = EditCyan, fontSize = 11.sp)
                    Slider(
                        value = selectedClip.endMs.toFloat(),
                        onValueChange = { value ->
                            val max = selectedMedia.durationMs ?: selectedClip.endMs
                            val next = value.roundToLong().coerceIn(selectedClip.startMs + 250L, max)
                            if (!trimCheckpointCaptured) { checkpoint(); trimCheckpointCaptured = true }
                            clips[selectedIndex] = selectedClip.copy(endMs = next)
                            if (playheadMs > next - selectedClip.startMs) playheadMs = next - selectedClip.startMs
                            videoView?.pause(); isPlaying = false
                        },
                        onValueChangeFinished = { trimCheckpointCaptured = false },
                        valueRange = 250f..(selectedMedia.durationMs ?: selectedClip.endMs).toFloat()
                    )
                    Text("Tip: Start must stay before End. Split uses the playhead position.", color = EditMuted, fontSize = 10.sp)
                }
            }

            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp))
                    .background(EditPanel).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("ADD MEDIA", color = EditText, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                mediaRecords.forEach { media ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(media.displayName, color = EditText, fontSize = 11.sp, maxLines = 1)
                            Text("${formatTime(media.durationMs ?: 0L)} · Tap + to add", color = EditMuted, fontSize = 10.sp)
                        }
                        TextButton(onClick = { addMedia(media) }) { Text("+ Add", color = EditCyan, fontWeight = FontWeight.Bold) }
                    }
                }
            }
            Text(draftStatus, color = EditCyan, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 16.dp))
            if (exportStatus.isNotBlank()) Text(exportStatus, color = EditCyan, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp))
            latestExportFile?.takeIf { it.isFile }?.let { output ->
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", output)
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, "video/mp4")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(intent)
                        }.onFailure { exportStatus = "Could not open export: ${it.message}" }
                    },
                    modifier = Modifier.padding(horizontal = 14.dp).fillMaxWidth()
                ) { Text("Play exported video", color = EditCyan) }
            }
        }
    }

    if (showTextDialog) {
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("Add text layer") },
            text = {
                OutlinedTextField(
                    value = newText,
                    onValueChange = { newText = it },
                    label = { Text("Text") },
                    placeholder = { Text("Enter text to show on your video") },
                    singleLine = false
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newText.isNotBlank()) {
                        overlayItems.add(newText.trim())
                        newText = ""
                    }
                    showTextDialog = false
                }) { Text("Add to timeline") }
            },
            dismissButton = { TextButton(onClick = { showTextDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun EditorTool(label: String, icon: String?, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(68.dp).clickable(enabled = enabled, onClick = onClick).padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(icon ?: "↔", color = if (enabled) EditText else EditMuted, fontSize = 21.sp)
        Text(label, color = if (enabled) EditText else EditMuted, fontSize = 10.sp)
    }
}

private fun formatTimeFrames(ms: Long, fps: Int = 30): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSeconds = safe / 1000L
    val frames = ((safe % 1000L) * fps / 1000L).toInt().coerceIn(0, fps - 1)
    return "%02d:%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L, frames)
}

private fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L)
    return "%02d:%02d".format(total / 60L, total % 60L)
}

private fun loadTextLayers(file: File): List<String> = runCatching {
    val json = JSONObject(file.readText(Charsets.UTF_8))
    val array = json.optJSONArray("text_layers") ?: return@runCatching emptyList()
    buildList { for (i in 0 until array.length()) add(array.getString(i)) }
}.getOrDefault(emptyList())

private fun loadDraftInt(file: File, key: String, fallback: Int): Int = runCatching {
    JSONObject(file.readText(Charsets.UTF_8)).optInt(key, fallback)
}.getOrDefault(fallback)

private fun loadDraftFloat(file: File, key: String, fallback: Float): Float = runCatching {
    JSONObject(file.readText(Charsets.UTF_8)).optDouble(key, fallback.toDouble()).toFloat()
}.getOrDefault(fallback)

private fun loadImageOverlayOpacity(file: File): Float = runCatching {
    JSONObject(file.readText(Charsets.UTF_8)).optDouble("image_overlay_opacity", 1.0).toFloat().coerceIn(0f, 1f)
}.getOrDefault(1f)

private fun loadImageOverlays(file: File): List<String> = runCatching {
    val json = JSONObject(file.readText(Charsets.UTF_8))
    val array = json.optJSONArray("image_overlays") ?: return@runCatching emptyList()
    buildList {
        for (i in 0 until array.length()) {
            val path = array.getString(i)
            if (File(path).isFile) add(path)
        }
    }
}.getOrDefault(emptyList())

private fun loadClipAdjustments(file: File): Map<String, Map<String, Float>> = runCatching {
    val root = JSONObject(file.readText(Charsets.UTF_8)).optJSONObject("clip_adjustments") ?: return@runCatching emptyMap()
    buildMap {
        val keys = root.keys()
        while (keys.hasNext()) {
            val clipId = keys.next()
            val values = root.getJSONObject(clipId)
            val entry = buildMap {
                val valueKeys = values.keys()
                while (valueKeys.hasNext()) {
                    val key = valueKeys.next()
                    put(key, values.getDouble(key).toFloat())
                }
            }
            put(clipId, entry)
        }
    }
}.getOrDefault(emptyMap())

private fun loadDraft(file: File, projectId: String, media: List<LocalMediaRecord>): List<TimelineClip> {
    if (!file.isFile) return emptyList()
    return runCatching {
        val json = JSONObject(file.readText(Charsets.UTF_8))
        require(json.getString("schema_version") == "motion-edit-draft-v1")
        require(json.getString("project_id") == projectId)
        val available = media.associateBy { it.mediaId }
        val array = json.getJSONArray("clips")
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val source = available[item.getString("media_id")] ?: continue
                val duration = source.durationMs ?: continue
                val start = item.getLong("start_ms").coerceIn(0L, duration - 1L)
                val end = item.getLong("end_ms").coerceIn(start + 1L, duration)
                add(TimelineClip(item.getString("clip_id"), source.mediaId, start, end))
            }
        }
    }.getOrDefault(emptyList())
}
