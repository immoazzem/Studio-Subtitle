#!/usr/bin/env bash
set -euo pipefail
d=$1
wj=https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav
cr=https://raw.githubusercontent.com/CrispStrobe/CrispASR/ce620b0cf3686d3a1a98ad1777ab85005aba5d7f
curl -fsSL --retry 2 "$wj/modules/repetition_cleaner.py" -o "$d/repetition_cleaner.py"
curl -fsSL --retry 2 "$wj/modules/subtitle_sanitizer.py" -o "$d/subtitle_sanitizer.py"
curl -fsSL --retry 2 "$cr/python/crispasr/_binding.py" -o "$d/_binding.py"
curl -fsSL --retry 2 "$cr/src/crispasr_c_api.cpp" -o "$d/crispasr_c_api.cpp"
# Exact Linux CPython 3.13 wheel from WhisperJAV's uv.lock; import locally, no installer.
curl -fsSL --retry 2 https://files.pythonhosted.org/packages/2a/be/ff61f28f9273658cfe23acbbac5217221f6519960ed401e61dfdab12bc35/regex-2026.7.19-cp313-cp313-manylinux2014_x86_64.manylinux_2_17_x86_64.manylinux_2_28_x86_64.whl -o "$d/regex.whl"
(cd "$d"; printf '%s\n' \
    'a15197e37f79298ca3f16f67b27de6f65ee3aaf9e257735adcf05b7e1d83e2f8  repetition_cleaner.py' \
    '8276f470a19b0b67813444777fc120fcd03fa8cb2660aec567ae32be20b8fa5c  subtitle_sanitizer.py' \
    'c0d702548d89d572b2929879bc883bb7a4c4709efafe4512cadee56c55c9bd15  regex.whl' | sha256sum -c -)
python3.13 -m zipfile -e "$d/regex.whl" "$d/regex-wheel"
PYTHONPATH="$d/regex-wheel:$d/pysrt-1.1.2:$d/chardet.whl" python3.13 tools/crisp-lines-qa/repetition_oracle.py "$d" "${@:2}"
