# Dawn Task 3 — Coalesce overlapping dispatch snapshot loads

## Objective

Let concurrent Work Orders and Sites requests share one load of the dispatch index and one read, JSON parse, and domain decode of the selected snapshot. Each caller applies its own filter. Canceling a waiter leaves the producer available to the other waiter. A failed load reaches the waiting callers, and the next request can retry. Two sequential refreshes resolve the index and read the selected asset twice.

## Architecture and verified issue

`FluxFlowApplication.snapshot` lazily creates a single `DispatchSnapshot` from the app's `AssetManager`. `MainActivity` gives `snapshot.workOrders` and `snapshot.sites` to their respective view models. The stores own their requests and use separate coroutine jobs. Once both boards have been opened, taking the app offline and reconnecting can cause both stores to request data from the same connection change. Opening Sites while the initial Work Orders request is still running can also overlap the requests. The JVM test recreates that overlap directly through the same repository `load` entry points. The stores still decide whether a result belongs to the current request and connection revision. That decision remains necessary when an older request shares a load with a newer one.

Both repository lambdas call `DispatchSnapshot.read`. The shared instance has no shared operation. Each invocation enters `withContext(io)`, opens and parses `dispatch/snapshot_index.json`, follows `snapshotAsset`, opens and parses the selected payload, and runs its own mapping and filtering. Work Orders also decodes Sites to resolve the order's `siteId`. The production index currently selects `dispatch/snapshot_v1.json`. The runnable reproduction measured **two index reads and parses and two payload reads and parses** for one overlapping pair.

The prepared starter adds a suspending text-source constructor and a no-op-by-default parse callback immediately before `JSONObject(text)`. Production still opens the Android asset and closes its buffered reader. The test source opens the classpath fixture on each invocation, records that read, and then gates the payload before JSON parsing. Test counters measure source reads and `JSONObject` attempts at those boundaries. They do not measure operating-system cache misses or device storage latency. The test-only `org.json` dependency executes the parser on the JVM. The Android app uses the platform parser.

## Reproduce in Android Studio

1. Open the active FluxFlow project and sync Gradle. Use JDK 25 and install Android SDK API 37 if needed. The prepared machine has Gradle 9.6.0 and the JVM test dependencies cached. A clean machine needs the usual one-time dependency and SDK setup. Once synced, the tests can run offline.
2. Keep the `debug` build variant selected. Open `app/src/test/java/com/lexmer/fluxflow/data/DispatchSnapshotConcurrencyTest.kt` using the **Project** view.
3. Click the gutter Run icon next to `DispatchSnapshotConcurrencyTest` and select **Run 'DispatchSnapshotConcurrencyTest'**. This is a local JVM test under `src/test`. The runner does not require a device.
4. In the Run tool window, select `overlappingBoardsShareOneReadAndParseAndApplyTheirOwnFilters` and inspect the test output. The starter prints `snapshot reads=2 parses=2; index reads=2 parses=2` and fails the expected count of one. The result assertions preceding the count already check that Work Orders returns the open order and its linked active site's name, while Sites returns only the inactive site.
5. Run the whole class after each implementation phase. If the IDE groups standard output, expand the failed test or look for `STANDARD_OUT` in the Gradle output. The terminal command uses the same local test task. Its HTML report is at `app/build/reports/tests/testDebugUnitTest/index.html`, with recorded counts in each relevant test's standard output. The JUnit XML is under `app/build/test-results/testDebugUnitTest/`.

```sh
./gradlew :app:testDebugUnitTest --tests 'com.lexmer.fluxflow.data.DispatchSnapshotConcurrencyTest' --offline --console=plain
```

The first consumer reaches the payload gate before the test starts its second consumer. `runCurrent()` gives the second request a chance to enter or join the load while the first is still suspended. The test releases the gate only after both requests have been scheduled. The cancellation test cancels and joins the first waiter while the gate is still closed. The failure test sends malformed JSON through the production parse boundary, records both callers' errors, and restores valid input for the retry. The sequential test switches the fixture index before a second refresh and checks both the new path and the returned name. A fifth test preserves the Sites result when only Work Orders has invalid data.

## Intermediate experiment — serialize the loads

In `app/src/main/java/com/lexmer/fluxflow/data/DispatchSnapshot.kt`, add these imports and insert `private val loadMutex = Mutex()` immediately below `private var inFlight: Deferred<SnapshotData>? = null`.

```kotlin
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
```

Replace the existing `private suspend fun <T> read` through its closing brace before `loadSnapshot` with this version.

```kotlin
    private suspend fun <T> read(decode: (JSONObject) -> T): T = withContext(io) {
        loadMutex.withLock {
            try {
                val index = readAsset("dispatch/snapshot_index.json")
                decode(readAsset(index.getString("snapshotAsset")))
            } catch (error: JSONException) {
                throw IOException("Invalid dispatch snapshot", error)
            } catch (error: IllegalArgumentException) {
                throw IOException("Invalid dispatch snapshot value", error)
            }
        }
    }
```

