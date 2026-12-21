#!/usr/bin/env bash
set -euo pipefail
if (( $# > 3 )) || [[ ! ${1:-1} =~ ^[0-9]+$ || ! ${2:-3} =~ ^[1-9][0-9]*$ ]]; then
    echo 'Usage: bash run.sh [warmup>=0] [repeat>=1] [output-directory]' >&2
    exit 2
fi
src=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$src/../.." && pwd)
build="$root/Tai-e/build"
jars=("$build"/tai-e-all-*.jar)
[[ ${#jars[@]} == 1 && -f "${jars[0]}" ]] || { echo 'Run make build first' >&2; exit 1; }
dest=${3:-"$root/output/control"}
mkdir -p "$dest"
cd "$dest"
javac --release 17 -encoding UTF-8 -g -proc:none -d classes "$src/Control.java"
javac --release 17 -encoding UTF-8 -proc:none -cp "${jars[0]}" -d runner "$src/ControlRunner.java"
java -Xmx1g -Djava.library.path="$build/smt-native" -cp "runner:${jars[0]}" \
    pku.relational.ControlRunner "${1:-1}" "${2:-3}" 2> run.log || { tail -20 run.log; exit 1; }
python3 "$src/summarize.py" . --repeat "${2:-3}"
