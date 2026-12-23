#!/bin/bash
set -uo pipefail

# Ten game days in a natural world, without players and without a single command.
# Passes when Steve made an iron pickaxe, died at most 3 times and stayed within 24 LLM calls per day.
#
# Usage: scripts/survival_proof.sh [neoforge|forge] [seed ...]      (default: neoforge 1 2 3)
#
# A seed starts in the same area, but a run is not repeatable tick by tick.
# For Forge, run it in a copy made by scripts/forge_test_copy.sh, which explains why.

cd "$(dirname "$0")/.."

LOADER="${1:-neoforge}"
[ $# -gt 0 ] && shift
SEEDS=("$@")
[ ${#SEEDS[@]} -eq 0 ] && SEEDS=(1 2 3)

case "$LOADER" in
    neoforge) TASK=":neoforge:runGameTestServer" ;;
    forge) TASK=":runGameTestServer" ;;
    *) echo "Unknown loader: $LOADER" >&2; exit 2 ;;
esac

mkdir -p build/survival-proof
FAILED=0
for SEED in "${SEEDS[@]}"; do
    LOG="build/survival-proof/$LOADER-$SEED.log"
    echo "== $LOADER, seed $SEED ($LOG)"
    if ./gradlew "$TASK" -PneoDisableRecompilation -PnaturalWorld \
            -PgameTestNamespaces=steve_proof -PproofSeed="$SEED" --console=plain > "$LOG" 2>&1 \
            && grep -q "PROOF day 10" "$LOG"; then
        echo "PASSED"
    elif grep -q "PROOF seed" "$LOG"; then
        echo "FAILED"
        FAILED=1
    else
        echo "DID NOT START, see the log"
        FAILED=1
    fi
    grep -oE "PROOF (seed|day (1|5|10):).*|- steve_proof:.*|error: .*| died at .*" "$LOG"
done
exit $FAILED
