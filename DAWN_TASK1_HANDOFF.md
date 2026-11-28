# DAWN Task 1 — FluxFlow work order sync

## Goal for the recording

Reproduce the Work Orders race in FluxFlow, then make the newest request the only one that can update rows, loading, or errors. Use the existing Sites workflow as a reference and verify that both screens still handle ordinary refreshes and reconnects.

## Project overview

FluxFlow is a dispatcher’s Android app for viewing work orders and looking up the sites they serve. Work Orders shows assignments, schedules, status filters, and work notes. Sites shows addresses, contacts, status filters, and access notes. Both support pull-to-refresh, a refresh button, details, and the shared online/offline control. The control simulates the sync connection, and the bundled snapshot keeps setup independent of an API or account. The board retains the current results on disconnect. Changing to another filter while offline clears the old filter’s rows and loads the selected filter after reconnect.

Both screens use MVI. Compose submits a typed intent through a lifecycle-backed ViewModel. The store reduces user intents, connection changes, and repository completions into a read-only `StateFlow<BoardUiState>`. The ViewModels supply a main-confined scope. Asset reads and parsing run on the IO dispatcher. The screens share rendering and state transitions, and each store owns its request policy.

| Area | Exact path |
| --- | --- |
| Activity and dependency entry points | `app/src/main/java/com/lexmer/fluxflow/MainActivity.kt`, `app/src/main/java/com/lexmer/fluxflow/FluxFlowApplication.kt` |
| Domain models and filters | `app/src/main/java/com/lexmer/fluxflow/domain/WorkOrder.kt`, `app/src/main/java/com/lexmer/fluxflow/domain/Site.kt` |
| Repository contracts and adapter | `app/src/main/java/com/lexmer/fluxflow/data/BoardRepositories.kt`, `app/src/main/java/com/lexmer/fluxflow/data/DispatchSnapshot.kt` |
| Work order and site data | `app/src/main/assets/dispatch_snapshot.json` |
| Shared sync connection and revision | `app/src/main/java/com/lexmer/fluxflow/sync/SyncConnection.kt` |
| Shared MVI state, intents, and Compose layout | `app/src/main/java/com/lexmer/fluxflow/ui/board/BoardState.kt`, `app/src/main/java/com/lexmer/fluxflow/ui/board/DispatchBoard.kt` |
| Work Orders store, ViewModel, and screen | `app/src/main/java/com/lexmer/fluxflow/ui/workorders/WorkOrdersStore.kt`, `app/src/main/java/com/lexmer/fluxflow/ui/workorders/WorkOrdersViewModel.kt`, `app/src/main/java/com/lexmer/fluxflow/ui/workorders/WorkOrdersScreen.kt` |
| Sites store, ViewModel, and screen | `app/src/main/java/com/lexmer/fluxflow/ui/sites/SitesStore.kt`, `app/src/main/java/com/lexmer/fluxflow/ui/sites/SitesViewModel.kt`, `app/src/main/java/com/lexmer/fluxflow/ui/sites/SitesScreen.kt` |
| Shared JVM scenarios and controllable fake | `app/src/test/java/com/lexmer/fluxflow/ui/board/BoardStoreContract.kt` |
| JVM test entry points | `app/src/test/java/com/lexmer/fluxflow/ui/workorders/WorkOrdersStoreTest.kt`, `app/src/test/java/com/lexmer/fluxflow/ui/sites/SitesStoreTest.kt` |
| Device smoke test | `app/src/androidTest/java/com/lexmer/fluxflow/DispatchNavigationTest.kt` |
| Build and dependency versions | `app/build.gradle.kts`, `gradle/libs.versions.toml`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/gradle-daemon-jvm.properties` |

## Run and inspect

Install the Android 17 SDK platform (API 37) in Android Studio’s SDK Manager. The supplied wrapper uses Gradle 9.6.0 and requests a JDK 25 daemon. Set the IDE’s Gradle JDK to JDK 25. On macOS, an Android Studio installation with the bundled JDK 25 can use the following from the project root.

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew --version
./gradlew assembleDebug
./gradlew testDebugUnitTest --console=plain
./gradlew test --console=plain
```

Run the Work Orders suite, one scenario, or the green reference suite during the walkthrough.

```sh
./gradlew testDebugUnitTest --tests 'com.lexmer.fluxflow.ui.workorders.WorkOrdersStoreTest'
./gradlew testDebugUnitTest --tests 'com.lexmer.fluxflow.ui.workorders.WorkOrdersStoreTest.slowPreviousFilterCannotOverwriteNewerRows'
./gradlew testDebugUnitTest --tests 'com.lexmer.fluxflow.ui.sites.SitesStoreTest'
```

The debug HTML report is `app/build/reports/tests/testDebugUnitTest/index.html`. The XML reports are in `app/build/test-results/testDebugUnitTest/`. On macOS, use `open app/build/reports/tests/testDebugUnitTest/index.html`. Run `./gradlew test --continue` when you want reports for every available variant despite failures. Release reports use `testReleaseUnitTest` in the corresponding paths.

