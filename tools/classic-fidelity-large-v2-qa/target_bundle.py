"""Inventory/verify a *preparation candidate* for the large-v2 QA ABI. Not a model loader.
No asset trust is conferred by a locally generated manifest; no model bytes leave this machine.
Run on a private, quiescent export directory. Graph metadata stays bounded; sidecars are streamed.
"""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import re
import stat
import sys

import onnx
from onnx import AttributeProto as A, TensorProto as T

REV="5f86d1d86363843179951550570367b37c5d6f78"
DIMS={"n_mels":80,"n_audio_ctx":1500,"n_audio_state":1280,"n_audio_head":20,"n_audio_layer":32,
      "n_vocab":51865,"n_text_ctx":448,"n_text_state":1280,"n_text_head":20,"n_text_layer":32}
HEADS=((10,12),(13,17),(16,11),(16,12),(16,13),(17,15),(17,16),(18,4),(18,11),(18,19),(19,11),
       (21,2),(21,3),(22,3),(22,9),(22,12),(23,5),(23,7),(23,13),(25,5),(26,1),(26,12),(27,15))
PREFIX="prefix"
FEATURES=(T.FLOAT,(1,1500,1280)); TOKENS=(T.INT64,(1,PREFIX))
ABI={"encoder":({"mel":(T.FLOAT,(1,80,3000))},{"features":FEATURES}),
     "decoder":({"tokens":TOKENS,"features":FEATURES},{"logits":(T.FLOAT,(1,PREFIX,51865))}),
     "alignment":({"tokens":TOKENS,"features":FEATURES},{"qk":(T.FLOAT,(len(HEADS),PREFIX,1500))})}
# This QA export contract intentionally supports simple single-directory, explicit external spans
# and standard numeric types only. Shared sidecars are counted once across all three graphs.
BYTES={T.FLOAT:4,T.FLOAT16:2,T.DOUBLE:8,T.INT64:8,T.INT32:4,T.INT16:2,T.INT8:1,
       T.UINT64:8,T.UINT32:4,T.UINT16:2,T.UINT8:1,T.BOOL:1,T.BFLOAT16:2}
MAX=(1<<63)-1
META_LIMIT=32*1024*1024
MAX_SIDECARS=128

def check(ok,msg):
    if not ok:raise ValueError(msg)
def decimal(s):
    check(re.fullmatch(r"0|[1-9][0-9]{0,18}",s) is not None,"invalid external range")
    v=int(s);check(v<=MAX,"invalid external range");return v
def stamp(st):return (st.st_dev,st.st_ino,st.st_size,st.st_mtime_ns,st.st_ctime_ns)
def regular(path):
    st=path.lstat()
    check(stat.S_ISREG(st.st_mode),"expected regular file")
    return st
def read_file(path,*,metadata=False):
    old=regular(path);n=old.st_size
    check(0<n<=MAX and (not metadata or n<=META_LIMIT),"unsupported file size")
    fd=os.open(path,os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd,"rb") as f:
        check(stamp(os.fstat(f.fileno()))==stamp(old),"file changed before inspection")
        if metadata:
            b=f.read(n+1);check(len(b)==n,"graph size changed");h=hashlib.sha256(b)
        else:
            b=None;h=hashlib.file_digest(f,"sha256")
        check(stamp(os.fstat(f.fileno()))==stamp(old)==stamp(regular(path)),"file changed during inspection")
    return ({"bytes":n,"sha256":h.hexdigest()},b,stamp(old))
def graph_io(info):
    result={}
    for item in info:
        check(item.name not in result and item.type.HasField("tensor_type"),"unrecognized graph ABI")
        t=item.type.tensor_type;check(t.HasField("shape"),"missing graph ABI shape")
        shape=tuple(d.dim_value if d.HasField("dim_value") else d.dim_param for d in t.shape.dim)
        result[item.name]=(t.elem_type,shape)
    return result
def tensors(graph):
    check(not graph.sparse_initializer,"unsupported sparse initializer")
    yield from graph.initializer
    for node in graph.node:
        check(node.domain in ("","ai.onnx"),"unsupported operator domain")
        for attr in node.attribute:
            if attr.type==A.TENSOR:yield attr.t
            elif attr.type==A.TENSORS:yield from attr.tensors
            elif attr.type==A.GRAPH:yield from tensors(attr.g)
            elif attr.type==A.GRAPHS:
                for g in attr.graphs:yield from tensors(g)
            elif attr.type in (A.SPARSE_TENSOR,A.SPARSE_TENSORS):raise ValueError("unsupported sparse constant")
