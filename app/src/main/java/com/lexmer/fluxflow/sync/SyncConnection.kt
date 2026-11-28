package com.lexmer.fluxflow.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal class SyncConnection(initiallyOnline: Boolean = true) {
    private val mutableState = MutableStateFlow(ConnectionState(initiallyOnline, revision = 0))
    val state = mutableState.asStateFlow()

    fun setOnline(online: Boolean) {
        // Keep a reconnect visible even when the intermediate offline value is conflated.
        mutableState.update { current ->
            if (current.isOnline == online) current else ConnectionState(online, current.revision + 1)
        }
    }
}

internal data class ConnectionState(val isOnline: Boolean, val revision: Long)
