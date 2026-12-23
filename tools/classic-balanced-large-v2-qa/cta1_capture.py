"""Pinned host QA CTA1 capture; no inference, no synthetic fallback."""
import math
import operator
import os
import struct

def encode_cta1(ids, score, no_speech_prob, probs, path, frames):
    ids = [operator.index(i) for i in ids]
    probs = [float(p) for p in probs]
    path = [(operator.index(r), operator.index(c)) for r,c in path]
    frames = operator.index(frames)
    def need(ok, msg):
        if not ok:
            raise ValueError(msg)
    need(0 <= frames <= 3000 and len(ids) <= 448, 'Invalid CTA1 extent')
    need(all(0 <= i <= 51864 for i in ids), 'Invalid CTL1 token')
    need(math.isfinite(score) and math.isfinite(no_speech_prob) and 0 <= no_speech_prob <= 1, 'Invalid CTL1 score')
    capped = len(ids) + 4 >= 448
    n = sum(i < 50257 for i in ids)
    cols = frames // 2
    absent = capped or n == 0 or cols == 0
    if absent:
        need(not probs and not path, 'CTA1 alignment must be absent')
    else:
        need(len(probs) == n and len(probs) <= 443 and all(math.isfinite(p) and 0<=p<=1 for p in probs), 'Invalid CTA1 probabilities')
        need(1 <= len(path) <= min(n+cols,1943), 'Invalid CTA1 path count')
        need(path[0] == (0,0) and path[-1] == (n,cols-1), 'Invalid CTA1 endpoints')
        need(all(0<=r<=n and 0<=c<cols for r,c in path), 'Invalid CTA1 coordinate')
        need(all(0<=r-a<=1 and 0<=c-b<=1 and (r,c)!=(a,b) for (a,b),(r,c) in zip(path,path[1:])), 'Invalid CTA1 step')
    ctl=struct.pack('<4sIIff',b'CTL1',int(capped),len(ids),score,no_speech_prob)+struct.pack('<'+'I'*len(ids),*ids)
    need(20 <= len(ctl) <= 1812, 'Invalid CTL1 size')
    packet=(struct.pack('<4sIII',b'CTA1',len(ctl),len(probs),len(path))+ctl+
            struct.pack('<'+'f'*len(probs),*probs)+b''.join(struct.pack('<II',r,c) for r,c in path))
    need(36 <= len(packet) <= 20000, 'Invalid CTA1 payload size')
    return packet

def write_new(path, packet):
    """Never overwrite even an existing symlink; caller supplies private scratch directory."""
    fd=os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,0o600)
    try:
        with os.fdopen(fd,'wb') as f:
            f.write(packet); f.flush(); os.fsync(f.fileno())
    except BaseException:
        os.unlink(path)
        raise
