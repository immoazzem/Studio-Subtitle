#!/usr/bin/env bash
set -euo pipefail
dir=$1
scope=$2
base=https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav
curl -fsSL --retry 2 "$base/crispasr/cleanup.py" -o "$dir/cleanup.py"
curl -fsSL --retry 2 "$base/config/sanitization_constants.py" -o "$dir/sanitization_constants.py"
# Use the small, exact pysrt source and universal chardet wheel from that commit's uv.lock.
# No package setup script, pip resolver, ML dependencies or recognizer weights.
curl -fsSL --retry 2 https://files.pythonhosted.org/packages/31/1a/0d858da1c6622dcf16011235a2639b0a01a49cecf812f8ab03308ab4de37/pysrt-1.1.2.tar.gz -o "$dir/pysrt.tar.gz"
curl -fsSL --retry 2 https://files.pythonhosted.org/packages/cf/6e/5a0b348fa4cd7847567a28c6e697ccf58391960bfd13a6e7473ee23ca2f2/chardet-7.6.0-py3-none-any.whl -o "$dir/chardet.whl"
(cd "$dir" && printf '%s\n' \
    'b4f844ba33e4e7743e9db746492f3a193dc0bc112b153914698e7c1cdeb9b0b9  pysrt.tar.gz' \
    '4076d795897ce45239825956a1334e134322ecc4bfe84dbb12acd5390de0fbc1  chardet.whl' | sha256sum -c -)
tar -xzf "$dir/pysrt.tar.gz" -C "$dir"
PYTHONPATH="$dir/pysrt-1.1.2:$dir/chardet.whl" python3 tools/crisp-lines-qa/cross_group_oracle.py "$dir" "$scope"
