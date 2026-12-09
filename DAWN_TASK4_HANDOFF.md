# Dawn Task 4 — Option 6 · Diagnostics reliability

## Client report

QA opens **Diagnostics** in the debug app for a capture they know is malformed. The dialog finishes loading and displays plausible event counts and a last-event time. Other unreadable captures show **Couldn’t load dispatch diagnostics.** QA needs to know why this damaged input gets a clean summary.

## Task brief

Reproduce the silent success and trace it from the diagnostics stream loader through the `IOException` boundary to `DispatchDiagnosticsDialog` and its `produceState` branches. Use the local JVM tests to determine whether the reader accepts damaged input, the loader loses a failure, or the dialog presents the wrong state.

Restore reliable feedback for unreadable captures while keeping valid exports readable. Preserve streaming, per-record field handling and status aggregation, the compact release summary, and the earlier Dawn work. Verify the failing case alongside valid edge cases and existing I/O failures. Explain what the dialog receives in each case and which state it renders.

## Start in Android Studio

1. Open the repository root, sync Gradle, and select the `debug` build variant for `:app`. The project uses Android SDK 37 and requests Java 25 for the Gradle daemon.
2. Open `app/src/test/java/com/lexmer/fluxflow/data/DispatchDiagnosticsTest.kt` and choose **Run 'DispatchDiagnosticsTest'** from the class gutter. This local suite runs without a device or network calls once dependencies are available.
3. Compare a failing case with a case that reaches the caller as an I/O error. Follow both through `DispatchDiagnostics.load()`, then inspect how `DispatchDiagnosticsDialog` renders the loader outcomes. Use `app/src/main/res/values/strings.xml` to match the observed text to the dialog branch.

Equivalent class run from the repository root with cached dependencies:

```sh
./gradlew :app:testDebugUnitTest --tests 'com.lexmer.fluxflow.data.DispatchDiagnosticsTest' --offline --console=plain
```

| Minutes | Work |
| --- | --- |
| 0–4 | Reproduce the reported success and compare the local test outcomes. |
| 4–9 | Trace the loader return value and exception path into the dialog. |
| 9–16 | Implement the fix and review valid inputs and failure cases. |
| 16–20 | Rerun the diagnostics class and full JVM suite. |
| 20–23 | Inspect the diff or do the optional emulator check if a device is ready. |

## Solution and verification

### Architecture and verified cause

`MainActivity` opens the Diagnostics dialog from the app bar. `FluxFlowApplication.diagnostics` constructs the loader with Android's `AssetManager` and the variant-specific `BuildConfig.DISPATCH_DIAGNOSTICS_ASSET`. The debug variant uses `dispatch/qa_dispatch_replay.ndjson`. The release variant uses `dispatch/dispatch_diagnostics_summary.json`.

`DispatchDiagnostics.load()` opens and closes a buffered UTF-8 stream on its I/O dispatcher and dispatches by extension. For each NDJSON record, it reads `responseCode` with `getInt` and `timestamp` with `getString`. It aggregates in file order, counts status codes 500 through 599 inclusive as server errors, and displays the timestamp from the final record. Version 1 compact JSON reads the three summary fields directly. It requires schema version 1, a positive event count, a server error count from zero through the event count, and a nonblank timestamp. The exercise preserves the existing field accessor and timestamp semantics in both formats.

The NDJSON loop currently executes `if (line.isBlank()) continue`. The added guard accepts trailing padding, but it also discards leading and interior blank lines immediately. For example, a valid event followed by a whitespace-only line and another valid event returns a two-event summary. The parser has already lost the blank line by the time it sees the second event. In the dialog, `produceState` transitions from loading to success because the loader returned a summary, so the capture's corruption is invisible.

`load()` already converts `JSONException` to `IOException("Invalid dispatch diagnostics", error)`. Asset open/read failures and validation failures already travel through the same I/O error boundary. The dialog catches `IOException` and renders `dispatch_diagnostics_failed` for a failed result. The framing bug produces no exception at all, so the existing boundary has nothing to propagate and `produceState` publishes success. The reference fix reports the framing violation at the reader and uses the existing failure path.

