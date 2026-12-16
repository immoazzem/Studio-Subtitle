#!/usr/bin/env python3
"""Validate the real native compile database used by the APK workflow."""
import json
import pathlib
import re
import shlex
import sys

variant = sys.argv[1] if len(sys.argv) > 1 else "Debug"
if variant not in {"Debug", "Release"}:
    raise SystemExit("Expected Debug or Release")
build_types = {"Debug"} if variant == "Debug" else {"Release", "RelWithDebInfo"}

matrices = list(pathlib.Path("app/.cxx").rglob("compile_commands.json"))
if not matrices:
    raise SystemExit("No Android native compile_commands.json found")

targets = {
    "native_asr.cpp": "JNI",
    "firered_vad.cpp": "speech detection",
    "crispasr.cpp": "Whisper",
}
seen = {}

for db in matrices:
    if not build_types.intersection(db.parts) or "arm64-v8a" not in db.parts:
        continue
    for command in json.loads(db.read_text()):
        file = pathlib.Path(command["file"]).name
        if file not in targets:
            continue
        argv = command.get("arguments") or shlex.split(command["command"])
        flags = [flag for flag in argv if re.fullmatch(r"-O(?:[0-3szg]|fast)?", flag)]
        if not flags or flags[-1] not in ("-O2", "-O3", "-Ofast"):
            raise SystemExit(f"{targets[file]} {file} does not end with optimization enabled: {flags}")
        seen[file] = flags[-1]
for file in targets:
    if file not in seen:
        raise SystemExit(f"Missing Android {variant} compile command for {file}")
for file, flag in seen.items():
    print(f"Verified ARM64 {variant} {targets[file]}: {file} uses {flag}")
