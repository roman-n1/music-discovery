#!/usr/bin/env bash
# Run under a dedicated X11 display, e.g. xvfb-run -a bash scripts/smoke-desktop.sh.
set -euo pipefail

app=build/compose/binaries/main/app/music-discovery/bin/music-discovery
test -x "$app"
# The packaged Ktor Java engine needs this JDK module even if the user never chooses a file.
grep -E '(^|[[:space:]"])java[.]net[.]http([[:space:]"]|$)' "${app%/bin/*}/lib/runtime/release"
grep -E '(^|[[:space:]"])jdk[.]httpserver([[:space:]"]|$)' "${app%/bin/*}/lib/runtime/release"
log=$(mktemp)
"$app" >"$log" 2>&1 &
pid=$!
cleanup() {
    kill "$pid" 2>/dev/null || true
    wait "$pid" 2>/dev/null || true
    rm -f "$log"
}
trap cleanup EXIT
deadline=$((SECONDS + 30))
while (( SECONDS < deadline )); do
    if ! kill -0 "$pid" 2>/dev/null; then
        cat "$log" >&2
        exit 1
    fi
    if xwininfo -root -tree | grep -F '"Music Discovery"'; then
        echo 'Packaged Desktop application opened its window.'
        exit 0
    fi
    sleep 0.25
done
cat "$log" >&2
echo 'No Music Discovery window appeared.' >&2
exit 1
