#!/usr/bin/env bash
# Sanity checks on the built APK (run in CI after assembleDebug):
#  - every activity declared in the merged manifest exists in the dex files
#  - required native libraries / assets are packaged
set -euo pipefail
APK="${1:?usage: verify_apk.sh app.apk}"
AA="$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer"
fail=0

pkg=$("$AA" manifest application-id "$APK")
classes=$("$AA" dex packages --defined-only "$APK" | awk '$1=="C"{print $NF}')
echo "Package: $pkg ($(echo "$classes" | wc -l) classes)"

activities=$("$AA" manifest print "$APK" | tr '\n' ' ' | grep -oE '<activity[^>]*android:name="[^"]+"' | sed -E 's/.*android:name="([^"]+)"/\1/')
if [[ -z "$activities" ]]; then echo "  could not read activities from the manifest"; fail=1; fi
for a in $activities; do
  [[ "$a" == .* ]] && a="$pkg$a"
  if echo "$classes" | grep -qxF "$a"; then echo "  ok activity $a"; else echo "  MISSING activity class $a"; fail=1; fi
done

files=$(unzip -Z1 "$APK")
for f in lib/arm64-v8a/libnote8vr.so lib/arm64-v8a/libGfxPluginCardboard.so lib/arm64-v8a/libc++_shared.so; do
  if echo "$files" | grep -qxF "$f"; then echo "  ok $f"; else echo "  MISSING $f"; fail=1; fi
done
for f in ${EXTRA_REQUIRED_FILES:-}; do
  if echo "$files" | grep -qxF "$f"; then echo "  ok $f"; else echo "  MISSING $f"; fail=1; fi
done
ls -la "$APK"
exit $fail
