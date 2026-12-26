package com.studio.videomaker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import com.studio.videomaker.data.AiRouter
import com.studio.videomaker.data.GitHubRenderClient
import com.studio.videomaker.data.KeyVault
import com.studio.videomaker.ui.StudioScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val vault = KeyVault(this)
        val router = AiRouter(vault)
        val ghClient = GitHubRenderClient(
            owner = "mandeep811226-ship-it",
            repo = "ai-video-renderer",
            patProvider = { vault.githubPat }
        )

        setContent {
            MaterialTheme {
                StudioScreen(
                    vault = vault,
                    router = router,
                    ghClient = ghClient
                )
            }
        }
    }
}
