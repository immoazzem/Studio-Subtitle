"""Compare the C++ QA mapper with upstream Faster-Whisper word results."""
import math
import subprocess
from pathlib import Path

def verify_word_mapper(executable, pairs, probs, words, text):
    if not words or [t for w in words for t in w['tokens']] != list(text):
        raise ValueError('oracle omitted/reordered tokens')
    if len(probs) != len(text):
        raise ValueError('probability count')
    lengths = [len(w['tokens']) for w in words]
    rows = [f'{len(text)} {len(pairs)} {len(lengths)}']
    rows += [f'{int(t)} {int(f)}' for t,f in pairs]
    rows += [' '.join(format(float(p), '.17g') for p in probs), ' '.join(map(str,lengths))]
    result = subprocess.run([str(Path(executable).resolve(strict=True))], input='\n'.join(rows)+'\n', text=True, capture_output=True, check=True, timeout=10)
    lines=result.stdout.splitlines()
    if len(lines)!=len(words): raise ValueError('word group count differs')
    offset=0
    for i,(line,w,length) in enumerate(zip(lines,words,lengths)):
        a,b,s,e,p=line.split(); a,b,s,e=map(int,(a,b,s,e)); p=float(p)
        if (a,b)!=(offset,offset+length): raise ValueError(f'word {i} token range differs')
        if not (math.isclose(s/1000,w['start'],rel_tol=0,abs_tol=1e-8) and math.isclose(e/1000,w['end'],rel_tol=0,abs_tol=1e-8) and math.isclose(p,w['probability'],rel_tol=0,abs_tol=1e-6)):
            raise ValueError(f'word {i} timing/confidence differs')
        offset += length
    return len(words)
