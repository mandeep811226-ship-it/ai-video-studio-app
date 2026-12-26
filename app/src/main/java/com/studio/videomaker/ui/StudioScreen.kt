package com.studio.videomaker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.studio.videomaker.data.AiRouter
import com.studio.videomaker.data.GitHubRenderClient
import com.studio.videomaker.data.KeyVault
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun StudioScreen(
    vault: KeyVault,
    router: AiRouter,
    ghClient: GitHubRenderClient
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pat by remember { mutableStateOf(vault.githubPat) }
    var gemini by remember { mutableStateOf(vault.geminiKey) }
    var groq by remember { mutableStateOf(vault.groqKey) }
    var openRouter by remember { mutableStateOf(vault.openRouterKey) }

    var topic by remember { mutableStateOf("3 habits that double your focus") }
    var jobJson by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Idle") }
    var busy by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("AI Video Studio")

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
                status = "Keys saved locally."
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Save Keys")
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
                            jobJson = router.generateJobJson(topic)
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
                Text("Generate Script")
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

                            status = "Triggering build-reel workflow..."
                            ghClient.dispatchBuildReel("preview_720p")

                            val runId = ghClient.waitForLatestRunId(startMs)
                            status = "Rendering in cloud (run #$runId)..."
                            val conclusion = ghClient.pollRunConclusion(runId)
                            if (conclusion != "success") {
                                status = "Render finished with: $conclusion"
                                return@launch
                            }

                            val zipFile = File(context.cacheDir, "reel.zip")
                            val outMp4 = File(context.getExternalFilesDir(null), "output.mp4")
                            status = "Downloading MP4 artifact..."
                            ghClient.downloadArtifactZip(runId, zipFile)
                            ghClient.extractMp4(zipFile, outMp4)
                            status = "Saved to: ${outMp4.absolutePath}"
                        } catch (e: Exception) {
                            status = "Render error: ${e.message}"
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
