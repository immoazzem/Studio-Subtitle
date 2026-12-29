#!/usr/bin/env bash
set -euo pipefail
q="$(cd "$(dirname "$0")" && pwd)"; cd "$q/../.."
classes="$(mktemp -d)"; compiler=(javac)
if ! command -v javac >/dev/null; then compiler=(java -XX:-UsePerfData -m jdk.compiler/com.sun.tools.javac.Main); fi
"${compiler[@]}" -Xlint:all,-options -Werror -source 17 -target 17 -d "$classes" "$q/QaReadPump.java" "$q/ReadPumpCheck.java"
java -XX:-UsePerfData -cp "$classes" com.studiosubtitle.ReadPumpCheck "$classes"
python3 -B "$q/test_reader_wiring.py"