In Android Studio, open the project root and sync Gradle. Open the **Gradle** tool window, click **Execute Gradle Task**, and enter `:app:testDebugUnitTest` or `:app:test`. Inspect the test tree in **Run** and open the first application frame for any failing assertion. Use the Android app run configuration with an emulator to explore both tabs. To run the automated smoke test on a connected emulator, use `./gradlew connectedDebugAndroidTest`. It checks that real rows load, opens a site detail, changes the site filter while offline, and checks the reconnected results.

### Verified delivery baseline

- A direct JUnit 4 run compiled and executed all 12 JVM tests. Work Orders had four assertion failures and two passes. All six Sites tests passed. The request-generation repair described below passed all 12 tests in a disposable copy.
- Android resources compiled and linked with AAPT2 against API 37. Production Kotlin/Compose sources and the device smoke test compiled with the local Android Studio compiler and cached dependencies.
- Gradle startup and emulator verification are pending outside the workspace sandbox. With a writable temporary Gradle cache, the launcher still failed to create its local file-lock socket before project configuration. ADB also failed to bind its local server socket. The results above came from direct tools, so there are no verified Gradle HTML/XML reports from this session.

## Diagnose the race

Open [WorkOrdersStore.kt](app/src/main/java/com/lexmer/fluxflow/ui/workorders/WorkOrdersStore.kt#L32) and [BoardState.kt](app/src/main/java/com/lexmer/fluxflow/ui/board/BoardState.kt#L34).

1. **Stale rows under a newer filter.** `WorkOrdersStore.accept()` (lines 42–53) sends filter taps and refreshes through `request()`. Lines 56–65 publish the selected filter and start a child coroutine for each accepted load. `LoadFinished` carries only the result at line 83, and the reducer applies it unconditionally at line 74. If Completed finishes first and an Open request finishes later, `complete()` replaces the rows while the Completed selection stays in place.
2. **Loading ends early during overlapping refreshes.** `BoardUiState.loading()` sets the loading flag at `BoardState.kt:10–15`. Both result branches in `complete()` clear it at lines 34–38. During a reconnect and immediate refresh for the same filter, the reconnect request’s completion can clear progress while the manual refresh is still waiting. An atomic `StateFlow.update` preserves a consistent state write but has no information about which request owns the load.
3. **A late failure restores an error.** `WorkOrdersStore.request()` maps an `IOException` to `LoadResult.Failed` at lines 59–63. If a newer refresh succeeds before this error reaches the reducer, `BoardState.kt:37` puts the error back above the valid rows. Comparing filter values would let this failure through because both requests targeted the same filter.
4. **Old work can still publish while offline.** The connection collector at `WorkOrdersStore.kt:32–38` applies `ConnectionChanged`, which clears loading in `BoardState.kt:19`. There is no request invalidation at that boundary. A previously started job can still publish through line 74 while the board is offline.

[SyncConnection.kt:11](app/src/main/java/com/lexmer/fluxflow/sync/SyncConnection.kt#L11) increments a revision on each actual online/offline change. This means an offline-to-online bounce can still be observed as a new connection state even if `StateFlow` conflates the intermediate offline value. [SitesStore.kt:35](app/src/main/java/com/lexmer/fluxflow/ui/sites/SitesStore.kt#L35) uses `collectLatest` to cancel superseded work. Its reducer verifies the active request and the source’s current connection revision before accepting any completion at [SitesStore.kt:79](app/src/main/java/com/lexmer/fluxflow/ui/sites/SitesStore.kt#L79).

## Read the tests

Each test runs once against Work Orders and once against Sites. `runTest` and `StandardTestDispatcher` control scheduling. The fake returns a `CompletableDeferred` for each request, so a test can release a response or failure in the exact order it needs. `runCurrent()` stages triggers, and `advanceUntilIdle()` drains the resulting coroutine work. Asset I/O is fast and hand timing varies, so use these tests to reproduce the race on camera.

| Method in `BoardStoreContract.kt` | Timeline and expected outcome |
| --- | --- |
| [`slowPreviousFilterCannotOverwriteNewerRows`](app/src/test/java/com/lexmer/fluxflow/ui/board/BoardStoreContract.kt#L40) | Start Open, switch to Completed, and deliver Completed first. Deliver Open and compare the entire state with the successful Completed state. Work Orders fails at line 57 because an Open row appears under Completed. |
| [`oldCompletionCannotEndLoadingDuringFilterRefreshReconnectBurst`](app/src/test/java/com/lexmer/fluxflow/ui/board/BoardStoreContract.kt#L61) | Start a filter load and refresh, go offline, choose a new filter, and reconnect. Stage a second offline/online bounce before draining the scheduler, then refresh. Release the first reconnect response while the last refresh is pending. Work Orders fails at line 85 because loading ends early. After the repair, the test also checks that the earlier responses cannot overwrite the final rows. |
| [`lateSameFilterFailureCannotClobberNewerSuccess`](app/src/test/java/com/lexmer/fluxflow/ui/board/BoardStoreContract.kt#L102) | Refresh twice under the same filter, succeed the newer request, then fail the first with `IOException`. Work Orders keeps the valid rows but fails at line 117 because `LOAD_FAILED` returns after success. |
| [`requestFromBeforeDisconnectCannotChangeOfflineSnapshot`](app/src/test/java/com/lexmer/fluxflow/ui/board/BoardStoreContract.kt#L121) | Finish startup, start a refresh, go offline, and then complete that refresh. Work Orders fails at line 135 because an invalidated request replaces the retained offline rows. |
| [`initialLoadFilterChangeAndRefreshWorkSequentially`](app/src/test/java/com/lexmer/fluxflow/ui/board/BoardStoreContract.kt#L139) | Complete startup, a new filter load, and a refresh in sequence. Check that switching filters clears prior rows, refreshing the current filter retains its rows, and completion ends loading. Passes on delivery and after the repair. |
| [`currentFailureKeepsRowsAndRetryClearsError`](app/src/test/java/com/lexmer/fluxflow/ui/board/BoardStoreContract.kt#L165) | Fail the current refresh, check that it surfaces the error and retains the previous rows, and then succeed a retry. Passes on delivery and guards against accidentally suppressing legitimate errors. |

## Repair during the recording

Suggested time boxes are 5–8 minutes for red tests and diagnosis, 8–10 minutes for the change, and 3–5 minutes for the targeted and full reruns.

1. Add a private `Long` request generation to Work Orders. Keep ownership bookkeeping and state reduction in the ViewModel’s main-confined store. In `request()`, read the current connection snapshot and return early if it is offline. Increment the generation and capture it along with the connection revision before dispatching `LoadStarted`.
2. Extend `LoadFinished` to carry the captured generation, revision, and existing result. Advance the generation when the collector applies a disconnect. The source revision check also covers a completion dispatched before that collector could process the disconnect, including an offline/online bounce.
3. In the reducer, call `current.complete(change.result)` only when the request generation matches the latest generation and the captured revision matches the current connection revision. Return `current` for an obsolete completion. This puts rows, error, and loading behind the same check. Keep repository work in the existing coroutine, and keep the `IOException` mapping so actual failures still surface while cancellation propagates.
4. Run the four regression cases again as a group, then both suites via `testDebugUnitTest` and `test`. Confirm a latest failure still turns progress off and exposes retry. Verify normal filtering, offline retention for the selected filter, a new load on reconnect, and navigation to Sites.

### Trade-offs and edge cases

- **Generation check.** The smallest Work Orders repair preserves the MVI contract and fences out stale results even when the repository cannot cancel its work immediately. Superseded jobs still consume resources until completion or ViewModel cancellation.
- **Latest-only Flow.** Sites models desired requests as a flow and uses `collectLatest`. A query pipeline can also use `flatMapLatest` when repository results are flows. Carry a distinct request identity for same-filter refreshes. Keep the reducer guard for queued completions and connection changes. Cancellation saves work when the repository cooperates, but a slow-to-cancel operation can delay a subsequent latest-only action.
- **Mutex or serialized reducer.** The current main-confined store serializes its short state updates naturally. When callers arrive from multiple dispatchers, serialize the ownership check and state update through a single event loop or a short critical section. Holding a mutex across the repository call queues the newest action behind old I/O. Serializing state writes alone still permits the wrong completion to win.
- **Avoid timing and error shortcuts.** A fixed delay merely changes completion order. A filter comparison fails on same-filter refreshes and Open → Completed → Open. Dropping every error hides current failures. Clearing loading in an unconditional `finally` lets a canceled or obsolete request stop the newest progress indicator.
- **Check boundary cases.** Exercise repeated refreshes for one filter, a filter round trip, a disconnect with pending work, an offline filter change and reconnect, and a genuine current failure and retry. When the ViewModel is cleared, its scope should cancel pending work. Do not map `CancellationException` to a display error.

## Follow-up chain

- **Task 2 — Persist last-good snapshots.** Build on the repaired ownership boundary by saving last-good results and timestamps. Start offline after process recreation, load the selected filter from storage, and ensure superseded work cannot replace newer persisted results.
- **Task 3 — Backoff and sync diagnostics.** Build on Task 2’s persisted timestamps to show the last successful sync and the next retry. Add cancellable backoff for transient errors. Test that reconnect and manual refresh supersede a pending retry and that closing the ViewModel cancels scheduled work.

## Recording checklist

- [ ] Sync dependencies, warm the build, and open the starting test report before recording.
- [ ] Show one normal app interaction and the working Sites equivalent, then run the red Work Orders tests.
- [ ] Explain the ownership invariant while editing the Work Orders reducer. Leave the regression assertions intact.
- [ ] Show the green targeted run and the full Gradle run after the repair.
- [ ] Use no AI tools during recording. Disable AI completion and assistant panels before starting.
