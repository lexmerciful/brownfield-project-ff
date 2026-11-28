package com.lexmer.fluxflow.ui.board

import com.lexmer.fluxflow.sync.SyncConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
internal abstract class BoardStoreContract<F, T> {
    abstract val all: F
    abstract val first: F
    abstract val second: F
    abstract val original: T
    abstract val older: T
    abstract val newer: T
    abstract val reconnectRow: T
    abstract val refreshedFirst: T

    abstract fun start(
        load: suspend (F) -> List<T>,
        connection: SyncConnection,
        scope: CoroutineScope,
    ): StoreHandle<F, T>

    @Test
    fun slowPreviousFilterCannotOverwriteNewerRows() = scenario {
        loadInitial()

        send(BoardIntent.SelectFilter(first))
        val slow = repository.take(first)
        send(BoardIntent.SelectFilter(second))
        val fast = repository.take(second)

        fast.succeed(newer)
        scheduler.advanceUntilIdle()
        assertEquals(second, state.filter)
        assertEquals(listOf(newer), state.rows)
        val current = state

        slow.succeed(older)
        scheduler.advanceUntilIdle()

        assertEquals("Previous filter replaced the current rows", current, state)
    }

    @Test
    fun oldCompletionCannotEndLoadingDuringFilterRefreshReconnectBurst() = scenario {
        loadInitial()

        send(BoardIntent.SelectFilter(first))
        val filterChange = repository.take(first)
        send(BoardIntent.Refresh)
        val preDisconnect = repository.take(first)
        setOnline(false)
        send(BoardIntent.SelectFilter(second))
        setOnline(true)
        val reconnect = repository.take(second)
        connection.setOnline(false)
        connection.setOnline(true)
        scheduler.runCurrent()
        val rapidReconnect = repository.take(second)
        send(BoardIntent.Refresh)
        val latest = repository.take(second)

        assertTrue(state.isOnline)
        assertEquals(second, state.filter)
        assertTrue("Latest refresh should have started", state.isLoading)
        reconnect.succeed(reconnectRow)
        scheduler.runCurrent()

        assertTrue("Reconnect completion ended the latest refresh early", state.isLoading)
        assertTrue("Refresh is still waiting for current-filter rows", state.rows.isEmpty())

        latest.succeed(newer)
        scheduler.advanceUntilIdle()
        filterChange.succeed(original)
        preDisconnect.succeed(original)
        rapidReconnect.succeed(reconnectRow)
        scheduler.advanceUntilIdle()

        assertEquals(second, state.filter)
        assertEquals(listOf(newer), state.rows)
        assertFalse(state.isLoading)
        assertNull(state.error)
    }

    @Test
    fun lateSameFilterFailureCannotClobberNewerSuccess() = scenario {
        loadInitial()

        send(BoardIntent.Refresh)
        val slow = repository.take(all)
        send(BoardIntent.Refresh)
        val fast = repository.take(all)
        fast.succeed(newer)
        scheduler.advanceUntilIdle()

        slow.fail()
        scheduler.advanceUntilIdle()

        assertEquals(listOf(newer), state.rows)
        assertFalse(state.isLoading)
        assertNull("An obsolete refresh restored an error after success", state.error)
    }

    @Test
    fun requestFromBeforeDisconnectCannotChangeOfflineSnapshot() = scenario {
        loadInitial()
        send(BoardIntent.Refresh)
        val pending = repository.take(all)
        setOnline(false)

        assertFalse(state.isOnline)
        assertFalse(state.isLoading)
        assertEquals(listOf(original), state.rows)
        val offline = state

        pending.succeed(newer)
        scheduler.advanceUntilIdle()

        assertEquals("In-flight refresh modified offline state", offline, state)
    }

    @Test
    fun initialLoadFilterChangeAndRefreshWorkSequentially() = scenario {
        assertTrue(state.isLoading)
        loadInitial()
        assertEquals(listOf(original), state.rows)
        assertFalse(state.isLoading)

        send(BoardIntent.SelectFilter(first))
        assertEquals(first, state.filter)
        assertTrue(state.rows.isEmpty())
        assertTrue(state.isLoading)
        repository.take(first).succeed(older)
        scheduler.advanceUntilIdle()

        send(BoardIntent.Refresh)
        assertEquals(listOf(older), state.rows)
        assertTrue(state.isLoading)
        repository.take(first).succeed(refreshedFirst)
        scheduler.advanceUntilIdle()

        assertEquals(first, state.filter)
        assertEquals(listOf(refreshedFirst), state.rows)
        assertFalse(state.isLoading)
        assertNull(state.error)
    }

    @Test
    fun currentFailureKeepsRowsAndRetryClearsError() = scenario {
        loadInitial()
        send(BoardIntent.Refresh)
        repository.take(all).fail()
        scheduler.advanceUntilIdle()

        assertEquals(BoardError.LOAD_FAILED, state.error)
        assertEquals(listOf(original), state.rows)
        assertFalse(state.isLoading)

        send(BoardIntent.Refresh)
        assertNull(state.error)
        assertTrue(state.isLoading)
        repository.take(all).succeed(newer)
        scheduler.advanceUntilIdle()

        assertEquals(listOf(newer), state.rows)
        assertFalse(state.isLoading)
        assertNull(state.error)
    }

    private fun scenario(test: Scenario.() -> Unit) = runTest(StandardTestDispatcher()) {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val connection = SyncConnection()
            val repository = ControlledBoardRepository<F, T>()
            val store = start(repository::load, connection, scope)
            runCurrent()
            Scenario(this, connection, repository, store).test()
        } finally {
            scope.cancel()
            runCurrent()
        }
    }

    private inner class Scenario(
        val scheduler: TestScope,
        val connection: SyncConnection,
        val repository: ControlledBoardRepository<F, T>,
        val store: StoreHandle<F, T>,
    ) {
        val state get() = store.state.value

        fun loadInitial() {
            repository.take(all).succeed(original)
            scheduler.advanceUntilIdle()
        }

        fun send(intent: BoardIntent<F>) {
            store.accept(intent)
            scheduler.runCurrent()
        }

        fun setOnline(online: Boolean) {
            connection.setOnline(online)
            scheduler.runCurrent()
        }
    }
}

internal class StoreHandle<F, T>(
    val state: StateFlow<BoardUiState<F, T>>,
    val accept: (BoardIntent<F>) -> Unit,
)

private class ControlledBoardRepository<F, T> {
    private val pending = ArrayDeque<Request<F, T>>()

    suspend fun load(filter: F): List<T> {
        val request = Request<F, T>(filter)
        pending.addLast(request)
        return request.response.await()
    }

    fun take(expected: F): Request<F, T> {
        val request = checkNotNull(pending.removeFirstOrNull()) { "No request started for $expected" }
        assertEquals("Request was started for the wrong filter", expected, request.filter)
        return request
    }

    class Request<F, T>(val filter: F) {
        val response = CompletableDeferred<List<T>>()

        fun succeed(row: T) {
            check(response.complete(listOf(row)))
        }

        fun fail() {
            check(response.completeExceptionally(IOException("Response unavailable")))
        }
    }
}
