package com.lexmer.fluxflow.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class DispatchDiagnosticsTest {
    @Test
    fun ndjsonCountsBothServerErrorBoundariesAndUsesLastRecordInFileOrder() = runTest {
        val capture = listOf(
            event(499),
            event(500),
            event(599),
            event(600, LAST_TIMESTAMP),
        ).joinToString("\n")

        assertEquals(
            DispatchDiagnosticsSummary(4, 2, LAST_TIMESTAMP),
            diagnostics(NDJSON_PATH, capture).load(),
        )
    }

    @Test
    fun ndjsonAcceptsTrailingEmptyAndWhitespaceLines() = runTest {
        val capture = event(503) + "\r\n" + event(200, LAST_TIMESTAMP) + "\r\n\r\n \t\r\n"

        assertEquals(
            DispatchDiagnosticsSummary(2, 1, LAST_TIMESTAMP),
            diagnostics(NDJSON_PATH, capture).load(),
        )
    }

    @Test
    fun ndjsonCaptureWithDamagedStartSurfacesLoadFailure() = runTest {
        expectFailure<IOException> { diagnostics(NDJSON_PATH, "\n" + event(200)).load() }
    }

    @Test
    fun ndjsonCaptureWithDamageBetweenRecordsSurfacesLoadFailure() = runTest {
        val capture = event(200) + "\r\n \t\r\n" + event(503)

        expectFailure<IOException> { diagnostics(NDJSON_PATH, capture).load() }
    }

    @Test
    fun ndjsonRejectsEmptyAndAllBlankCaptures() = runTest {
        for (capture in listOf("", "\n \t\r\n")) {
            val failure = expectFailure<IOException> { diagnostics(NDJSON_PATH, capture).load() }
            assertEquals("Empty dispatch diagnostics capture", failure.message)
        }
    }

    @Test
    fun ndjsonRejectsCorruptRecordsIncludingTheFinalLine() = runTest {
        val corruptRecord = "{\"timestamp\":\"$FIRST_TIMESTAMP\"}"
        for (capture in listOf(
            listOf(event(200), corruptRecord, event(503)).joinToString("\n"),
            event(200) + "\n{",
        )) {
            val failure = expectFailure<IOException> { diagnostics(NDJSON_PATH, capture).load() }
            assertJsonFailure(failure)
        }
    }

    @Test
    fun compactVersionOneAcceptsMinimumEventCountAndBothErrorCountBoundaries() = runTest {
        for (errors in 0..1) {
            assertEquals(
                DispatchDiagnosticsSummary(1, errors, LAST_TIMESTAMP),
                diagnostics(COMPACT_PATH, compact(eventCount = 1, serverErrorCount = errors)).load(),
            )
        }
    }

    @Test
    fun compactRejectsInvalidVersionCountsAndBlankTimestamp() = runTest {
        val invalidSummaries = listOf(
            compact(version = 2) to "Unsupported diagnostics schema version",
            compact(eventCount = 0) to "Invalid event count",
            compact(serverErrorCount = -1) to "Invalid server count error",
            compact(serverErrorCount = 3) to "Invalid server count error",
            compact(timestamp = " ") to "Blank lastEventAt timestamp",
        )
        for ((summary, message) in invalidSummaries) {
            val failure = expectFailure<IOException> { diagnostics(COMPACT_PATH, summary).load() }
            assertTrue("Expected '$message' for $summary", failure.message.orEmpty().startsWith(message))
        }
    }

    @Test
    fun compactMapsInvalidJsonAndMissingRequiredFieldToIoException() = runTest {
        for (summary in listOf("{", compact().replace("\"eventCount\"", "\"unused\""))) {
            val failure = expectFailure<IOException> { diagnostics(COMPACT_PATH, summary).load() }
            assertJsonFailure(failure)
        }
    }

    @Test
    fun assetOpenFailureReachesTheCallerUnchanged() = runTest {
        val failure = IOException("Asset unavailable")
        val diagnostics = DispatchDiagnostics(
            openAsset = { path ->
                assertEquals(NDJSON_PATH, path)
                throw failure
            },
            assetPath = NDJSON_PATH,
            io = StandardTestDispatcher(testScheduler),
        )

        assertIoFailure(failure, expectFailure<IOException> { diagnostics.load() })
    }

    @Test
    fun readFailureReachesTheCallerUnchangedAndClosesTheStream() = runTest {
        val failure = IOException("Read interrupted")
        val stream = object : InputStream() {
            private val prefix = ByteArrayInputStream((event(200) + "\n").toByteArray())
            var closed = false
                private set

            override fun read(): Int {
                val byte = prefix.read()
                if (byte == -1) throw failure
                return byte
            }

            override fun available(): Int = prefix.available()

            override fun close() {
                closed = true
            }
        }
        val diagnostics = DispatchDiagnostics(
            openAsset = { stream },
            assetPath = NDJSON_PATH,
            io = StandardTestDispatcher(testScheduler),
        )

        assertIoFailure(failure, expectFailure<IOException> { diagnostics.load() })
        assertTrue("Expected the failed stream to close", stream.closed)
    }

    @Test
    fun cancellationReachesTheCallerAsCancellation() = runTest {
        val diagnostics = DispatchDiagnostics(
            openAsset = { throw CancellationException("Diagnostics dismissed") },
            assetPath = NDJSON_PATH,
            io = StandardTestDispatcher(testScheduler),
        )

        expectFailure<CancellationException> { diagnostics.load() }
    }

    private fun TestScope.diagnostics(path: String, content: String) =
        DispatchDiagnostics(
            openAsset = { ByteArrayInputStream(content.toByteArray()) },
            assetPath = path,
            io = StandardTestDispatcher(testScheduler),
        )

    private fun assertIoFailure(expected: IOException, actual: IOException) {
        assertEquals(expected.message, actual.message)
        // Coroutine stack-trace recovery can copy the exception and retain the original as a cause.
        assertTrue("Expected the original I/O failure", generateSequence(actual as Throwable) { it.cause }
            .any { it === expected })
    }

    private fun assertJsonFailure(failure: IOException) {
        assertEquals("Invalid dispatch diagnostics", failure.message)
        assertTrue("Expected the JSON error as the cause", generateSequence(failure.cause) { it.cause }
            .any { it is JSONException })
    }

    private inline fun <reified T : Exception> expectFailure(block: () -> Unit): T {
        try {
            block()
        } catch (error: Exception) {
            if (error is T) return error
            throw AssertionError("Expected ${T::class.java.simpleName}, got ${error.javaClass.simpleName}", error)
        }
        throw AssertionError("Expected ${T::class.java.simpleName}, but loading succeeded")
    }

    private fun event(responseCode: Int, timestamp: String = FIRST_TIMESTAMP) =
        """{"responseCode":$responseCode,"timestamp":"$timestamp"}"""

    private fun compact(
        version: Int = 1,
        eventCount: Int = 2,
        serverErrorCount: Int = 1,
        timestamp: String = LAST_TIMESTAMP,
    ) = """
        {
          "schemaVersion": $version,
          "eventCount": $eventCount,
          "serverErrorCount": $serverErrorCount,
          "lastEventAt": "$timestamp"
        }
    """.trimIndent()

    private companion object {
        const val NDJSON_PATH = "dispatch/fixture.ndjson"
        const val COMPACT_PATH = "dispatch/fixture.json"
        const val FIRST_TIMESTAMP = "2026-10-16T07:00:01Z"
        const val LAST_TIMESTAMP = "2026-10-16T07:00:00Z"
    }
}
