#!/usr/bin/env bash
set -euo pipefail
q="$(cd "$(dirname "$0")" && pwd)"
python3 -B "$q/test_generation.py"
classes="$(mktemp -d)"
compiler=(javac)
if ! command -v javac >/dev/null; then compiler=(java -XX:-UsePerfData -m jdk.compiler/com.sun.tools.javac.Main); fi
"${compiler[@]}" -source 17 -target 17 -Xlint:-options -d "$classes" "$q/PrivateGenerations.java" "$q/HostAuthority.java" "$q/LegacyInput.java" "$q/LegacyHost.java"
python3 -B "$q/test_legacy.py" "$classes"
