package br.com.smellsliketech.desktopcontrolremote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

data class AppUpdateResult(
    val currentVersion: String,
    val latestVersion: String,
    val releaseUrl: String,
    val updateAvailable: Boolean
)

object AppUpdateChecker {
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/mikerock12/slt-desktop-control-remote/releases/latest"

    suspend fun check(currentVersion: String): AppUpdateResult = withContext(Dispatchers.IO) {
        val connection = URI(LATEST_RELEASE_API).toURL().openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "SLT-Desktop-Control-Remote-Android")
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("O GitHub respondeu com HTTP ${connection.responseCode}.")
            }
            val response = connection.inputStream.bufferedReader().use { it.readText() }
            val release = JSONObject(response)
            val latest = release.getString("tag_name").removePrefix("v")
            AppUpdateResult(
                currentVersion = currentVersion,
                latestVersion = latest,
                releaseUrl = release.getString("html_url"),
                updateAvailable = VersionComparator.compare(latest, currentVersion) > 0
            )
        } finally {
            connection.disconnect()
        }
    }
}

object VersionComparator {
    fun compare(left: String, right: String): Int {
        val a = left.removePrefix("v").split('-')[0].split('.').map { it.toIntOrNull() ?: 0 }
        val b = right.removePrefix("v").split('-')[0].split('.').map { it.toIntOrNull() ?: 0 }
        for (index in 0 until maxOf(a.size, b.size)) {
            val result = (a.getOrElse(index) { 0 }).compareTo(b.getOrElse(index) { 0 })
            if (result != 0) return result
        }
        return 0
    }
}