| Path | Role in this task |
| --- | --- |
| `app/src/main/java/com/lexmer/fluxflow/data/DispatchDiagnostics.kt` | Edit `readNdjsonSummary`. Inspect `load()` for error mapping and `readCompactSummary` for the release contract. The starter injects a stream opener and dispatcher for tests while preserving the Android constructor. |
| `app/src/main/java/com/lexmer/fluxflow/ui/board/DispatchDiagnosticsDialog.kt` | Trace the `produceState` call and `summary == null` branch to verify where loader failures render. |
| `app/src/main/res/values/strings.xml` | Inspect `dispatch_diagnostics_loading`, `dispatch_diagnostics_failed`, and `dispatch_diagnostics_summary`. The exercise uses the existing copy. |
| `app/src/test/java/com/lexmer/fluxflow/data/DispatchDiagnosticsTest.kt` | Local JVM regression and guard tests. The tiny fixtures are inline so line endings and trailing whitespace are visible in Kotlin escapes. |
| `app/src/main/java/com/lexmer/fluxflow/FluxFlowApplication.kt`, `app/src/main/java/com/lexmer/fluxflow/MainActivity.kt`, `app/build.gradle.kts` | Inspect production construction, the Diagnostics action, variant asset paths, and the existing JUnit, JSON, and coroutines-test dependencies. |
| `app/src/debug/assets/dispatch/qa_dispatch_replay.ndjson.gz`, `app/src/release/assets/dispatch/dispatch_diagnostics_summary.json` | Existing variant fixtures. The archived debug source and compact release asset are separate from the inline test inputs. |
| `app/src/main/java/com/lexmer/fluxflow/data/DispatchSnapshot.kt`, `app/src/test/java/com/lexmer/fluxflow/data/DispatchSnapshotConcurrencyTest.kt` | Task 3 single-flight implementation and its existing guard suite. Run the tests with the rest of the app JVM suite. |

### Reproduce and localize the silent success

1. Confirm that `ndjsonCaptureWithDamagedStartSurfacesLoadFailure` and `ndjsonCaptureWithDamageBetweenRecordsSurfacesLoadFailure` fail with `Expected IOException, but loading succeeded`. The remaining 10 tests in the class pass, including the trailing-padding case.
2. Debug either failure at `if (line.isBlank()) continue` in `readNdjsonSummary`. Follow the next nonblank record through `JSONObject(line)`. The line is counted and `load()` returns a summary. In the dialog, that return value becomes `Result.success` and selects the summary text.
3. Compare `ndjsonRejectsCorruptRecordsIncludingTheFinalLine`. Here the parser throws a `JSONException`, `load()` exposes it as an `IOException` with the JSON cause, and the dialog's catch branch creates `Result.failure`. The failing framing cases never reach that catch branch. The asset-open and stream-read tests confirm that an existing `IOException` also reaches the caller.

### Implementation walkthrough

1. In `app/src/test/java/com/lexmer/fluxflow/data/DispatchDiagnosticsTest.kt`, locate the three tests below. Together they establish where blank lines are allowed. The existing `diagnostics` helper supplies a `ByteArrayInputStream` and a `StandardTestDispatcher` on the `runTest` scheduler. `expectFailure` asserts that the real `load()` call throws the expected type. These cases and their imports are already present.

   ```kotlin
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
   ```

2. In `app/src/main/java/com/lexmer/fluxflow/data/DispatchDiagnostics.kt`, replace the entire `private fun readNdjsonSummary(reader: BufferedReader)` immediately after `load()` and before `readCompactSummary` with the function below. `java.io.BufferedReader`, `java.io.IOException`, and `org.json.JSONObject` are already imported. `withIndex()` is available through Kotlin's default imports.

   ```kotlin
   private fun readNdjsonSummary(reader: BufferedReader): DispatchDiagnosticsSummary {
       var eventCount = 0
       var serverErrorCount = 0
       var lastEventAt = ""
       var firstBlankLine: Int? = null
       for ((index, line) in reader.lineSequence().withIndex()) {
           if (line.isBlank()) {
               if (firstBlankLine == null) firstBlankLine = index + 1
               continue
           }
           if (firstBlankLine != null) {
               throw IOException("Unexpected blank line $firstBlankLine in dispatch diagnostics capture")
           }
           val event = JSONObject(line)
           eventCount++
           if (event.getInt("responseCode") in 500..599) serverErrorCount++
           lastEventAt = event.getString("timestamp")
       }
       if (eventCount == 0) throw IOException("Empty dispatch diagnostics capture")
       return DispatchDiagnosticsSummary(eventCount, serverErrorCount, lastEventAt)
   }
   ```

   The first blank line starts a potential suffix. A later nonblank line proves the suffix was interior or leading. At EOF a pending suffix is valid if at least one event was read. A single newline ending a record simply terminates that line. Extra empty lines, spaces, and tabs can form the suffix. Any nonblank record before the suffix still goes through JSON parsing.

