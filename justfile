# Caret task runner. `just` lists the recipes.

set shell := ["bash", "-eu", "-o", "pipefail", "-c"]

default:
    @just --list

# Install the pre-commit hook that runs the invariant checks and gitleaks
hooks:
    ln -sf ../../tools/pre-commit.sh .git/hooks/pre-commit

# Debug build, unit tests, lint and the invariant checks (the gate from CLAUDE.md)
check:
    ./gradlew assembleDebug testDebugUnitTest lintDebug
    tools/check-invariants.sh HEAD
    test -z "$(git status --porcelain terminal-core/src)"

# Local R8 check, debug-signed. Never distribute the result.
release-check:
    ./gradlew assembleRelease -Pcaret.allowDebugSignedRelease=true
