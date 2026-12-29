#!/usr/bin/env bash
set -euo pipefail
base=app/src/main/java/com/studiosubtitle
debug=app/src/debug/java/com/studiosubtitle
test=tools/model-pipeline-owned-qa
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -d "$out" "$base"/{BoundModelJob,ExclusiveTransferSlot}.java "$debug"/OwnedFixturePublication.java "$test"/{PublicationFsTest,PublicationTraceTest}.java
java -Xmx96m -cp "$out" com.studiosubtitle.PublicationFsTest "$out"
java -Xmx96m -cp "$out" com.studiosubtitle.PublicationTraceTest "$out"
