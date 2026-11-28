package com.lexmer.fluxflow.data

import com.lexmer.fluxflow.domain.Site
import com.lexmer.fluxflow.domain.SiteFilter
import com.lexmer.fluxflow.domain.WorkOrder
import com.lexmer.fluxflow.domain.WorkOrderFilter

fun interface WorkOrderRepository {
    suspend fun load(filter: WorkOrderFilter): List<WorkOrder>
}

fun interface SiteRepository {
    suspend fun load(filter: SiteFilter): List<Site>
}
