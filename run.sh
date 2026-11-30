#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
mkdir -p out
javac -encoding UTF-8 --release 21 -cp lib/gson-2.14.0.jar -d out src/*.java
java -cp out:lib/gson-2.14.0.jar Main "$@"
