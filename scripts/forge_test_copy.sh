#!/bin/bash
set -euo pipefail

# Prepares a copy of the project in which Forge can run the Steve GameTests of one namespace.
# Forge does not start from a path with non-ASCII characters, and unlike NeoForge it does not register
# test instances by itself; without the generated files it passes without running a single Steve test.
#
# Usage: scripts/forge_test_copy.sh <copy directory> <namespace> [LLM calls per goal, default 0]
# Then:  cd <copy directory> && ./gradlew :runGameTestServer -PgameTestNamespaces=<namespace>
#        cd <copy directory> && scripts/survival_proof.sh forge 1 2 3        (namespace steve_proof)

cd "$(dirname "$0")/.."

[ $# -ge 2 ] || { sed -n '3,12p' "$0" >&2; exit 2; }
COPY="$1"
NAMESPACE="$2"
LLM_CALLS="${3:-0}"
# The copy is mirrored with --delete, so it must be new or one that this script made.
if [ -d "$COPY" ] && [ -n "$(ls -A "$COPY")" ] && [ ! -f "$COPY/.forge-test-copy" ]; then
    echo "$COPY exists and was not made by this script" >&2
    exit 2
fi
mkdir -p "$COPY"
touch "$COPY/.forge-test-copy"
rsync -a --delete --exclude .git --exclude .gradle --exclude /build --exclude /neoforge/build \
    --exclude '/run*' --exclude '/neoforge/run*' --exclude /.forge-test-copy ./ "$COPY/"

python3 - "$COPY" "$NAMESPACE" <<'PY'
import json, pathlib, re, sys
copy, wanted = pathlib.Path(sys.argv[1]), sys.argv[2]
count = 0
for source in (copy / "src/main/java/com/steve/ai/gametest").glob("*GameTests.java"):
    text = source.read_text().replace("SteveMod.MODID", '"steve"')
    namespace = re.search(r'@SteveGameTestNamespace\("(\w+)"\)', text)
    if not namespace or namespace.group(1) != wanted:
        continue
    constants = {name: int(value.replace("_", ""))
                 for name, value in re.findall(r"static final int (\w+) = ([\d_]+);", text)}

    def number(options, key, default):
        match = re.search(key + r"\s*=\s*([^,]+)", options)
        if not match:
            return default
        expression = re.sub(r"(?<=\d)_(?=\d)", "", match.group(1).strip())
        expression = re.sub(r"[A-Z_]+", lambda name: str(constants[name.group()]), expression)
        if not re.fullmatch(r"[\d+* ]+", expression):
            raise SystemExit(f"Cannot read {key} in {source}: {expression}")
        return eval(expression)

    for options, method in re.findall(r"@SteveGameTest\(([^)]*)\)\s*public static void (\w+)\(", text):
        name = re.sub(r"[A-Z]", lambda capital: "_" + capital.group().lower(), method)
        target = copy / f"src/main/resources/data/{wanted}/test_instance/{name}.json"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps({
            "type": "minecraft:function", "function": f"{wanted}:{name}",
            "environment": "minecraft:default", "structure": "minecraft:empty",
            "max_ticks": number(options, "maxTicks", 100), "setup_ticks": 1, "required": True,
            # Files allow at most 128.
            "sky_access": True, "padding": min(128, number(options, "padding", 0))}, indent=2))
        count += 1
if not count:
    raise SystemExit(f"No tests in namespace {wanted}")
print(f"{count} tests of {wanted}")
PY

mkdir -p "$COPY/run-gametest/config"
cat > "$COPY/run-gametest/config/steve-common.toml" <<CONFIG
[autonomy]
enabled = true
mode = "GOAL_DRIVEN"
localPlanning = true
maxLlmCallsPerGoal = $LLM_CALLS
CONFIG
