#!/usr/bin/env python3
"""Usage: check-advisories.py FILE

Looks up every library in FILE (the output of `gradlew :app:dependencies --configuration
releaseRuntimeClasspath`) in the OSV database, and fails if one has a known vulnerability. The
Termux engine is a commit, which OSV doesn't cover.
"""
import json
import re
import sys
import urllib.request

LINE = re.compile(r"--- ([\w.-]+:[\w.-]+)(?::(\S+))?(?: -> (\S+))?")


def libraries(text: str) -> list[tuple[str, str]]:
    found = set()
    for name, asked, resolved in LINE.findall(text):
        # "a:b:1 -> 2" and "a:b -> 2" name a version, "a:b:1 -> c:d:2" another library.
        version = resolved or asked
        if version.count(":") == 2:
            name, version = version.rsplit(":", 1)
        found.add((name, version))
    return sorted(found)


def main() -> None:
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    with open(sys.argv[1], encoding="utf-8") as file:
        found = libraries(file.read())
    if len(found) < 20:
        sys.exit(f"only {len(found)} libraries found: has Gradle's output changed?")
    queries = [{"package": {"ecosystem": "Maven", "name": name}, "version": version} for name, version in found]
    request = urllib.request.Request(
        "https://api.osv.dev/v1/querybatch",
        json.dumps({"queries": queries}).encode(),
        {"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=60) as response:
        results = json.load(response)["results"]
    if len(results) != len(found):
        sys.exit("OSV did not answer for every library")
    bad = 0
    for (name, version), result in zip(found, results):
        for advisory in result.get("vulns", []):
            bad += 1
            print(f"{name} {version}: https://osv.dev/vulnerability/{advisory['id']}")
    print(f"{len(found)} libraries checked, {bad} advisories")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
