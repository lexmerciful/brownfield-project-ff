package com.lexmer.fluxflow.data

import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.BufferedReader

internal data class DispatchDiagnosticsSummary(
    val eventCount: Int,
    val serverErrorCount: Int,
    val lastEventAt: String,
)

internal class DispatchDiagnostics(
    private val assets: AssetManager,
    private val assetPath: String,
) {
    suspend fun load(): DispatchDiagnosticsSummary = withContext(Dispatchers.IO) {
        try {
            assets.open(assetPath).bufferedReader().use { reader ->
                when {
                    assetPath.endsWith(".ndjson") -> readNdjsonSummary(reader)
                    assetPath.endsWith(".json") -> readCompactSummary(reader)
                    else -> throw IOException("Unsupported diagnostics asset: $assetPath")
                }
            }
        } catch (error: JSONException) {
            throw IOException("Invalid dispatch diagnostics", error)
        }
    }

    private fun readNdjsonSummary(reader: BufferedReader): DispatchDiagnosticsSummary {
        var eventCount = 0
        var serverErrorCount = 0
        var lastEventAt = ""
        for (line in reader.lineSequence()) {
            val event = JSONObject(line)
            eventCount++
            if (event.getInt("responseCode") in 500..599) serverErrorCount++
            lastEventAt = event.getString("timestamp")
        }
        if (eventCount == 0) throw IOException("Empty dispatch diagnostics capture")
        return DispatchDiagnosticsSummary(eventCount, serverErrorCount, lastEventAt)
    }

    private fun readCompactSummary(reader: BufferedReader): DispatchDiagnosticsSummary {
        val summary = JSONObject(reader.readText())
        val schemaVersion = summary.getInt("schemaVersion")
        if (schemaVersion != 1) {
            throw IOException("Unsupported diagnostics schema version: $schemaVersion")
        }

        val eventCount = summary.getInt("eventCount")
        val serverErrorCount = summary.getInt("serverErrorCount")
        val lastEventAt = summary.getString("lastEventAt")

        if (eventCount <= 0) {
            throw IOException("Invalid event count: $eventCount")
        }

        if (serverErrorCount !in 0..eventCount) {
            throw IOException("Invalid server count error: $serverErrorCount")
        }

        if (lastEventAt.isBlank()) {
            throw IOException("Blank lastEventAt timestamp")
        }

        return DispatchDiagnosticsSummary(
            eventCount, serverErrorCount, lastEventAt
        )
    }
}