def ext(t,directory,sidecars):
    if t.data_location!=T.EXTERNAL:
        check(not t.external_data,"unexpected external metadata");return False
    kv={e.key:e.value for e in t.external_data}
    check(len(kv)==len(t.external_data) and set(kv)=={"location","length","offset"},"unsupported external metadata")
    loc=kv["location"]
    check(re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]{0,74}\.(data|bin)",loc) is not None,"unsupported sidecar name")
    check(not any(t.HasField(k) if k=="raw_data" else bool(getattr(t,k)) for k in
                  ["raw_data","float_data","int32_data","int64_data","string_data","double_data","uint64_data"]),"mixed inline and external data")
    offset,length=decimal(kv["offset"]),decimal(kv["length"])
    check(t.data_type in BYTES and all(d>=0 for d in t.dims),"unsupported tensor type or dimension")
    check(length>0 and length==BYTES[t.data_type]*math.prod(t.dims),"wrong external tensor byte length")
    if loc not in sidecars:
        check(len(sidecars)<MAX_SIDECARS,"too many sidecars")
        try:sidecars[loc]=stamp(regular(directory/loc))
        except FileNotFoundError:raise ValueError("missing sidecar") from None
    n=sidecars[loc][2];check(n<=MAX and offset<=n and length<=n-offset,"external range exceeds file")
    return True
def inspect(directory):
    check(stat.S_ISDIR(directory.lstat().st_mode),"expected export directory")
    files={}; sidecars={};stamps={}
    for role,(ins,outs) in ABI.items():
        name=role+".onnx";files[name],b,stamps[name]=read_file(directory/name,metadata=True)
        m=onnx.load_model_from_string(b)
        check(not m.training_info and not m.functions and len(m.opset_import)==1 and
              m.opset_import[0].domain in ("","ai.onnx") and m.opset_import[0].version==17,"unsupported graph format")
        check(graph_io(m.graph.input)==ins and graph_io(m.graph.output)==outs,"large-v2 graph ABI mismatch: "+role)
        count=sum(ext(t,directory,sidecars) for t in tensors(m.graph))
        check(count>0,"graph must have explicit external parameter data")
        # The checker resolves sidecar paths: only invoke after screening all graph/nested tensor locations.
        onnx.checker.check_model(str(directory/name))
    for name,initial in sorted(sidecars.items()):
        files[name],_,stamps[name]=read_file(directory/name)
        check(initial==stamps[name],"sidecar changed between graph inspection and hashing")
    check({p.name for p in directory.iterdir()}==files.keys(),"export contains unreferenced files")
    check(all(stamp(regular(directory/n))==stamp0 for n,stamp0 in stamps.items()),"bundle changed during inspection")
    total=sum(v["bytes"] for v in files.values());check(total<=MAX,"bundle total out of range")
    return {"schema":1,"target":"large-v2","source_revision":REV,"status":"untrusted-preparation-candidate",
            "dimensions":DIMS,"alignment_heads":[list(h) for h in HEADS],"stage_bytes":total,
            "external_bytes":sum(files[n]["bytes"] for n in sidecars),"files":files}

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("action",choices=["inspect","verify"]);p.add_argument("directory",type=Path);p.add_argument("manifest",type=Path)
    a=p.parse_args()
    check(a.directory.resolve() not in a.manifest.resolve().parents,"keep manifest outside export directory")
    doc=inspect(a.directory)
    if a.action=="inspect":
        with a.manifest.open("x",encoding="utf8") as f: json.dump(doc,f,sort_keys=True,indent=2);f.write("\n")
    else:
        check(regular(a.manifest).st_size<=512*1024,"oversize manifest")
        check(doc==json.loads(a.manifest.read_text()),"bundle differs from supplied candidate manifest")
    print("Preparation candidate:",len(doc["files"]),"files,",doc["stage_bytes"],"bytes. Model origin and numerical behavior not established.")
if __name__=="__main__":
    try:main()
    except Exception as e:print(str(e),file=sys.stderr);sys.exit(1)
