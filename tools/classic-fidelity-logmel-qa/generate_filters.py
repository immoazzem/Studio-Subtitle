"""Regenerate the sparse, nonzero binary32 weights from OpenAI's pinned MIT asset."""
from pathlib import Path
import hashlib, sys
import numpy as np
p=Path(sys.argv[1]); assert hashlib.sha256(p.read_bytes()).hexdigest()=='7450ae70723a5ef9d341e3cee628c7cb0177f36ce42c44b7ed2bf3325f0f6d4c'
m=np.load(p,allow_pickle=False)['mel_80'];assert m.shape==(80,201) and m.dtype==np.float32
print('// Derived from openai/whisper 5f86d1d MIT, assets/mel_filters.npz (mel_80 only).')
print('// Regenerate with tools/classic-fidelity-logmel-qa/generate_filters.py; keep bin order.')
for band,bin in zip(*np.nonzero(m)):
    print('{%d,%d,%sf},'%(band,bin,float(m[band,bin]).hex()))
