package com.lexmer.fluxflow.data

import android.content.res.AssetManager
import com.lexmer.fluxflow.domain.Site
import com.lexmer.fluxflow.domain.SiteStatus
import com.lexmer.fluxflow.domain.WorkOrder
import com.lexmer.fluxflow.domain.WorkOrderStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

internal class DispatchSnapshot(
    private val readText: suspend (String) -> String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onJsonParse: (String) -> Unit = {},
) {
    constructor(assets: AssetManager) : this(
        readText = { path -> assets.open(path).bufferedReader().use { it.readText() } },
    )

    // FluxFlowApplication owns this snapshot for the process lifetime.
    private val loadScope = CoroutineScope(SupervisorJob() + io)
    private val inFlightLock = Any()
    private var inFlight: Deferred<SnapshotData>? = null

    val workOrders = WorkOrderRepository { filter ->
        read { snapshot ->
            val sitesById = snapshot.getJSONArray("sites").mapObjects(::readSite).associateBy(Site::id)
            snapshot.getJSONArray("workOrders").mapObjects { order ->
                val siteId = order.getString("siteId")
                val site = sitesById[siteId] ?: throw JSONException("Unknown site: \$siteId")
                WorkOrder(
                    id = order.getString("id"),
                    title = order.getString("title"),
                    siteName = site.name,
                    assignedTo = order.getString("assignedTo"),
                    scheduledFor = order.getString("scheduledFor"),
                    status = WorkOrderStatus.valueOf(order.getString("status")),
                    notes = order.getString("notes"),
                )
            }.filter(filter::matches)
        }
    }

    val sites = SiteRepository { filter ->
        read { snapshot ->
            snapshot.getJSONArray("sites").mapObjects(::readSite).filter(filter::matches)
        }
    }

    private fun readSite(site: JSONObject) = Site(
        id = site.getString("id"),
        name = site.getString("name"),
        address = site.getString("address"),
        contact = site.getString("contact"),
        status = SiteStatus.valueOf(site.getString("status")),
        accessNotes = site.getString("accessNotes"),
    )

    private suspend fun <T> read(decode: (JSONObject) -> T): T = withContext(io) {
        try {
            val index = readAsset("dispatch/snapshot_index.json")
            decode(readAsset(index.getString("snapshotAsset")))
        } catch (error: JSONException) {
            throw IOException("Invalid dispatch snapshot", error)
        } catch (error: IllegalArgumentException) {
            throw IOException("Invalid dispatch snapshot value", error)
        }
    }

    private suspend fun loadSnapshot(): SnapshotData = validateSnapshot {
        val index = readAsset("dispatch/snapshot_index.json")
        val snapshot = readAsset(index.getString("snapshotAsset"))
        val sites = snapshot.getJSONArray("sites").mapObjects(::readSite)
        // Sites can still load when only the work-order section is invalid.
        val workOrders = try {
            Result.success(validateSnapshot { readWorkOrders(snapshot, sites) })
        } catch (error: IOException) {
            Result.failure(error)
        }
        SnapshotData(sites, workOrders)
    }

    private inline fun <T> validateSnapshot(decode: () -> T): T = try {
        decode()
    } catch (error: JSONException) {
        throw IOException("Invalid dispatch snapshot", error)
    } catch (error: IllegalArgumentException) {
        throw IOException("Invalid dispatch snapshot value", error)
    }

    private fun readWorkOrders(snapshot: JSONObject, sites: List<Site>): List<WorkOrder> {
        val sitesById = sites.associateBy(Site::id)
        return snapshot.getJSONArray("workOrders").mapObjects { order ->
            val siteId = order.getString("siteId")
            val site = sitesById[siteId] ?: throw JSONException("Unknown site: $siteId")
            WorkOrder(
                id = order.getString("id"),
                title = order.getString("title"),
                siteName = site.name,
                assignedTo = order.getString("assignedTo"),
                scheduledFor = order.getString("scheduledFor"),
                status = WorkOrderStatus.valueOf(order.getString("status")),
                notes = order.getString("notes"),
            )
        }
    }

    private suspend fun readAsset(path: String): JSONObject {
        val text = readText(path)
        onJsonParse(path)
        return JSONObject(text)
    }

    private fun <T> JSONArray.mapObjects(decode: (JSONObject) -> T): List<T> =
        List(length()) { index -> decode(getJSONObject(index)) }
}

private data class SnapshotData(
    val sites: List<Site>,
    val workOrders: Result<List<WorkOrder>>,
)
