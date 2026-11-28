package com.lexmer.fluxflow.ui.sites

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lexmer.fluxflow.data.SiteRepository
import com.lexmer.fluxflow.domain.SiteFilter
import com.lexmer.fluxflow.sync.SyncConnection
import com.lexmer.fluxflow.ui.board.BoardIntent

internal class SitesViewModel(
    repository: SiteRepository,
    connection: SyncConnection,
) : ViewModel() {
    private val store = SitesStore(repository, connection, viewModelScope)
    val state = store.state

    fun accept(intent: BoardIntent<SiteFilter>) = store.accept(intent)
}