Switch back to `DispatchSnapshotConcurrencyTest.kt` and rerun the class. The first caller owns the load. The second waits for the lock, then opens and parses both assets again. Cancellation releases the lock and leaves the second caller to start another read. A malformed payload also causes a second fresh attempt for the queued consumer. Remove the mutex field and its two imports and restore the original `read` before applying the next section.

## Reference implementation walkthrough

All edits are in `app/src/main/java/com/lexmer/fluxflow/data/DispatchSnapshot.kt`. The prepared starter already contains the coroutine imports, supervised scope, in-flight fields, snapshot data type, and decode helpers. The repositories still call the old `read` method.

### 1. Replace both repository properties and add `awaitSnapshot`

Replace the block from `val workOrders` immediately below `inFlight` through the closing brace of `val sites`, above `private fun readSite`, with this code.

```kotlin
    val workOrders = WorkOrderRepository { filter ->
        val snapshot = awaitSnapshot()
        withContext(io) { snapshot.workOrders.getOrThrow().filter(filter::matches) }
    }

    val sites = SiteRepository { filter ->
        val snapshot = awaitSnapshot()
        withContext(io) { snapshot.sites.filter(filter::matches) }
    }

    private suspend fun awaitSnapshot(): SnapshotData {
        val request = synchronized(inFlightLock) {
            val current = inFlight
            if (current != null && !current.isCompleted) {
                current
            } else {
                val next = loadScope.async(start = CoroutineStart.LAZY) { loadSnapshot() }
                inFlight = next
                next.invokeOnCompletion {
                    synchronized(inFlightLock) {
                        if (inFlight === next) inFlight = null
                    }
                }
                next
            }
        }
        request.start()
        return request.await()
    }
```

`SupervisorJob` makes the producer a child of the application-owned snapshot scope. Canceling a view-model request cancels its wait. A failed `async` completes the shared `Deferred` with the failure and leaves the scope usable. The lock protects lookup, publication, and cleanup. Callers can join a pending lazy deferred or a running one. The producer starts and both callers await outside the lock. A request finding a completed deferred starts a fresh load. The identity check prevents older cleanup from clearing a newer request.

### 2. Remove the old read path and verify

Delete the complete `private suspend fun <T> read(decode: (JSONObject) -> T): T` block between `readSite` and `loadSnapshot`. Keep the existing decode helpers and top-level `SnapshotData`. `loadSnapshot` parses both assets on IO and keeps `JSONObject` private to the producer. The Work Orders `Result` preserves Sites success if only order data is invalid.

Rerun the focused class. The successful overlap should report one read and one parse per asset. The malformed JSON load records one read and one parse attempt per asset, and the fresh retry brings the cumulative counts to two. Run the full JVM suite after the focused tests pass.

## Engineering judgment calls

| Decision | Trade-off |
| --- | --- |
| Own the producer in the app snapshot's supervised scope. | A waiter can leave without stranding another caller. If every waiter cancels, the small local asset operation finishes anyway. Tracking waiter counts would add coordination and a race with a new joiner. |
| Hold a short monitor for the deferred slot and start lazily. | Any dispatcher can make the publication decision atomically. Starting after publication keeps IO and decoding outside the lock. Completion cleanup needs an identity check to handle replacement races. |
| Reuse only a pending operation. | A sequential request rereads the index and payload, even if the preceding result was just returned. This gives refresh and recovery clear semantics at the cost of no savings for sequential requests. |
| Share decoded domain data and retain Work Orders validation separately. | Eagerly decoding orders adds some work for a Sites-only refresh. It makes the parsed JSON private to the producer, avoids redundant domain decoding for overlapping callers, and preserves Sites availability when order data alone is invalid. |

## Verified results

Each operation cell gives **payload reads / parse attempts** and **index reads / parse attempts**, in that order. Recovery and the second sequential refresh are cumulative within their respective tests.

| Scenario | Starting loader | Mutex only | Single flight |
| --- | --- | --- | --- |
| Overlapping requests, both filtered results correct | 2/2 payload, 2/2 index | 2/2 payload, 2/2 index | 1/1 payload, 1/1 index |
| First waiter canceled, second returned its filtered result | 2/1 payload, 2/2 index | 2/1 payload, 2/2 index | 1/1 payload, 1/1 index |
| Two overlapping waiters received malformed JSON errors | 2/2 payload, 2/2 index | 2/2 payload, 2/2 index | 1/1 payload, 1/1 index |
| Subsequent request recovered with valid data | 3/3 payload, 3/3 index | 3/3 payload, 3/3 index | 2/2 payload, 2/2 index |
| First sequential refresh | 1/1 payload, 1/1 index | 1/1 payload, 1/1 index | 1/1 payload, 1/1 index |
| Second sequential refresh returned changed data | 2/2 payload, 2/2 index | 2/2 payload, 2/2 index | 2/2 payload, 2/2 index |

The starting and mutex-only payloads were read before the test gate, so canceling the first consumer left two recorded reads and one parse. The isolated reference let the shared producer finish after the first waiter canceled. The Work Orders validation isolation test passed in all three versions.

