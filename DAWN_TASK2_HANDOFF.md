# DAWN Task 2 — Keep dispatch diagnostics within the release APK budget

## Task brief

FluxFlow ships an 80,000-event synthetic QA sync capture. **Diagnostics** in the app bar reads the capture to report the event count, HTTP 5xx count, and final event timestamp. Debug needs the full capture for QA. Release needs the same three values and already packages a compact, versioned summary. Both variants currently point the Kotlin reader at the raw capture.

Ship an unsigned, universal release APK of **at most 2,097,152 bytes (2 MiB)**. Keep Diagnostics working in both variants and preserve Work Orders, Sites, and reconnect. The expected diagnostic reports **80,000 events**, **2,394 server errors**, and **2026-10-16T14:59:59.640+00:00**.

| Measurement | Starting release | Complete fix |
| --- | ---: | ---: |
| APK on disk | 6,092,214 bytes (5.81 MiB) | 1,337,427 bytes (1.28 MiB) |
| Packaged QA replay | 4,754,626 bytes (4.53 MiB) | Absent |

| Time | Work |
| --- | --- |
| ~5 min | Build the baseline and trace the APK Analyzer finding to the Kotlin reader. |
| ~10 min | Reproduce the move-only failure, implement the compact reader, and set the variant inputs. |
| ~7 min | Compare the APKs, run tests, and check Diagnostics on a signed release. |

Sync and warm the build and start an emulator before the timed work. Measurements use AGP 9.4.0, Android SDK API 37, Gradle 9.6.0, and a JDK 25 daemon. Set Android Studio's Gradle JDK to JDK 25. On macOS, the bundled JDK is available at `/Applications/Android Studio.app/Contents/jbr/Contents/Home` when Studio ships JDK 25.

## Files to inspect

| Path | Role |
| --- | --- |
| `app/build.gradle.kts` | Shared `DISPATCH_DIAGNOSTICS_ASSET` names the replay for both variants. Set the release override here. |
| `app/src/main/java/com/lexmer/fluxflow/data/DispatchDiagnostics.kt` | Streams NDJSON and computes three statistics. Extend it to read the versioned compact summary. |
| `app/src/main/java/com/lexmer/fluxflow/FluxFlowApplication.kt` | Injects `BuildConfig.DISPATCH_DIAGNOSTICS_ASSET` into the reader. |
| `app/src/main/java/com/lexmer/fluxflow/MainActivity.kt`, `app/src/main/java/com/lexmer/fluxflow/ui/board/DispatchDiagnosticsDialog.kt`, `app/src/main/res/values/strings.xml` | Diagnostics action, loading and error states, and displayed values. |
| `app/src/main/assets/dispatch/qa_dispatch_replay.ndjson.gz` | Raw QA capture. Move it to `app/src/debug/assets/dispatch/qa_dispatch_replay.ndjson.gz` during the fix. |
| `app/src/release/assets/dispatch/dispatch_diagnostics_summary.json` | Version 1 compact summary, derived from the capture and already packaged in release. |
| `app/src/main/assets/dispatch/snapshot_index.json`, `app/src/main/assets/dispatch/snapshot_v1.json`, `app/src/main/java/com/lexmer/fluxflow/data/DispatchSnapshot.kt` | Shared data used by both boards. The index selects the runtime snapshot path. |
| `app/src/main/keepRules/rules.keep` | Existing R8 rule that preserves Kotlin collection package access during startup. Keep it in place. |
| `app/src/androidTest/java/com/lexmer/fluxflow/DispatchNavigationTest.kt` | Debug device tests for the Diagnostics output and the Sites reconnect flow. |

## Phase 1 — Locate the bytes and trace the consumer

Build and save the baseline from the project root. Keep the following shell variables for later phases.

```sh
./gradlew :app:assembleRelease :app:assembleDebug --console=plain
release_apk=app/build/outputs/apk/release/app-release-unsigned.apk
debug_apk=app/build/outputs/apk/debug/app-debug.apk
task_apks=$(mktemp -d)
cp "$release_apk" "$task_apks/baseline.apk"
wc -c < "$task_apks/baseline.apk"
```

