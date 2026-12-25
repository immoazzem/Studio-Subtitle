#!/usr/bin/env bash
# Caller must create an empty network namespace. Fail before importing any third-party runtime.
set -euo pipefail
python="$1"
"$python" -c 'import socket,sys; names=sorted(n for _,n in socket.if_nameindex()); assert sys.platform=="linux" and names==["lo"],"network isolation missing"; print("Offline QA: loopback-only namespace")'
"$python" tools/classic-fidelity-large-v2-qa/test_conversion.py -v
"$python" tools/classic-fidelity-large-v2-qa/test_bundle.py -v
"$python" tools/classic-fidelity-large-v2-qa/test_official.py -v
