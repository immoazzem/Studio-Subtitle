#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -d "$tmp" app/src/debug/java/com/studiosubtitle/OwnedFixtureHeaders.java tools/model-pipeline-owned-qa/OwnedHeadersTest.java
java -cp "$tmp" com.studiosubtitle.OwnedHeadersTest
