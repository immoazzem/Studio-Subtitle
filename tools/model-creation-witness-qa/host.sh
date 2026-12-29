#!/usr/bin/env bash
set -euo pipefail
q="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -r "$tmp"' EXIT
cc -std=c11 -Wall -Wextra -Werror -O2 -fPIC -shared "$q/witness.c" -ldl -o "$tmp/witness.so"
python3 -B "$q/test_rules.py" "$tmp/witness.so"
python3 -B "$q/host_lifecycle.py" "$tmp/witness.so"
