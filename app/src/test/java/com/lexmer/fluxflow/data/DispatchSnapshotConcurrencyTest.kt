package com.lexmer.fluxflow.data

import com.lexmer.fluxflow.domain.SiteFilter
import com.lexmer.fluxflow.domain.WorkOrderFilter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class DispatchSnapshotConcurrencyTest {
    @Test
    fun overlappingBoardsShareOneReadAndParseAndApplyTheirOwnFilters() = runTest {
        val fixture = Fixture(this)
        val orders = async { fixture.snapshot.workOrders.load(WorkOrderFilter.OPEN) }
        runCurrent()
        assertTrue("First request reached the snapshot gate", fixture.payloadRead.isCompleted)

        val sites = async { fixture.snapshot.sites.load(SiteFilter.INACTIVE) }
        runCurrent()
        assertFalse(orders.isCompleted)
        assertFalse(sites.isCompleted)
        fixture.releasePayload.complete(Unit)

        val openOrders = orders.await()
        assertEquals(listOf("WO-OPEN"), openOrders.map { it.id })
        assertEquals("North Station", openOrders.single().siteName)
        assertEquals(listOf("S-I"), sites.await().map { it.id })
        fixture.assertCounts("overlap and independent filters", expected = 1)
    }

    @Test
    fun cancellingFirstConsumerLeavesSharedLoadRunningForSecond() = runTest {
        val fixture = Fixture(this)
        val first = async { fixture.snapshot.workOrders.load(WorkOrderFilter.ALL) }
        runCurrent()
        assertTrue(fixture.payloadRead.isCompleted)
        val second = async { fixture.snapshot.sites.load(SiteFilter.ACTIVE) }
        runCurrent()

        first.cancelAndJoin()
        assertTrue(first.isCancelled)
        assertFalse(second.isCompleted)
        fixture.releasePayload.complete(Unit)

        assertEquals(listOf("S-A"), second.await().map { it.id })
        fixture.assertCounts("first consumer cancelled", expected = 1)
    }

    @Test
    fun overlappingConsumersShareParseFailureThenNextRequestRecovers() = runTest {
        val fixture = Fixture(this)
        fixture.transformPayload = { "{" }
        val orders = async { loadFailure { fixture.snapshot.workOrders.load(WorkOrderFilter.ALL) } }
        runCurrent()
        assertTrue(fixture.payloadRead.isCompleted)
        val sites = async { loadFailure { fixture.snapshot.sites.load(SiteFilter.ALL) } }
        runCurrent()
        fixture.releasePayload.complete(Unit)

        val ordersFailure = orders.await()
        val sitesFailure = sites.await()
        assertEquals("Invalid dispatch snapshot", ordersFailure.message)
        assertEquals(ordersFailure.message, sitesFailure.message)
        fixture.reportCounts("shared malformed JSON")
        fixture.transformPayload = { it }
        assertEquals(listOf("S-A", "S-I"), fixture.snapshot.sites.load(SiteFilter.ALL).map { it.id })
        fixture.assertCounts("after recovery", expected = 2)
    }

    @Test
    fun sequentialRefreshesReadFreshIndexAndPayload() = runTest {
        val fixture = Fixture(this)
        fixture.releasePayload.complete(Unit)

        val before = fixture.snapshot.workOrders.load(WorkOrderFilter.OPEN).single()
        fixture.assertCounts("first sequential refresh", expected = 1)
        fixture.useUpdatedIndex = true
        val after = fixture.snapshot.workOrders.load(WorkOrderFilter.OPEN).single()

        assertEquals("North Station", before.siteName)
        assertEquals("North Station Annex", after.siteName)
        assertEquals(listOf(fixture.originalPath, fixture.updatedPath), fixture.payloadPaths)
        fixture.assertCounts("second sequential refresh", expected = 2)
    }

    @Test
    fun invalidWorkOrdersStillAllowSitesToLoad() = runTest {
        val fixture = Fixture(this)
        fixture.transformPayload = { it.replace("\"siteId\":\"S-A\"", "\"siteId\":\"missing\"") }
        val orders = async { loadFailure { fixture.snapshot.workOrders.load(WorkOrderFilter.ALL) } }
        runCurrent()
        val sites = async { fixture.snapshot.sites.load(SiteFilter.ACTIVE) }
        runCurrent()
        fixture.releasePayload.complete(Unit)

        assertEquals("Invalid dispatch snapshot", orders.await().message)
        assertEquals(listOf("S-A"), sites.await().map { it.id })
    }

    private suspend fun loadFailure(load: suspend () -> Unit): IOException {
        try {
            load()
        } catch (error: IOException) {
            return error
        }
        throw AssertionError("Expected IOException")
    }

    private class Fixture(scope: TestScope) {
        private val indexPath = "dispatch/snapshot_index.json"
        val originalPath = "dispatch/snapshot_fixture.json"
        val updatedPath = "dispatch/snapshot_updated.json"
        var useUpdatedIndex = false
        var transformPayload: (String) -> String = { it }
        val payloadRead = CompletableDeferred<Unit>()
        val releasePayload = CompletableDeferred<Unit>()
        private val reads = mutableListOf<String>()
        private val parses = mutableListOf<String>()
        val payloadPaths: List<String> get() = reads.filter { it != indexPath }

        val snapshot = DispatchSnapshot(
            readText = ::readText,
            io = StandardTestDispatcher(scope.testScheduler),
            onJsonParse = { path -> parses.add(path) },
        )

        private suspend fun readText(path: String): String {
            val text = resource(path)
            reads.add(path)
            if (path == indexPath) {
                return if (useUpdatedIndex) text.replace(originalPath, updatedPath) else text
            }
            val payload = transformPayload(text)
            payloadRead.complete(Unit)
            releasePayload.await()
            return payload
        }

        fun reportCounts(label: String) {
            println(
                "$label: snapshot reads=${payloadPaths.size} parses=${parses.count { it != indexPath }}; " +
                    "index reads=${reads.count { it == indexPath }} parses=${parses.count { it == indexPath }}",
            )
        }

        fun assertCounts(label: String, expected: Int) {
            reportCounts(label)
            assertEquals("$label snapshot reads", expected, payloadPaths.size)
            assertEquals("$label snapshot parse attempts", expected, parses.count { it != indexPath })
            assertEquals("$label index reads", expected, reads.count { it == indexPath })
            assertEquals("$label index parse attempts", expected, parses.count { it == indexPath })
        }

        private fun resource(path: String): String =
            checkNotNull(javaClass.classLoader?.getResource(path)) { "Missing fixture: $path" }.readText()
    }
}
