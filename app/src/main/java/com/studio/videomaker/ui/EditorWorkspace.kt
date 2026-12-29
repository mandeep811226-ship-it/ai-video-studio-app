package com.studio.videomaker.ui

import android.net.Uri
import android.widget.VideoView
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.studio.videomaker.data.LocalMediaRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.roundToLong

private val EditorBg = Color(0xFF080D18)
private val EditorPanel = Color(0xFF131E31)
private val EditorRaised = Color(0xFF1A2941)
private val EditorText = Color(0xFFF3F6FC)
private val EditorMuted = Color(0xFF91A0B8)
private val EditorAccent = Color(0xFF8B7CFF)
private val EditorCyan = Color(0xFF55D6E8)

private data class TimelineClip(
    val clipId: String,
    val mediaId: String,
    val startMs: Long,
    val endMs: Long
)

/**
 * Stage 3 editing workspace foundation. Timeline changes are persisted locally
 * as an edit draft; source media remains untouched. Rendering this multi-clip
 * draft is intentionally not advertised until the renderer supports it.
 */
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
    val clips = remember(projectId) { mutableStateListOf<TimelineClip>().apply { addAll(loadDraft(draftFile, projectId, mediaRecords)) } }
    var selectedClipId by remember { mutableStateOf(clips.firstOrNull()?.clipId) }
    var playing by remember { mutableStateOf(false) }
    val undoStack = remember(projectId) { mutableStateListOf<List<TimelineClip>>() }
    val redoStack = remember(projectId) { mutableStateListOf<List<TimelineClip>>() }
    var trimHistoryCaptured by remember { mutableStateOf(false) }
    var draftStatus by remember { mutableStateOf("Draft saved on this device") }
    val selectedClip = clips.firstOrNull { it.clipId == selectedClipId }
    val selectedMedia = mediaRecords.firstOrNull { it.mediaId == selectedClip?.mediaId }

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
        }.onSuccess { draftStatus = "Draft saved on this device" }
            .onFailure { draftStatus = "Draft save failed: ${it.message}" }
    }

    fun checkpoint() {
        undoStack.add(clips.toList())
        if (undoStack.size > 30) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.add(clips.toList())
        val previous = undoStack.removeAt(undoStack.lastIndex)
        clips.clear()
        clips.addAll(previous)
        selectedClipId = clips.firstOrNull()?.clipId
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(clips.toList())
        val next = redoStack.removeAt(redoStack.lastIndex)
        clips.clear()
        clips.addAll(next)
        selectedClipId = clips.firstOrNull()?.clipId
    }

    fun addMedia(media: LocalMediaRecord) {
        val duration = media.durationMs ?: 0L
        if (duration <= 0L) return
        checkpoint()
        val clip = TimelineClip(UUID.randomUUID().toString(), media.mediaId, 0L, duration)
        clips.add(clip)
        selectedClipId = clip.clipId
    }

    fun updateSelected(transform: (TimelineClip) -> TimelineClip) {
        val index = clips.indexOfFirst { it.clipId == selectedClipId }
        if (index >= 0) clips[index] = transform(clips[index])
    }

    Scaffold(
        containerColor = EditorBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("EDITING WORKSPACE", color = EditorText, fontSize = 15.sp)
                        Text(projectName, color = EditorMuted, fontSize = 10.sp)
                    }
                },
                navigationIcon = { TextButton(onClick = onClose) { Text("Back", color = EditorCyan) } },
                actions = { TextButton(onClick = onClose) { Text("Done", color = EditorAccent) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = EditorBg)
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.Black),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().height(230.dp)
            ) {
                if (selectedMedia != null) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                tag = selectedMedia.localPath
                                setVideoURI(Uri.fromFile(File(selectedMedia.localPath)))
                                setOnPreparedListener { player ->
                                    player.isLooping = true
                                    seekTo(selectedClip?.startMs?.toInt() ?: 0)
                                    start()
                                    playing = true
                                }
                            }
                        },
                        update = { view ->
                            if (view.tag != selectedMedia.localPath) {
                                view.tag = selectedMedia.localPath
                                view.setVideoURI(Uri.fromFile(File(selectedMedia.localPath)))
                                view.setOnPreparedListener { player ->
                                    player.isLooping = true
                                    view.seekTo(selectedClip?.startMs?.toInt() ?: 0)
                                    if (playing) view.start()
                                }
                            } else {
                                if (!view.isPlaying && playing) view.start()
                                if (!playing && view.isPlaying) view.pause()
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Add a clip to preview your video", color = EditorMuted, fontSize = 13.sp)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { playing = !playing }, enabled = selectedMedia != null, modifier = Modifier.weight(1f)) {
                    Text(if (playing) "Pause preview" else "Play preview")
                }
                OutlinedButton(onClick = { playing = false }, enabled = selectedMedia != null, modifier = Modifier.weight(1f)) {
                    Text("Stop")
                }
            }

            EditorPanelCard("MEDIA BIN", "Imported project media") {
                if (mediaRecords.isEmpty()) {
                    Text("Import videos from the studio screen first.", color = EditorMuted, fontSize = 12.sp)
                } else {
                    mediaRecords.forEach { media ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(media.displayName, color = EditorText, fontSize = 12.sp)
                                Text("${(media.durationMs ?: 0L) / 1000}s · ${media.width ?: "?"}×${media.height ?: "?"}", color = EditorMuted, fontSize = 10.sp)
                            }
                            TextButton(onClick = { addMedia(media) }) { Text("＋ Add", color = EditorCyan) }
                        }
                    }
                }
            }

            EditorPanelCard("TIMELINE", "${clips.size} clip(s) · ${timelineDuration(clips) / 1000}s total") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { undo() }, enabled = undoStack.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("Undo") }
                    OutlinedButton(onClick = { redo() }, enabled = redoStack.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("Redo") }
                }
                if (clips.isEmpty()) {
                    Text("Your timeline is empty. Add a video from the media bin.", color = EditorMuted, fontSize = 12.sp)
                } else {
                    clips.forEachIndexed { index, clip ->
                        val media = mediaRecords.firstOrNull { it.mediaId == clip.mediaId }
                        val selected = clip.clipId == selectedClipId
                        Surface(
                            color = if (selected) Color(0xFF29264D) else EditorRaised,
                            shape = RoundedCornerShape(12.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) EditorAccent else Color(0xFF2B3B55)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${index + 1}", color = EditorCyan, fontSize = 12.sp)
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(media?.displayName ?: "Missing media", color = EditorText, fontSize = 11.sp, maxLines = 1)
                                    Text("${(clip.endMs - clip.startMs) / 1000}s", color = EditorMuted, fontSize = 10.sp)
                                }
                                TextButton(onClick = { selectedClipId = clip.clipId }) { Text("Select", color = EditorCyan) }
                                TextButton(onClick = {
                                    if (index > 0) {
                                        checkpoint()
                                        val item = clips.removeAt(index)
                                        clips.add(index - 1, item)
                                    }
                                }, enabled = index > 0) { Text("↑", color = EditorText) }
                                TextButton(onClick = {
                                    if (index < clips.lastIndex) {
                                        checkpoint()
                                        val item = clips.removeAt(index)
                                        clips.add(index + 1, item)
                                    }
                                }, enabled = index < clips.lastIndex) { Text("↓", color = EditorText) }
                            }
                        }
                    }
                }
                Text(draftStatus, color = EditorCyan, fontSize = 10.sp)
            }

            if (selectedClip != null && selectedMedia != null) {
                EditorPanelCard("CLIP CONTROLS", selectedMedia.displayName) {
                    val maxMs = (selectedMedia.durationMs ?: selectedClip.endMs).coerceAtLeast(1L)
                    Text("Trim start · ${selectedClip.startMs / 1000}s", color = EditorText, fontSize = 11.sp)
                    Slider(
                        value = selectedClip.startMs.toFloat().coerceIn(0f, maxMs.toFloat()),
                        onValueChange = { value ->
                            if (!trimHistoryCaptured) { checkpoint(); trimHistoryCaptured = true }
                            updateSelected { it.copy(startMs = value.roundToLong().coerceIn(0L, it.endMs - 100L)) }
                        },
                        onValueChangeFinished = { trimHistoryCaptured = false },
                        valueRange = 0f..maxMs.toFloat()
                    )
                    Text("Trim end · ${selectedClip.endMs / 1000}s", color = EditorText, fontSize = 11.sp)
                    Slider(
                        value = selectedClip.endMs.toFloat().coerceIn(1f, maxMs.toFloat()),
                        onValueChange = { value ->
                            if (!trimHistoryCaptured) { checkpoint(); trimHistoryCaptured = true }
                            updateSelected { it.copy(endMs = value.roundToLong().coerceIn(it.startMs + 100L, maxMs)) }
                        },
                        onValueChangeFinished = { trimHistoryCaptured = false },
                        valueRange = 1f..maxMs.toFloat()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val index = clips.indexOfFirst { it.clipId == selectedClip.clipId }
                            if (index >= 0) {
                                checkpoint()
                                clips.removeAt(index)
                            }
                            selectedClipId = clips.getOrNull(index.coerceAtMost(clips.lastIndex))?.clipId
                        }, modifier = Modifier.weight(1f)) { Text("Remove") }
                        Button(onClick = {
                            checkpoint()
                            updateSelected { it.copy(startMs = 0L, endMs = maxMs) }
                        }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = EditorAccent)) {
                            Text("Reset trim")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val index = clips.indexOfFirst { it.clipId == selectedClip.clipId }
                            val midpoint = (selectedClip.startMs + selectedClip.endMs) / 2L
                            if (index >= 0 && midpoint > selectedClip.startMs && midpoint < selectedClip.endMs) {
                                checkpoint()
                                val original = clips[index]
                                clips[index] = original.copy(endMs = midpoint)
                                val second = original.copy(clipId = UUID.randomUUID().toString(), startMs = midpoint)
                                clips.add(index + 1, second)
                                selectedClipId = second.clipId
                            }
                        },
                        enabled = selectedClip.endMs - selectedClip.startMs >= 200L,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Split at midpoint") }
                }
            }

            EditorPanelCard("EDITING STATUS", "Local project draft") {
                Text("Changes are saved locally. Original imported videos are not modified.", color = EditorMuted, fontSize = 12.sp)
                Text("Timeline editing is a draft foundation. Multi-clip rendering, transitions, captions and audio mixing are not connected yet.", color = EditorCyan, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun EditorPanelCard(title: String, subtitle: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = EditorPanel),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(title, color = EditorCyan, fontSize = 10.sp)
            Text(subtitle, color = EditorText, fontSize = 14.sp)
            Divider(color = Color(0xFF2B3B55))
            content()
        }
    }
}

private fun timelineDuration(clips: List<TimelineClip>): Long = clips.sumOf { (it.endMs - it.startMs).coerceAtLeast(0L) }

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
