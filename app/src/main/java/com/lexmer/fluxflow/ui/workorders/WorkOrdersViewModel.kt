package com.lexmer.fluxflow.ui.workorders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lexmer.fluxflow.data.WorkOrderRepository
import com.lexmer.fluxflow.domain.WorkOrderFilter
import com.lexmer.fluxflow.sync.SyncConnection
import com.lexmer.fluxflow.ui.board.BoardIntent

internal class WorkOrdersViewModel(
    repository: WorkOrderRepository,
    connection: SyncConnection,
) : ViewModel() {
    private val store = WorkOrdersStore(repository, connection, viewModelScope)
    val state = store.state

    fun accept(intent: BoardIntent<WorkOrderFilter>) = store.accept(intent)
}
