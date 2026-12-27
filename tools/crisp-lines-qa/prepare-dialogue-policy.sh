#!/usr/bin/env bash
# Immutable upstream snapshot only. Download text + three lockfile parser packages, not model weights.
set -euo pipefail
d="$1"
mkdir -p "$d"
base=https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c
while read -r blob path; do
    mkdir -p "$d/$(dirname "$path")"
    curl -fsSL --retry 2 "$base/$path" -o "$d/$path"
    test "$(git hash-object "$d/$path")" = "$blob"
done < tools/crisp-lines-qa/dialogue-policy-sources.txt

# Same exact libraries and hashes as the existing subtitle-cleanup oracle. No installer or project dependencies.
curl -fsSL --retry 2 https://files.pythonhosted.org/packages/31/1a/0d858da1c6622dcf16011235a2639b0a01a49cecf812f8ab03308ab4de37/pysrt-1.1.2.tar.gz -o "$d/pysrt.tar.gz"
curl -fsSL --retry 2 https://files.pythonhosted.org/packages/cf/6e/5a0b348fa4cd7847567a28c6e697ccf58391960bfd13a6e7473ee23ca2f2/chardet-7.6.0-py3-none-any.whl -o "$d/chardet.whl"
curl -fsSL --retry 2 https://files.pythonhosted.org/packages/2a/be/ff61f28f9273658cfe23acbbac5217221f6519960ed401e61dfdab12bc35/regex-2026.7.19-cp313-cp313-manylinux2014_x86_64.manylinux_2_17_x86_64.manylinux_2_28_x86_64.whl -o "$d/regex.whl"
(
    cd "$d"
    printf '%s\n' \
        'b4f844ba33e4e7743e9db746492f3a193dc0bc112b153914698e7c1cdeb9b0b9  pysrt.tar.gz' \
        '4076d795897ce45239825956a1334e134322ecc4bfe84dbb12acd5390de0fbc1  chardet.whl' \
        'c0d702548d89d572b2929879bc883bb7a4c4709efafe4512cadee56c55c9bd15  regex.whl' | sha256sum -c -
    tar -xzf pysrt.tar.gz
    python -m zipfile -e regex.whl regex-wheel
)
PYTHONPATH="$d/regex-wheel:$d/pysrt-1.1.2:$d/chardet.whl" python -B tools/crisp-lines-qa/dialogue_policy.py "$d"
