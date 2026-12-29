package com.studio.videomaker.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class LocalProject(
    val projectId: String,
    val name: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

/**
 * Persists local project identity independently of the UI.
 * Existing media under projects/default is retained and adopted as the first project.
 */
class LocalProjectStore(private val context: Context) {
    private val projectsRoot = File(context.filesDir, "projects")
    private val preferences = context.getSharedPreferences("motion_local_projects", Context.MODE_PRIVATE)

    @Synchronized
    fun getOrCreateActiveProject(): LocalProject {
        val savedId = preferences.getString(KEY_ACTIVE_PROJECT_ID, null)
        if (!savedId.isNullOrBlank()) {
            readProject(savedId)?.let { return it }
        }

        // Backward compatibility: keep previously imported media in projects/default.
        val legacyDefault = File(projectsRoot, LEGACY_PROJECT_ID)
        val projectId = if (legacyDefault.exists()) LEGACY_PROJECT_ID else UUID.randomUUID().toString()
        val projectFile = File(File(projectsRoot, projectId), PROJECT_FILE)
        val now = System.currentTimeMillis()
        val project = if (projectFile.isFile) {
            readProject(projectId) ?: LocalProject(projectId, DEFAULT_PROJECT_NAME, now, now)
        } else {
            LocalProject(projectId, DEFAULT_PROJECT_NAME, now, now)
        }
        writeProject(project)
        check(preferences.edit().putString(KEY_ACTIVE_PROJECT_ID, project.projectId).commit()) {
            "Could not persist active project identity"
        }
        return project
    }

    @Synchronized
    fun readProject(projectId: String): LocalProject? {
        if (!isValidId(projectId)) return null
        val file = File(File(projectsRoot, projectId), PROJECT_FILE)
        if (!file.isFile) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            require(json.getString("project_id") == projectId)
            LocalProject(
                projectId = projectId,
                name = json.getString("name"),
                createdAtMs = json.getLong("created_at_ms"),
                updatedAtMs = json.getLong("updated_at_ms")
            )
        }.getOrNull()
    }

    @Synchronized
    fun renameProject(projectId: String, newName: String): LocalProject {
        require(isValidId(projectId)) { "Invalid project ID" }
        val current = readProject(projectId) ?: error("Project not found")
        val safeName = newName.trim().take(80)
        require(safeName.isNotBlank()) { "Project name cannot be empty" }
        val updated = current.copy(name = safeName, updatedAtMs = System.currentTimeMillis())
        writeProject(updated)
        return updated
    }

    private fun writeProject(project: LocalProject) {
        require(isValidId(project.projectId)) { "Invalid project ID" }
        val projectDir = File(projectsRoot, project.projectId)
        check(projectDir.mkdirs() || projectDir.isDirectory) { "Could not create project directory" }
        val target = File(projectDir, PROJECT_FILE)
        val temp = File(projectDir, ".$PROJECT_FILE.tmp")
        val json = JSONObject()
            .put("schema_version", "motion-local-project-v1")
            .put("project_id", project.projectId)
            .put("name", project.name)
            .put("created_at_ms", project.createdAtMs)
            .put("updated_at_ms", project.updatedAtMs)
            .put("storage", "app_private_local")
        temp.writeText(json.toString(2), Charsets.UTF_8)
        check(temp.renameTo(target) || (target.delete() && temp.renameTo(target))) {
            "Could not save local project manifest"
        }
    }

    private fun isValidId(value: String): Boolean =
        value.matches(Regex("[A-Za-z0-9_-]{1,80}"))

    private companion object {
        const val KEY_ACTIVE_PROJECT_ID = "active_project_id"
        const val LEGACY_PROJECT_ID = "default"
        const val DEFAULT_PROJECT_NAME = "My Project"
        const val PROJECT_FILE = "project.json"
    }
}
