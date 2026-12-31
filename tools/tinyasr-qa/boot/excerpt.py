"""Public emulator diagnostics: bounded tail, no environment dumps or raw secrets/paths."""
import os
from pathlib import Path
import re
import sys

def scrub(s):
    s=re.sub(r'\x1b\[[0-?]*[ -/]*[@-~]', '', s)
    s=''.join(ch if 32 <= ord(ch) <= 126 else ' ' for ch in s).strip()
    if re.search(r'(auth(?:entication|orization)?|password|credential|token|secret|api[-_ ]?key|jwt|-----begin)',s,re.I):
        return '[sensitive line omitted]'
    s=re.sub(r'\b(?:https?|file)://\S+', '[uri]', s)
    s=re.sub(r'(?<!\w)/(?:[^\s\'":;,()\[\]]+)', '[path]', s)
    s=re.sub(r'[A-Za-z0-9_+=-]{28,}', '[long value]', s)
    return s[:230]

def main():
    with Path(sys.argv[1]).open('rb') as f:
        end=f.seek(0,os.SEEK_END)
        f.seek(max(0,end-12000))
        lines=f.read().decode('utf-8','replace').splitlines()[-18:]
    print('total-bytes=',end)
    for line in lines:
        print('  |',scrub(line))
if __name__=='__main__':
    main()
