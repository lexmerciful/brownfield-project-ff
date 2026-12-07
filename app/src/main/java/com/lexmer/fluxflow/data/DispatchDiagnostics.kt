package com.lexmer.fluxflow.data

import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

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
            assets.open(assetPath).bufferedReader().useLines { events ->
                var eventCount = 0
                var serverErrorCount = 0
                var lastEventAt = ""
                for (line in events) {
                    val event = JSONObject(line)
                    eventCount++
                    if (event.getInt("responseCode") in 500..599) serverErrorCount++
                    lastEventAt = event.getString("timestamp")
                }
                if (eventCount == 0) throw IOException("Empty dispatch diagnostics capture")
                DispatchDiagnosticsSummary(eventCount, serverErrorCount, lastEventAt)
            }
        } catch (error: JSONException) {
            throw IOException("Invalid dispatch diagnostics", error)
        }
    }
}
