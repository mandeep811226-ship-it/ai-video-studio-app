package com.studio.videomaker.ui

import android.net.Uri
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.studio.videomaker.data.LocalMediaRecord
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.roundToLong

private val EditBg = Color(0xFF080B13)
private val EditPanel = Color(0xFF141B2A)
private val EditTile = Color(0xFF202A3D)
private val EditText = Color(0xFFF5F7FC)
private val EditMuted = Color(0xFF9AA7BB)
private val EditPurple = Color(0xFF9A7BFF)
private val EditCyan = Color(0xFF5AD7E8)

private data class TimelineClip(
    val clipId: String,
    val mediaId: String,
    val startMs: Long,
    val endMs: Long
)

@OptIn(ExperimentalMaterial3Api::class)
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
    val clips = remember(projectId) {
        mutableStateListOf<TimelineClip>().apply { addAll(loadDraft(draftFile, projectId, mediaRecords)) }
    }
    var selectedClipId by remember { mutableStateOf(clips.firstOrNull()?.clipId) }
    var isPlaying by remember { mutableStateOf(false) }
    var playheadMs by remember { mutableStateOf(0L) }
    var showTrim by remember { mutableStateOf(false) }
    var draftStatus by remember { mutableStateOf("Saved on device") }
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    val undoStack = remember(projectId) { mutableStateListOf<List<TimelineClip>>() }
    val redoStack = remember(projectId) { mutableStateListOf<List<TimelineClip>>() }
    val selectedIndex = clips.indexOfFirst { it.clipId == selectedClipId }
    val selectedClip = clips.getOrNull(selectedIndex)
    val selectedMedia = mediaRecords.firstOrNull { it.mediaId == selectedClip?.mediaId }
    val selectedDuration = selectedClip?.let { (it.endMs - it.startMs).coerceAtLeast(1L) } ?: 1L

    LaunchedEffect(clips.toList()) {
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

    Scaffold(
        containerColor = EditBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("MOTION EDITOR", color = EditText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(projectName, color = EditMuted, fontSize = 11.sp)
                    }
                },
                navigationIcon = { TextButton(onClick = onClose) { Text("Back", color = EditCyan) } },
                actions = { TextButton(onClick = onClose) { Text("Done", color = EditPurple, fontWeight = FontWeight.Bold) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = EditBg)
            )
        },
        bottomBar = {
            Surface(color = EditPanel, tonalElevation = 8.dp) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EditorTool("Split", Icons.Default.ContentCut, enabled = selectedClip != null && playheadMs >= 250L && selectedDuration - playheadMs >= 250L) { splitAtPlayhead() }
                    EditorTool(if (showTrim) "Close trim" else "Trim", null, enabled = selectedClip != null) { showTrim = !showTrim }
                    EditorTool("Delete", Icons.Default.Delete, enabled = selectedClip != null) {
                        checkpoint()
                        val removed = selectedIndex
                        clips.removeAt(removed)
                        selectedClipId = clips.getOrNull(removed.coerceAtMost(clips.lastIndex))?.clipId
                        playheadMs = 0L; isPlaying = false
                    }
                    EditorTool("Undo", Icons.Default.Undo, enabled = undoStack.isNotEmpty()) { undo() }
                    EditorTool("Redo", Icons.Default.Redo, enabled = redoStack.isNotEmpty()) { redo() }
                }
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Preview and transport controls
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(270.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (selectedMedia != null && selectedClip != null) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoURI(Uri.fromFile(File(selectedMedia.localPath)))
                                setOnPreparedListener {
                                    seekTo(selectedClip.startMs.toInt())
                                    videoView = this
                                    if (isPlaying) start()
                                }
                                setOnCompletionListener { isPlaying = false; seekTo(selectedClip.startMs.toInt()) }
                            }
                        },
                        update = { view ->
                            if (videoView !== view) videoView = view
                        },
                        modifier = Modifier.fillMaxSize()
                    )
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
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White, modifier = Modifier.size(38.dp))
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
                Text(formatTime(playheadMs), color = EditText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(if (selectedClip != null) formatTime(selectedDuration) else "00:00", color = EditMuted, fontSize = 12.sp)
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

            // Clip timeline
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp))
                    .background(EditPanel).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("TIMELINE", color = EditText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("${clips.size} clips · ${formatTime(clips.sumOf { it.endMs - it.startMs })}", color = EditMuted, fontSize = 10.sp)
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    clips.forEachIndexed { index, clip ->
                        val media = mediaRecords.firstOrNull { it.mediaId == clip.mediaId }
                        val selected = clip.clipId == selectedClipId
                        Surface(
                            color = if (selected) Color(0xFF33285D) else EditTile,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) EditPurple else Color(0xFF35435A)),
                            modifier = Modifier.width(148.dp).height(76.dp).clickable { selectClip(clip) }
                        ) {
                            Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                Text("${index + 1}. ${media?.displayName ?: "Missing media"}", color = EditText, fontSize = 10.sp, maxLines = 2)
                                Text(formatTime(clip.endMs - clip.startMs), color = EditCyan, fontSize = 10.sp)
                            }
                        }
                    }
                }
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
                            checkpointTrimOnce(undoStack, clips, redoStack)
                            clips[selectedIndex] = selectedClip.copy(startMs = next)
                            playheadMs = 0L
                            videoView?.pause(); isPlaying = false
                            videoView?.seekTo(next.toInt())
                        },
                        valueRange = 0f..(selectedMedia.durationMs ?: selectedClip.endMs).toFloat()
                    )
                    Text("End: ${formatTime(selectedClip.endMs)}", color = EditCyan, fontSize = 11.sp)
                    Slider(
                        value = selectedClip.endMs.toFloat(),
                        onValueChange = { value ->
                            val max = selectedMedia.durationMs ?: selectedClip.endMs
                            val next = value.roundToLong().coerceIn(selectedClip.startMs + 250L, max)
                            checkpointTrimOnce(undoStack, clips, redoStack)
                            clips[selectedIndex] = selectedClip.copy(endMs = next)
                            if (playheadMs > next - selectedClip.startMs) playheadMs = next - selectedClip.startMs
                            videoView?.pause(); isPlaying = false
                        },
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
        }
    }
}

@Composable
private fun EditorTool(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(68.dp).clickable(enabled = enabled, onClick = onClick).padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        if (icon != null) Icon(icon, contentDescription = label, tint = if (enabled) EditText else EditMuted, modifier = Modifier.size(22.dp))
        else Text("↔", color = if (enabled) EditText else EditMuted, fontSize = 20.sp)
        Text(label, color = if (enabled) EditText else EditMuted, fontSize = 10.sp)
    }
}

private fun checkpointTrimOnce(
    undo: MutableList<List<TimelineClip>>,
    clips: List<TimelineClip>,
    redo: MutableList<List<TimelineClip>>
) {
    // Capture each slider gesture's starting state only; subsequent drag frames share this snapshot.
    if (undo.isEmpty() || undo.lastOrNull() != clips.toList()) undo.add(clips.toList())
    redo.clear()
}

private fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L)
    return "%02d:%02d".format(total / 60L, total % 60L)
}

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
