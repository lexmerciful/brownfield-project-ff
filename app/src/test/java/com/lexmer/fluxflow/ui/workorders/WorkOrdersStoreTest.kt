package com.lexmer.fluxflow.ui.workorders

import com.lexmer.fluxflow.data.WorkOrderRepository
import com.lexmer.fluxflow.domain.WorkOrder
import com.lexmer.fluxflow.domain.WorkOrderFilter
import com.lexmer.fluxflow.domain.WorkOrderStatus
import com.lexmer.fluxflow.sync.SyncConnection
import com.lexmer.fluxflow.ui.board.BoardStoreContract
import com.lexmer.fluxflow.ui.board.StoreHandle
import kotlinx.coroutines.CoroutineScope

internal class WorkOrdersStoreTest : BoardStoreContract<WorkOrderFilter, WorkOrder>() {
    override val all = WorkOrderFilter.ALL
    override val first = WorkOrderFilter.OPEN
    override val second = WorkOrderFilter.COMPLETED

    override val original = order("WO-410", WorkOrderStatus.OPEN)
    override val older = order("WO-411", WorkOrderStatus.OPEN)
    override val newer = order("WO-412", WorkOrderStatus.COMPLETED)
    override val reconnectRow = order("WO-413", WorkOrderStatus.COMPLETED)
    override val refreshedFirst = order("WO-414", WorkOrderStatus.OPEN)

    override fun start(
        load: suspend (WorkOrderFilter) -> List<WorkOrder>,
        connection: SyncConnection,
        scope: CoroutineScope,
    ): StoreHandle<WorkOrderFilter, WorkOrder> {
        val store = WorkOrdersStore(WorkOrderRepository(load), connection, scope)
        return StoreHandle(store.state, store::accept)
    }

    private fun order(id: String, status: WorkOrderStatus) = WorkOrder(
        id = id,
        title = "Inspect intake valve",
        siteName = "Northgate Pump Station",
        assignedTo = "Riley Chen",
        scheduledFor = "Mon · 08:30",
        status = status,
        notes = "Check pressure against the gauge.",
    )
}