3. In `app/src/main/java/com/lexmer/fluxflow/ui/board/DispatchDiagnosticsDialog.kt`, trace the following existing block at the start of `DispatchDiagnosticsDialog`. It catches the new framing error through the existing `java.io.IOException` import. While `result == null`, the dialog displays loading. Once a failure is stored, `summary == null` selects the existing string from `app/src/main/res/values/strings.xml`.

   ```kotlin
   val result by produceState<Result<DispatchDiagnosticsSummary>?>(null, diagnostics) {
       value = try {
           Result.success(diagnostics.load())
       } catch (error: IOException) {
           Result.failure(error)
       }
   }
   ```

   ```xml
   <string name="dispatch_diagnostics_failed">Couldn’t load dispatch diagnostics.</string>
   ```

4. Rerun `DispatchDiagnosticsTest` using the class gutter. All 12 tests should pass. Run the full debug JVM suite with `./gradlew :app:testDebugUnitTest --offline --console=plain` and check for 29 passing tests, including the five Task 3 snapshot concurrency tests. To check both APK builds, run `./gradlew :app:assembleDebug :app:assembleRelease --offline --console=plain`.

### Engineering decisions and trade-offs

| Decision | Trade-off |
| --- | --- |
| Allow blank padding only at EOF | Accepts captures padded by an exporter while enforcing the record boundary contract. Rejecting every blank line breaks padded captures. Skipping every blank line silently accepts a gap between records. |
| Track a pending line number while streaming | Keeps auxiliary space constant and gives a physical line number for triage. Materializing the capture to trim the suffix is shorter but holds every line in memory. Dropping the last physical line can discard either a real event or corrupt data. |
| Use `IOException` for the framing violation | Integrates with the dialog's existing failure state and keeps the line number available to callers. Catching `Exception` and returning partial counts hides corruption. Broadly wrapping exceptions can bury native I/O failures and convert coroutine cancellation into a displayed error. |
| Test the production loader through an injected stream and dispatcher | Verifies format routing, error translation, stream cleanup, and cancellation in local JVM tests. The optional emulator check covers the actual Compose text and Android asset wiring. |

### Optional emulator check

The debug APK packages the archived QA capture under the decoded `dispatch/qa_dispatch_replay.ndjson` path. For a controlled check, create a separate temporary asset at `app/src/debug/assets/dispatch/task4_smoke.ndjson`. In `app/build.gradle.kts`, replace the `DISPATCH_DIAGNOSTICS_ASSET` field inside `defaultConfig` for the duration of the check. Leave the release override in `buildTypes` in place.

```kotlin
buildConfigField("String", "DISPATCH_DIAGNOSTICS_ASSET", "\"dispatch/task4_smoke.ndjson\"")
```

Put these three lines in the temporary asset, including the empty second line, then run the debug app and tap **Diagnostics** on the app bar:

```ndjson
{"responseCode":200,"timestamp":"2026-10-16T07:00:00Z"}

{"responseCode":503,"timestamp":"2026-10-16T07:00:01Z"}
```

On the starter, the dialog reports 2 events and 1 server error. After the fix it displays **Couldn’t load dispatch diagnostics.** Move the blank line below the second event, save, rebuild, and reopen Diagnostics. The dialog should display the two-event summary with the second timestamp. Remove the temporary fixture and restore the original `defaultConfig` asset value `"\"dispatch/qa_dispatch_replay.ndjson\""`.

### Verified starting state

The active workspace contains the unconditional blank-line skip and the runnable regression tests. On this starting state, 27 of 29 JVM tests pass and both APK variants assemble. The two framing tests are the only failures. The walkthrough fix was applied temporarily and passed all 29 tests before the starter was restored. APK inspection confirmed that the debug capture has 80,000 events and 2,394 server errors, that its final timestamp matches the release summary, and that the capture is absent from release. Task 3 snapshot coalescing remains in the codebase. The optional emulator check was left for the exercise.
