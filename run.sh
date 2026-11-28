#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
mkdir -p out
if [ "${1:-}" = "--test" ]; then
    javac --release 21 -cp lib/gson-2.14.0.jar -d out src/*.java tests/PlannerTest.java
    java -ea -cp out:lib/gson-2.14.0.jar PlannerTest
else
    javac --release 21 -cp lib/gson-2.14.0.jar -d out src/*.java
    java -cp out:lib/gson-2.14.0.jar Main
fi
