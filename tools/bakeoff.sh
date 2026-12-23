#!/usr/bin/env bash
# Runs the live SSH tests N times on both backends (sshj, which ships, and MINA, test-only) and
# prints a Markdown table: failures per backend and test, skipped cases, and the resilience timings
# LiveServerResilienceTest prints. The evidence for ISSUES.md T16.4 (whether to switch to MINA).
#
#   tools/bakeoff.sh [runs]        (default 100)
set -euo pipefail
cd "$(dirname "$0")/.."

runs="${1:-100}"
out="$(mktemp -d)"
results=app/build/test-results/testDebugUnitTest

for i in $(seq 1 "$runs"); do
    rm -rf "$results"
    # A failing run is data, not a reason to stop.
    ./gradlew -q testDebugUnitTest --rerun \
        --tests '*LiveServer*' --tests '*OpenSshCrossCheckTest*' >/dev/null 2>&1 || true
    mkdir -p "$out/$i"
    cp "$results"/TEST-*.xml "$out/$i/" 2>/dev/null || echo "run $i: no results (build failed?)" >&2
    printf '.' >&2
done
echo >&2

python3 - "$out" "$runs" <<'PY'
import collections, glob, os, re, statistics, sys
import xml.etree.ElementTree as ET

out, runs = sys.argv[1], int(sys.argv[2])
fails = collections.Counter()       # (backend, test) -> count
skips = set()                       # (backend, test, reason)
cases = collections.Counter()       # backend -> test cases run
timings = collections.defaultdict(list)  # (backend, case) -> [ms]
empty_runs = 0
for run in sorted(os.listdir(out), key=int):
    files = glob.glob(os.path.join(out, run, "TEST-*.xml"))
    if not files:
        empty_runs += 1
        continue
    for f in files:
        root = ET.parse(f).getroot()
        for tc in root.iter("testcase"):
            m = re.search(r"\[(\w+)\]$", tc.get("name", ""))
            backend = m.group(1) if m else "-"
            name = re.sub(r"\[\w+\]$", "", tc.get("name", ""))
            cls = tc.get("classname", "").split(".")[-1]
            if tc.find("skipped") is not None:
                skips.add((backend, f"{cls} > {name}", (tc.find("skipped").get("message") or "").strip()))
                continue
            cases[backend] += 1
            if tc.find("failure") is not None or tc.find("error") is not None:
                fails[(backend, f"{cls} > {name}")] += 1
        out_text = (root.findtext("system-out") or "")
        for b, case, ms in re.findall(r"resilience backend=(\w+) case=([\w-]+) ms=(\d+)", out_text):
            timings[(b, case)].append(int(ms))

print(f"## Bake-off: {runs} runs" + (f" ({empty_runs} produced no results)" if empty_runs else ""))
print()
print("| Backend | Test cases run | Failed | Failure rate |")
print("|---|---|---|---|")
for b in sorted(cases):
    n = sum(c for (bb, _), c in fails.items() if bb == b)
    print(f"| {b} | {cases[b]} | {n} | {n / cases[b]:.2%} |")
print()
if fails:
    print("| Backend | Failing test | Failures |")
    print("|---|---|---|")
    for (b, t), c in sorted(fails.items(), key=lambda x: (-x[1], x[0])):
        print(f"| {b} | {t} | {c} |")
    print()
if skips:
    print("| Backend | Skipped test | Reason |")
    print("|---|---|---|")
    for b, t, r in sorted(skips):
        print(f"| {b} | {t} | {r} |")
    print()
print("| Backend | Resilience case | Median ms | Max ms | Samples |")
print("|---|---|---|---|---|")
for (b, case), v in sorted(timings.items()):
    print(f"| {b} | {case} | {statistics.median(v):.0f} | {max(v)} | {len(v)} |")
PY
rm -rf "$out"
