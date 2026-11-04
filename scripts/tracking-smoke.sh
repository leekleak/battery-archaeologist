#!/usr/bin/env bash
# End-to-end smoke test for continuous tracking on the emulator.
#
# It starts a session, waits for two minutes of samples, forces a real
# batterystats reset, verifies the app keeps running, then stops the session and
# opens the live report. It does not assert exact mAh values; the JVM tests cover
# stitching arithmetic.
set -euo pipefail
source "$(dirname "$0")/env.sh"

fail() { echo "FAIL: $*" >&2; exit 1; }

layout() {
  "$ANDROID_CLI" layout --device="$SERIAL" --flat --full 2>/dev/null || true
}

wait_for_tag() {
  local tag="$1" tries="${2:-30}"
  for _ in $(seq 1 "$tries"); do
    if layout | grep -q "\"resource-id\":\"$tag\""; then
      return 0
    fi
    sleep 1
  done
  return 1
}

tap_tag() {
  "$ANDROID_CLI" input --device="$SERIAL" tap "id=$1" >/dev/null 2>&1 || true
}

"$ADB" -s "$SERIAL" get-state >/dev/null 2>&1 || fail "emulator $SERIAL is not running"
require_emulator
[[ "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed | tr -d '\r')" == "1" ]] \
  || fail "boot not complete"
"$ADB" -s "$SERIAL" shell pm path "$APP_PACKAGE" >/dev/null 2>&1 \
  || fail "app not installed"
"$ADB" -s "$SERIAL" shell pidof shizuku_server >/dev/null 2>&1 \
  || fail "Shizuku server is not running"

"$ADB" -s "$SERIAL" shell pm grant "$APP_PACKAGE" android.permission.POST_NOTIFICATIONS \
  >/dev/null 2>&1 || true

"$ADB" -s "$SERIAL" logcat -c
"$ADB" -s "$SERIAL" shell am force-stop "$APP_PACKAGE"
"$ADB" -s "$SERIAL" shell am start -W -n "$APP_PACKAGE/.MainActivity" >/dev/null

wait_for_tag reports_home 20 || fail "reports home did not appear"
wait_for_tag btn_start_tracking 20 || fail "start tracking action did not appear"

echo "Starting continuous tracking…"
tap_tag btn_start_tracking
wait_for_tag btn_stop_tracking 30 || fail "tracking did not become active"
echo "Waiting for the first samples…"
sleep 75

if ! layout | grep -q '"resource-id":"saved_report_'; then
  fail "no continuous session appeared in the saved reports list"
fi

echo "Forcing a battery-stats reset in the middle of the session…"
"$ADB" -s "$SERIAL" shell dumpsys batterystats --reset >/dev/null
sleep 65

if ! layout | grep -q '"resource-id":"btn_stop_tracking"'; then
  fail "tracking stopped after the system reset"
fi

echo "Stopping tracking…"
tap_tag btn_stop_tracking
wait_for_tag btn_start_tracking 30 || fail "tracking did not stop"
sleep 2

session_tag="$(layout | grep -o '"resource-id":"saved_report_[^"]*continuous[^"]*"' | head -1 || true)"
session_tag="${session_tag#\"resource-id\":\"}"
session_tag="${session_tag%\"}"
[[ -n "$session_tag" ]] || fail "no finished continuous session found"
echo "Opening $session_tag"
tap_tag "$session_tag"
wait_for_tag continuous_summary 30 || fail "continuous summary did not appear"

# Apps tab and the pinned usage screen.
wait_for_tag tab_apps 10 || true
tap_tag tab_apps
wait_for_tag btn_plot_pinned_usage 20 \
  || fail "pinned usage action did not appear on the Apps tab"
tap_tag btn_plot_pinned_usage
wait_for_tag btn_back 10 || fail "pinned usage screen did not open"
if ! layout | grep -q '"text":"Pinned app usage"'; then
  fail "pinned usage screen title did not appear"
fi
tap_tag btn_back
wait_for_tag btn_plot_pinned_usage 10 \
  || fail "back from pinned usage did not return to the Apps tab"

"$ADB" -s "$SERIAL" logcat -d -v brief > "$ARTIFACTS/tracking-smoke.log" 2>/dev/null || true
if grep -q "FATAL EXCEPTION" "$ARTIFACTS/tracking-smoke.log"; then
  fail "fatal exception during tracking; see artifacts/tracking-smoke.log"
fi

echo "Continuous tracking smoke test passed on $SERIAL"
