#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
out="$(mktemp -d)"
trap 'test -n "$out" && rm -rf "$out"' EXIT
src=app/src/main/java/com/studiosubtitle
qa=tools/model-linkfree-qa
java -m jdk.compiler/com.sun.tools.javac.Main -d "$out" "$src"/{BoundModelJob,ExclusiveTransferSlot}.java "$qa"/{LinkFreeGate,LinkFreeHost}.java
java -cp "$out" com.studiosubtitle.LinkFreeHost "$out"
