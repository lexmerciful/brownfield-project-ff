# DAWN Task 2 — Remove the QA replay capture from the FluxFlow release APK

## Task brief

The release APK ships an 80,000-event synthetic QA replay capture that was copied into the shared assets during dispatch sync testing. QA still needs the capture in debug builds. Ship a release APK of **at most 2,097,152 bytes (2 MiB)** and keep the bundled dispatch data working on both tabs. Measure the unsigned, universal release APK produced by Gradle.

| Measurement | Starting release | Fixed release |
| --- | ---: | ---: |
| APK on disk | 6,053,579 bytes (5.77 MiB) | 1,298,796 bytes (1.24 MiB) |
| APK contribution from `assets/dispatch/qa_dispatch_replay.ndjson` | 4,754,626 bytes (4.53 MiB) | 0 bytes |

| Time | Work |
| --- | --- |
| ~5 min | Build the baseline release and locate the oversized entry in APK Analyzer. |
| ~8 min | Trace the dispatch loader, then change which variant packages the QA capture. |
| ~7 min | Rebuild, compare the APKs, run the existing tests, and smoke-test the optimized release. |

Sync Gradle and start an emulator before the timed session. The measurements use AGP 9.4.0, the Android 17 SDK (API 37), Gradle 9.6.0, and a JDK 25 daemon. Set the Android Studio Gradle JDK to JDK 25. On macOS with Android Studio's bundled JDK 25, use `export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"` for the terminal commands if needed.

## Files involved

| Path | Role |
| --- | --- |
| `app/build.gradle.kts` | Enables release optimization for the existing library package scope and uses the standard Android asset source sets. |
| `app/src/main/keepRules/rules.keep` | Project R8 rule file. The setup pins the `kotlin.collections` package to prevent a release startup `IllegalAccessError` involving a package-private parent class. |
| `app/src/main/assets/dispatch/qa_dispatch_replay.ndjson.gz` | Gzipped QA capture in the shared source set. Its position makes it ship in both variants. |
| `app/src/main/assets/dispatch/snapshot_index.json` | Runtime manifest whose `snapshotAsset` field selects the bundled snapshot by asset path. |
| `app/src/main/assets/dispatch/snapshot_v1.json` | Both tabs' required data. The setup relocates the original `app/src/main/assets/dispatch_snapshot.json` with its contents intact. |
| `app/src/main/java/com/lexmer/fluxflow/data/DispatchSnapshot.kt` | Reads the index and opens its referenced asset on the IO dispatcher. |
| `app/src/debug/assets/dispatch/qa_dispatch_replay.ndjson.gz` | Destination for the capture during the fix. |

## Reproduce and diagnose

From the project root, build and save the baseline APK for comparison.

```sh
./gradlew :app:assembleRelease --console=plain
release_apk=app/build/outputs/apk/release/app-release-unsigned.apk
task_apks=$(mktemp -d)
cp "$release_apk" "$task_apks/baseline.apk"
wc -c < "$task_apks/baseline.apk"
```

1. In Android Studio, choose **Build > Analyze APK…** and open the saved `baseline.apk`. Expand `assets` > `dispatch` and inspect `qa_dispatch_replay.ndjson`. The build expands the `.gz` source as it merges assets and compresses the resulting entry in the APK. Use **Raw File Size** to see its contribution to the packaged APK and the on-disk byte count above for the size budget. [Android Studio APK Analyzer](https://developer.android.com/studio/debug/apk-analyzer)
2. Preview `snapshot_index.json` in the same APK and follow `snapshotAsset` to `dispatch/snapshot_v1.json`. `DispatchSnapshot` resolves that path at runtime through `AssetManager`. Work Orders and Sites use the same loader. Removing or renaming the referenced asset can make both boards show a load error while the debug store tests pass with fake repositories.
3. Confirm the large entry belongs to `src/main/assets`. Android merges shared assets into debug and release. The `debug` source set can retain the capture at the same APK path for QA. [Android build source sets](https://developer.android.com/build/build-variants#sourcesets)

## Apply the targeted fix

1. Move just the QA capture to debug assets. Keep the `dispatch/` segment so QA can use the same asset path.

   ```sh
   mkdir -p app/src/debug/assets/dispatch
   mv app/src/main/assets/dispatch/qa_dispatch_replay.ndjson.gz app/src/debug/assets/dispatch/
   ```

2. Keep `snapshot_index.json` and `snapshot_v1.json` in shared assets. A directory-wide exclusion would remove the runtime inputs with the replay. Removing the replay from the project would also take it away from QA. The source-set move preserves both consumers and keeps the capture available at full fidelity in debug.
3. Leave the existing optimization and R8 rule file as configured. The oversized entry is an APK asset copied from a shared source directory. The asset merger controls its inclusion, and the source-set move fixes it for release alone.

## Verify the fix

In the same shell, rebuild both variants and run the existing JVM suite.

```sh
./gradlew :app:assembleRelease :app:assembleDebug --console=plain
./gradlew testDebugUnitTest --console=plain
debug_apk=app/build/outputs/apk/debug/app-debug.apk
wc -c < "$release_apk"
unzip -l "$release_apk" 'assets/dispatch/*'
unzip -l "$debug_apk" 'assets/dispatch/*'
```

Open the rebuilt release in **Build > Analyze APK…**. Choose **Compare with previous APK…** and select `$task_apks/baseline.apk`. Expect the release APK to be about 1.24 MiB, below budget. The release should still contain both JSON assets and have no replay entry. The debug APK should contain all three dispatch assets. Expect all 12 debug unit tests to pass. The HTML report is `app/build/reports/tests/testDebugUnitTest/index.html`.

### Release emulator check

Install a locally signed copy of the optimized release. Use a clean emulator or one with FluxFlow already signed by the same key. The Android Studio debug run configuration exercises a different variant. Set `ANDROID_HOME` to the SDK location shown in Android Studio's SDK Manager and use the installed build-tools version in place of `36.0.0` if needed. `:app:assembleDebug` creates the default debug keystore if it is missing.

```sh
"$ANDROID_HOME/build-tools/36.0.0/apksigner" sign \
  --ks "$HOME/.android/debug.keystore" --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android \
  --out "$task_apks/release-smoke.apk" "$release_apk"
"$ANDROID_HOME/platform-tools/adb" install -r "$task_apks/release-smoke.apk"
"$ANDROID_HOME/platform-tools/adb" shell am force-stop com.lexmer.fluxflow
"$ANDROID_HOME/platform-tools/adb" shell am start -n com.lexmer.fluxflow/.MainActivity
```

1. Confirm **Work Orders** shows **Inspect outlet pressure sensor**. Select **Completed** and confirm **Reset basement leak alarm** appears.
2. Open **Sites**, confirm **Northgate Pump Station** is listed, then open it and check that **Access notes** loads.
3. Return to the list. Use **Go offline**, select **Inactive**, then tap **Reconnect**. Confirm **Westline Depot** loads without a board error.

## Setup verification

The baseline and the proposed source-set move both built successfully. APK entry checks confirmed that the move removes the replay from release, preserves the same replay in debug, and leaves the contents of every other release entry intact. All 12 debug unit tests passed. The signed fixed release passed the API 37 emulator checks for Work Orders filtering, Sites details, and offline reconnect. The QA capture has been restored to `src/main` and the bloated release APK rebuilt for the exercise.
