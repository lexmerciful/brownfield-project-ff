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

internal class DispatchSnapshot(
    private val assets: AssetManager,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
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

    private fun readAsset(path: String): JSONObject =
        assets.open(path).bufferedReader().use { JSONObject(it.readText()) }

    private fun <T> JSONArray.mapObjects(decode: (JSONObject) -> T): List<T> =
        List(length()) { index -> decode(getJSONObject(index)) }
}