| JVM result | Starting loader | Mutex only | Single flight |
| --- | ---: | ---: | ---: |
| Focused tests passed | 2/5 | 2/5 | 5/5 |
| Focused class duration from JUnit XML | 188 ms | 107 ms | 376 ms |
| Successful-overlap testcase duration from JUnit XML | 10 ms | 3 ms | 9 ms |
| Containing Gradle invocation | 8 s, focused | 29 s, focused | 2 min 2 s, full suite |

The class and method timings are one-run JUnit measurements, with worker startup and compilation conditions varying across runs. The operation counts are the regression assertions. A second starter run reproduced the same three failures and counts. A later rehearsal with the current starter scaffolding reproduced the same results in 20 s for the starter and 1 s for the mutex variant. The final wiring passed all 17 tests in 4 s on the warmed rehearsal copy. The 12 existing Work Orders and Sites store tests passed on the starter in a separate 4 s Gradle invocation. The reference passed all 17 JVM tests in one run. Debug app Kotlin and Java compilation succeeded during those runs.

During the initial preparation, the starter's offline `:app:assembleRelease` succeeded in 4 min 18 s. Its unsigned APK was **1,337,427 bytes**, under Task 2's 2,097,152-byte budget. The archive contained the compact diagnostics summary and the two snapshot assets. The reference release build succeeded in 6 min 28 s and its unsigned APK was **1,337,427 bytes**. The two APKs had byte-identical dispatch assets, and both archives excluded the raw QA replay.

Verification used the Gradle JVM runner. The Android Studio reproduction steps use that same Gradle test task. The IDE workflow and device runtime were outside this verification.

## Files and workspace state

| Path | Role |
| --- | --- |
| `app/src/main/java/com/lexmer/fluxflow/FluxFlowApplication.kt` and `app/src/main/java/com/lexmer/fluxflow/MainActivity.kt` | Application ownership and view-model injection. |
| `app/src/main/java/com/lexmer/fluxflow/data/BoardRepositories.kt` | Existing suspend repository entry points. |
| `app/src/main/java/com/lexmer/fluxflow/ui/workorders/WorkOrdersStore.kt` and `app/src/main/java/com/lexmer/fluxflow/ui/sites/SitesStore.kt` | Existing request lifecycle, filtering intents, reconnect, and stale-result guards. |
| `app/src/main/assets/dispatch/snapshot_index.json` and `app/src/main/assets/dispatch/snapshot_v1.json` | Runtime input assets. |
| `app/src/main/java/com/lexmer/fluxflow/data/DispatchSnapshot.kt` | Starter text-source seam and parse probe. This is the sole production source file changed by the reference patch. |
| `gradle/libs.versions.toml` and `app/build.gradle.kts` | Starter JVM JSON dependency and visible test output. JUnit and `kotlinx-coroutines-test` were already present. |
| `app/src/test/java/com/lexmer/fluxflow/data/DispatchSnapshotConcurrencyTest.kt` | Starter deterministic regression tests and operation counters. |
| `app/src/test/resources/dispatch/snapshot_index.json`, `snapshot_fixture.json`, and `snapshot_updated.json` | Starter classpath fixtures for index resolution, filters, and refresh. |
| `app/src/test/java/com/lexmer/fluxflow/ui/workorders/WorkOrdersStoreTest.kt` and `app/src/test/java/com/lexmer/fluxflow/ui/sites/SitesStoreTest.kt` | Existing JVM store regressions. |
| `DAWN_TASK3_HANDOFF.md` and `DAWN_TASK3_REFERENCE.patch` | Handoff and complete single-flight patch against the prepared starter. |

The exercise branch is `bug/3-dispatch-snapshot-bug`, based on Task 2 commit `b5f8dfe`. Its committed starter retains the redundant loads and the intentionally failing concurrency regressions. The current wiring was verified in an isolated rehearsal copy at `/private/tmp/fluxflow-dawn-task3-rehearsal`. `DAWN_TASK3_REFERENCE.patch` carries that verified wiring. To check and apply it in a separate copy of the exercise branch, run the following commands from the project root.

```sh
git apply --check DAWN_TASK3_REFERENCE.patch
git apply DAWN_TASK3_REFERENCE.patch
```

## 20–25 minute implementation and verification sequence

| Time | Work |
| --- | --- |
| 4 min | Run the focused class and trace both calls to `DispatchSnapshot.read`. Read the count for the successful filtered pair. |
| 4 min | Try the mutex-only edit, rerun the class, compare the counts, and revert that edit. |
| 10 min | Wire the repositories to the supervised producer, publish and clear the pending deferred, and remove the old read path. |
| 5 min | Rerun the focused class, check counts and changed data on refresh, and run the full suite and build. |

Warm Gradle before the timed exercise. Run the wider checks in the fixed copy.

```sh
./gradlew :app:testDebugUnitTest --offline --console=plain
./gradlew :app:assembleRelease --offline --console=plain
```
