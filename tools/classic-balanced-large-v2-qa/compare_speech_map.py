'''Actual upstream restore_speech_timestamps on replayed words; synthetic gap placement only.'''
import ast,bisect,sys,hashlib
from types import SimpleNamespace
from typing import List,Optional,Iterable
from pathlib import Path
if sys.flags.optimize: raise SystemExit('Assertions required; do not use -O')
def node(file,typ,name):
 b=Path('upstream',file).read_bytes()
 sha=hashlib.sha1(f"blob {len(b)}\0".encode()+b).hexdigest()
 assert sha=={'vad.py':'318583843df53dc878e95c4cc9cdd3c24bb0b17e','transcribe.py':'51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558'}[file]
 print(f'PINNED {file} git_blob={sha}')
 return next(n for n in ast.parse(b).body if isinstance(n,typ) and n.name==name)
ctx=dict(bisect=bisect,List=List,Optional=Optional,Iterable=Iterable,Segment=SimpleNamespace)
for n in [node('vad.py',ast.ClassDef,'SpeechTimestampsMap'),node('transcribe.py',ast.FunctionDef,'restore_speech_timestamps')]:
 exec(compile(ast.Module(body=[n],type_ignores=[]),'pinned','exec'),ctx)
def check_layout(layout, rows):
 split,lead,gap=layout
 chunks=[dict(start=lead,end=lead+split),dict(start=lead+split+gap,end=lead+144000+gap)]
 segs=[]
 for segid,wi,s,e,ms,me in rows:
  if segid==len(segs):segs.append(SimpleNamespace(words=[]))
  assert len(segs[segid].words)==wi
  segs[segid].words.append(SimpleNamespace(start=s,end=e))
 actual=list(ctx['restore_speech_timestamps'](segs,chunks,16000))
 mapped=[(w.start,w.end) for seg in actual for w in seg.words]
 bad=[]
 for row,pair in zip(rows,mapped):
  if (row[4],row[5])!=pair: bad.append((row,pair))
 print(f'LAYOUT {split} words={len(rows)} mismatches={len(bad)}')
 for row,pair in bad[:4]: print('MISMATCH',row,'expected',pair)
 return len(bad)
layout=None;rows=[];total=0
for line in Path(sys.argv[1]).read_text().splitlines():
 f=line.split()
 if f[0]=='LAYOUT':
  if layout is not None:total+=check_layout(layout,rows)
  layout=tuple(map(int,f[1:]));rows=[]
 elif f[0]=='WORD':rows.append((int(f[1]),int(f[2]),*map(float,f[3:])))
assert layout is not None and len(rows)==39
total+=check_layout(layout,rows)
print('TOTAL_MISMATCHES',total)
sys.exit(bool(total))
