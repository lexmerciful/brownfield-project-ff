package com.lexmer.fluxflow.ui.sites

import androidx.annotation.MainThread
import com.lexmer.fluxflow.data.SiteRepository
import com.lexmer.fluxflow.domain.Site
import com.lexmer.fluxflow.domain.SiteFilter
import com.lexmer.fluxflow.sync.SyncConnection
import com.lexmer.fluxflow.ui.board.BoardIntent
import com.lexmer.fluxflow.ui.board.BoardUiState
import com.lexmer.fluxflow.ui.board.LoadResult
import com.lexmer.fluxflow.ui.board.complete
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

internal class SitesStore(
    private val repository: SiteRepository,
    private val connection: SyncConnection,
    scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(
        BoardUiState<SiteFilter, Site>(filter = SiteFilter.ALL, isOnline = connection.state.value.isOnline),
    )
    val state = mutableState.asStateFlow()

    private data class Request(val id: Long, val filter: SiteFilter, val connectionRevision: Long)

    private var nextRequestId = 0L
    private val activeRequest = MutableStateFlow<Request?>(null)

    init {
        scope.launch {
            activeRequest.collectLatest { request ->
                if (request == null) return@collectLatest
                val result = try {
                    LoadResult.Loaded(repository.load(request.filter))
                } catch (_: IOException) {
                    LoadResult.Failed
                }
                reduce(Change.LoadFinished(request, result))
            }
        }
        scope.launch {
            connection.state.collect { status ->
                if (!status.isOnline) activeRequest.value = null
                reduce(Change.ConnectionChanged(status.isOnline))
                if (status.isOnline) request(state.value.filter)
            }
        }
    }

    @MainThread
    fun accept(intent: BoardIntent<SiteFilter>) {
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

    private fun request(filter: SiteFilter) {
        val status = connection.state.value
        if (!status.isOnline) return
        val request = Request(++nextRequestId, filter, status.revision)
        reduce(Change.LoadStarted(filter))
        activeRequest.value = request
    }

    private fun reduce(change: Change) {
        mutableState.update { current ->
            when (change) {
                is Change.ConnectionChanged -> current.connection(change.online)
                is Change.OfflineFilterSelected -> current.selectOffline(change.filter)
                is Change.LoadStarted -> current.loading(change.filter)
                is Change.LoadFinished -> if (ownsResult(change.request)) {
                    current.complete(change.result)
                } else {
                    current
                }
            }
        }
    }

    private fun ownsResult(request: Request): Boolean {
        // The connection source can advance before its collector applies the transition.
        return request == activeRequest.value &&
            request.connectionRevision == connection.state.value.revision
    }

    private sealed interface Change {
        data class ConnectionChanged(val online: Boolean) : Change
        data class OfflineFilterSelected(val filter: SiteFilter) : Change
        data class LoadStarted(val filter: SiteFilter) : Change
        data class LoadFinished(val request: Request, val result: LoadResult<Site>) : Change
    }
}
