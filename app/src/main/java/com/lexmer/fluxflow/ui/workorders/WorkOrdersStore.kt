package com.lexmer.fluxflow.ui.workorders

import androidx.annotation.MainThread
import com.lexmer.fluxflow.data.WorkOrderRepository
import com.lexmer.fluxflow.domain.WorkOrder
import com.lexmer.fluxflow.domain.WorkOrderFilter
import com.lexmer.fluxflow.sync.SyncConnection
import com.lexmer.fluxflow.ui.board.BoardIntent
import com.lexmer.fluxflow.ui.board.BoardUiState
import com.lexmer.fluxflow.ui.board.LoadResult
import com.lexmer.fluxflow.ui.board.complete
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

internal class WorkOrdersStore(
    private val repository: WorkOrderRepository,
    private val connection: SyncConnection,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(
        BoardUiState<WorkOrderFilter, WorkOrder>(
            filter = WorkOrderFilter.ALL,
            isOnline = connection.state.value.isOnline,
        ),
    )
    val state = mutableState.asStateFlow()
    private var latestGeneration = 0L

    init {
        scope.launch {
            connection.state.collect { status ->
                if (!status.isOnline) latestGeneration++
                reduce(Change.ConnectionChanged(status.isOnline))
                if (status.isOnline) request(state.value.filter)
            }
        }
    }

    @MainThread
    fun accept(intent: BoardIntent<WorkOrderFilter>) {
        val current = state.value
        when (intent) {
            is BoardIntent.SelectFilter -> if (intent.filter != current.filter) {
                if (current.isOnline) {
                    request(intent.filter)
                } else {
                    reduce(Change.OfflineFilterSelected(intent.filter))
                }
            }
            BoardIntent.Refresh -> if (current.isOnline) request(current.filter)
        }
    }

    private fun request(filter: WorkOrderFilter) {
        val connectionSnapshot = connection.state.value
        if (!connectionSnapshot.isOnline) return

        val requestGeneration = ++latestGeneration
        val requestRevision = connectionSnapshot.revision
        reduce(Change.LoadStarted(filter))
        scope.launch {
            val result = try {
                LoadResult.Loaded(repository.load(filter))
            } catch (_: IOException) {
                LoadResult.Failed
            }
            reduce(
                Change.LoadFinished(
                    generation = requestGeneration,
                    connectionRevision = requestRevision,
                    result = result,
                ),
            )
        }
    }

    private fun reduce(change: Change) {
        mutableState.update { current ->
            when (change) {
                is Change.ConnectionChanged -> current.connection(change.online)
                is Change.OfflineFilterSelected -> current.selectOffline(change.filter)
                is Change.LoadStarted -> current.loading(change.filter)
                is Change.LoadFinished -> {
                    if (change.generation != latestGeneration ||
                        change.connectionRevision != connection.state.value.revision
                    ) {
                        current
                    } else {
                        current.complete(change.result)
                    }
                }
            }
        }
    }

    private sealed interface Change {
        data class ConnectionChanged(val online: Boolean) : Change
        data class OfflineFilterSelected(val filter: WorkOrderFilter) : Change
        data class LoadStarted(val filter: WorkOrderFilter) : Change
        data class LoadFinished(
            val generation: Long,
            val connectionRevision: Long,
            val result: LoadResult<WorkOrder>,
        ) : Change
    }
}
