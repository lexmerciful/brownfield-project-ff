package com.lexmer.fluxflow.domain

data class WorkOrder(
    val id: String,
    val title: String,
    val siteName: String,
    val assignedTo: String,
    val scheduledFor: String,
    val status: WorkOrderStatus,
    val notes: String,
)

enum class WorkOrderStatus { OPEN, COMPLETED }

enum class WorkOrderFilter {
    ALL,
    OPEN,
    COMPLETED;

    fun matches(order: WorkOrder): Boolean = when (this) {
        ALL -> true
        OPEN -> order.status == WorkOrderStatus.OPEN
        COMPLETED -> order.status == WorkOrderStatus.COMPLETED
    }
}
