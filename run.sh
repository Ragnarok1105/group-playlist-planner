#!/usr/bin/env bash
set -eu

config=""
test_mode=false
case "${1:-}" in
    --test) test_mode=true; shift ;;
    --config)
        if [ "$#" -lt 2 ]; then
            echo "Provide the path to your Spotify settings after --config." >&2
            exit 1
        fi
        config="$2"
        case "$config" in /*) ;; *) config="$PWD/$config" ;; esac
        shift 2
        ;;
esac
if [ "$#" -ne 0 ]; then
    echo "Usage: bash run.sh [--test | --config path]" >&2
    exit 1
fi

cd "$(dirname "$0")"
mkdir -p out
if "$test_mode"; then
    javac -encoding UTF-8 --release 21 -cp lib/gson-2.14.0.jar -d out src/*.java tests/*.java
    for check in PlannerTest GenreLookupTest CurationTest TerminalFlowTest SpotifyPlaylistTest; do
        java -ea -cp out:lib/gson-2.14.0.jar "$check"
    done
else
    javac -encoding UTF-8 --release 21 -cp lib/gson-2.14.0.jar -d out src/*.java
    if [ -n "$config" ]; then set -- "$config"; fi
    java -cp out:lib/gson-2.14.0.jar Main "$@"
fi
