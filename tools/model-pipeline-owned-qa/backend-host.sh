#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -d "$tmp" app/src/debug/java/com/studiosubtitle/{OwnedFixtureHeaders,OwnedFixtureBody}.java tools/model-pipeline-owned-qa/{OwnedHeadersTest,OwnedReadLegTest}.java
java -cp "$tmp" com.studiosubtitle.OwnedHeadersTest
java -cp "$tmp" com.studiosubtitle.OwnedReadLegTest
python3 -B tools/model-pipeline-owned-qa/receipt_schema_test.py
