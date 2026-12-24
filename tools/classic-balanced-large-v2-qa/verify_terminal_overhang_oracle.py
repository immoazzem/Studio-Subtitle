"""Actual raw 40ms overhang: original pinned desktop split preserves raw end,
advances actual frames. No actual DTW or new inference in this oracle."""
from pathlib import Path
from types import SimpleNamespace
import ast,hashlib,struct,sys
if sys.flags.optimize:raise SystemExit("Assertions required")
s=Path('transcribe.py').read_bytes()
assert hashlib.sha1(f'blob {len(s)}\0'.encode()+s).hexdigest()=='51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558'
b=Path('actual-boundary-raw.ctl1').read_bytes()
assert hashlib.sha256(b).hexdigest()=='2017996d67bec61a0d4f7f45377e45b929af4ccb952dd9cad2f0eb3b03241b6a'
ids=list(struct.unpack_from('<43I',b,20))
fn=next(x for x in ast.walk(ast.parse(s)) if isinstance(x,ast.FunctionDef) and x.name=='_split_segments_by_timestamps')
ctx={};exec(compile(ast.Module(body=[fn],type_ignores=[]),'pinned','exec',flags=0x1000000,dont_inherit=True),ctx)
out,next,terminal=ctx[fn.name](SimpleNamespace(time_precision=.02,input_stride=2),SimpleNamespace(timestamp_begin=50364),ids,19.04,1996,19.96,1904)
assert terminal and next==3900 and len(out)==1 and len([i for i in out[0]['tokens'] if i<50257])==41 and abs(out[0]['end']-39.04)<1e-9
print('PINNED_ACTUAL_RAW_OVERHANG: terminal',terminal,'next',next,'raw endpoint',out[0]['end'],'text IDs',41)
