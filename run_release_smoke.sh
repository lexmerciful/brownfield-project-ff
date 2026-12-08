#!/usr/bin/env bash
set -euo pipefail

usage() {
  printf 'Usage: %s {baseline|move-only|fixed} [--apk-only]\n' "$0" >&2
  exit 2
}

fail() {
  printf '%s\n' "$*" >&2
  exit 1
}

phase="${1:-}"
case "$phase" in
  baseline|move-only|fixed) ;;
  *) usage ;;
esac
case "${2:-}" in
  ''|--apk-only) ;;
  *) usage ;;
esac
[[ $# -le 2 ]] || usage

cd -- "$(dirname -- "$0")"
recording_apks="$PWD/build/task2-recording"
studio_jdk="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
if [[ -z "${JAVA_HOME:-}" && -x "$studio_jdk/bin/java" ]]; then
  export JAVA_HOME="$studio_jdk"
fi

gradle_tasks=(:app:assembleRelease)
if [[ "$phase" != move-only ]]; then
  gradle_tasks+=(:app:assembleDebug)
fi
./gradlew "${gradle_tasks[@]}" --console=plain

shopt -s nullglob
release_apks=(app/build/outputs/apk/release/*.apk)
[[ ${#release_apks[@]} -eq 1 ]] || fail 'Expected one release APK in app/build/outputs/apk/release.'
release_apk="${release_apks[0]}"
[[ "$release_apk" == *-unsigned.apk ]] || fail 'Expected an unsigned release APK. Remove the release signingConfig override so the byte count uses the unsigned build.'

mkdir -p "$recording_apks"
saved_apk="$recording_apks/$phase.apk"
cp "$release_apk" "$saved_apk"
apk_bytes=$(wc -c < "$saved_apk")
printf '\nUnsigned %s APK: %s\n' "$phase" "$saved_apk"
printf 'Size: %d bytes (budget: 2097152 bytes)\n' "$apk_bytes"

if [[ "${2:-}" == --apk-only ]]; then
  exit 0
fi

sdk_dir="${ANDROID_HOME:-}"
if [[ -z "$sdk_dir" && -f local.properties ]]; then
  sdk_dir=$(sed -n 's/^sdk\.dir=//p' local.properties)
fi
[[ -n "$sdk_dir" ]] || fail 'Set the Android SDK location in Android Studio or export ANDROID_HOME.'
adb="$sdk_dir/platform-tools/adb"
signer="$sdk_dir/build-tools/36.0.0/apksigner"
if [[ ! -x "$signer" ]]; then
  for installed_signer in "$sdk_dir"/build-tools/*/apksigner; do
    if [[ -x "$installed_signer" ]]; then
      signer="$installed_signer"
      break
    fi
  done
fi
[[ -x "$adb" && -x "$signer" ]] || fail "adb or apksigner is missing from $sdk_dir. Check SDK Manager."
debug_keystore="$HOME/.android/debug.keystore"
[[ -f "$debug_keystore" ]] || fail 'The debug keystore is missing. Run the baseline phase first to build debug.'

signed_apk="$recording_apks/$phase-signed.apk"
"$signer" sign \
  --ks "$debug_keystore" --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android \
  --out "$signed_apk" "$saved_apk"
"$signer" verify "$signed_apk"

adb_target=(-e)
if [[ -n "${ANDROID_SERIAL:-}" ]]; then
  adb_target=(-s "$ANDROID_SERIAL")
fi
"$adb" "${adb_target[@]}" install --no-streaming -r "$signed_apk"
"$adb" "${adb_target[@]}" shell am force-stop com.lexmer.fluxflow
"$adb" "${adb_target[@]}" shell am start -W -n com.lexmer.fluxflow/.MainActivity