1. In Android Studio, choose **Build > Analyze APK…** and open `$task_apks/baseline.apk`. Expand `assets/dispatch`. The build expands the `.gz` source and compresses the resulting `qa_dispatch_replay.ndjson` APK entry. Check **Raw File Size** for its packaged contribution and use `wc -c` for the budget. Preview `dispatch_diagnostics_summary.json` and the two snapshot JSON files. [Android Studio APK Analyzer](https://developer.android.com/studio/debug/apk-analyzer)
2. Follow `DISPATCH_DIAGNOSTICS_ASSET` from Gradle to `FluxFlowApplication` and `DispatchDiagnostics.load()`. The reader opens the configured asset and expects `responseCode` and `timestamp` on every NDJSON line. The release summary contains aggregate fields and a schema version instead.
3. Open **Diagnostics** in a baseline build and confirm the three values. The Work Orders and Sites repositories read the separate snapshot selected by `snapshot_index.json`.

## Phase 2 — Separate the assets and switch the reader

1. Move the capture into the debug asset source set. This preserves the APK path QA uses. Keep both snapshot files in shared assets. A directory-wide exclusion would break board loads. [Android build source sets](https://developer.android.com/build/build-variants#sourcesets)

   ```sh
   mkdir -p app/src/debug/assets/dispatch
   mv app/src/main/assets/dispatch/qa_dispatch_replay.ndjson.gz app/src/debug/assets/dispatch/
   ./gradlew :app:assembleRelease --console=plain
   wc -c < "$release_apk"
   ```

2. Install this move-only release using the signing commands below and reopen **Diagnostics**. The APK is 1,337,427 bytes and the boards still load. Diagnostics shows **Couldn’t load dispatch diagnostics** because release still opens the old path. The debug tests can stay green because debug still owns the replay. Pointing release at the compact JSON with the existing NDJSON parser also fails because the formats differ.
3. In `app/build.gradle.kts`, add a release override inside the existing `release` block and retain the default replay path for debug.

   ```kotlin
   buildConfigField(
       "String",
       "DISPATCH_DIAGNOSTICS_ASSET",
       "\"dispatch/dispatch_diagnostics_summary.json\"",
   )
   ```

4. In `DispatchDiagnostics.kt`, keep the public shape of `load()` and its IO dispatcher. Extract the existing streaming loop into an NDJSON reader that takes a `BufferedReader`. In `load()`, open the configured asset once with `.bufferedReader().use { reader -> … }`. Dispatch `.ndjson` to the existing loop and `.json` to the compact reader. Reject unsupported extensions with `IOException`. The compact reader parses a single `JSONObject(reader.readText())`, requires `schemaVersion == 1`, and constructs `DispatchDiagnosticsSummary` from `eventCount`, `serverErrorCount`, and `lastEventAt`. Check that the event count is positive, errors fall between zero and the event count, and the timestamp is nonblank. Preserve the `JSONException` to `IOException` conversion so missing or malformed diagnostics reach the existing UI error state.
5. Keep release optimization enabled. R8 rules operate on code and resources. The Android asset merger packages the raw replay because of its source-set location, and changes to DEX keep rules leave that cause in place.

## Phase 3 — Verify the complete fix

```sh
./gradlew :app:assembleRelease :app:assembleDebug --console=plain
./gradlew testDebugUnitTest --console=plain
wc -c < "$release_apk"
unzip -l "$release_apk" 'assets/dispatch/*'
unzip -l "$debug_apk" 'assets/dispatch/*'
./gradlew :app:connectedDebugAndroidTest --console=plain
```

- Open the new release in **Build > Analyze APK…**, choose **Compare with previous APK…**, and select `$task_apks/baseline.apk`. The release should contain the compact summary and both snapshot assets. The debug APK should contain the replay and both snapshot assets. Expect both debug device tests and all 12 debug unit tests to pass. The JVM report is `app/build/reports/tests/testDebugUnitTest/index.html`.
- Repeat the signed release check below and verify the same three diagnostic values. This exercises the release configuration and parser that the debug tests bypass.

If Gradle cannot resolve the Unified Test Platform runner, the same debug test APK can run directly on the emulator. Set `ANDROID_HOME` to the SDK path from SDK Manager.

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
"$ANDROID_HOME/platform-tools/adb" install --no-streaming -r "$debug_apk"
"$ANDROID_HOME/platform-tools/adb" install --no-streaming -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$ANDROID_HOME/platform-tools/adb" shell am instrument -w com.lexmer.fluxflow.test/androidx.test.runner.AndroidJUnitRunner
```

### Signed release check

Set `ANDROID_HOME` to the SDK path from SDK Manager. Use the installed build-tools version if it differs from `36.0.0`. The debug build creates the default debug keystore when needed. Use a clean emulator or one with FluxFlow already signed by the same key.

```sh
"$ANDROID_HOME/build-tools/36.0.0/apksigner" sign \
  --ks "$HOME/.android/debug.keystore" --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android \
  --out "$task_apks/release-smoke.apk" "$release_apk"
"$ANDROID_HOME/platform-tools/adb" install --no-streaming -r "$task_apks/release-smoke.apk"
"$ANDROID_HOME/platform-tools/adb" shell am force-stop com.lexmer.fluxflow
"$ANDROID_HOME/platform-tools/adb" shell am start -n com.lexmer.fluxflow/.MainActivity
```

1. Open **Diagnostics** and check the three values. Dismiss the dialog.
2. Confirm Work Orders shows **Inspect outlet pressure sensor**. Select **Completed** and check for **Reset basement leak alarm**.
3. Open **Sites**, select **Northgate Pump Station**, and check **Access notes**. Return to the list, tap **Go offline**, select **Inactive**, and tap **Reconnect**. Confirm **Westline Depot** loads.

## Setup verification

Built the baseline, move-only, and complete fix. On the API 37 emulator, the move-only release loaded Work Orders and showed the Diagnostics error. The signed complete fix displayed all three expected values and passed Work Orders filtering, Sites details, and offline reconnect. APK entry checks confirmed that the complete fix preserves the shared snapshot in both variants, keeps the raw capture in debug, and packages the matching compact summary in release. All 12 JVM tests passed. The shared replay and original reader are back in place, and the workspace release APK has been rebuilt at the starting size.

The debug APK also displayed the expected statistics from the raw capture on the emulator. The debug instrumentation APK built successfully. The local emulator timed out starting the instrumentation process before either test ran.
