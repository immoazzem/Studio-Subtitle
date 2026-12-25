"""Offline, CPU-only conversion QA for pinned OpenAI Whisper. Never downloads a model.
The large-v2 profile is a candidate conversion recipe, not an accepted phone preset.
All inputs and outputs must be in private, quiescent working directories.
"""
import argparse
import dataclasses
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import socket
import stat
import subprocess
import sys
import tempfile

REV = "5f86d1d86363843179951550570367b37c5d6f78"
SYN = dict(n_mels=4,n_audio_ctx=12,n_audio_state=12,n_audio_head=3,n_audio_layer=2,
           n_vocab=40,n_text_ctx=12,n_text_state=12,n_text_head=3,n_text_layer=2)
TINY = dict(n_mels=80,n_audio_ctx=1500,n_audio_state=384,n_audio_head=6,n_audio_layer=4,
            n_vocab=51865,n_text_ctx=448,n_text_state=384,n_text_head=6,n_text_layer=4)
TINY_HEADS = ((2,2),(3,0),(3,2),(3,3),(3,4),(3,5))
SYN_HEADS = ((0,0),(1,2))

def need(ok,message):
    if not ok: raise ValueError(message)

def sha(path):
    with path.open("rb") as f: return hashlib.file_digest(f,"sha256").hexdigest()

def pristine_source(repo, dest):
    # Import the exact public git object, never arbitrary uncommitted Python from a checkout.
    def git(*args):
        return subprocess.check_output(["git","-C",str(repo),*args],stderr=subprocess.DEVNULL)
    need(git("rev-parse","--verify",REV+"^{commit}").decode().strip()==REV,"pinned Whisper source commit not available")
    for name in git("ls-tree","-rz","--name-only",REV,"whisper").decode().split("\0"):
        if not name: continue
        need(name.startswith("whisper/") and ".." not in Path(name).parts,"invalid upstream package layout")
        p=dest/name; p.parent.mkdir(parents=True,exist_ok=True)
        p.write_bytes(git("show",f"{REV}:{name}"))
    sys.path.insert(0,str(dest))
    import whisper
    need(Path(whisper.__file__).resolve().parent==(dest/"whisper").resolve(),"unexpected Whisper import")
    return whisper

def from_checkpoint(a,source):
    import torch
    from whisper.model import ModelDimensions, Whisper
    from target_bundle import DIMS, HEADS
    spec={"qa-synthetic":(SYN,SYN_HEADS),"tiny":(TINY,TINY_HEADS),"large-v2":(DIMS,HEADS)}
    dims,heads=spec[a.profile]
    synthetic=a.profile=="qa-synthetic"
    if synthetic:
        need(a.fixture_sha256 is not None and re.fullmatch("[0-9a-f]{64}",a.fixture_sha256),"fixture requires its independently supplied checksum")
        expected=a.fixture_sha256
    else:
        need(a.fixture_sha256 is None,"cannot override an official checkpoint identity")
        # A pinned publisher catalogue contains the full authenticated object's digest in its URL.
        from urllib.parse import urlsplit
        u=urlsplit(source._MODELS[a.profile]); parts=u.path.split("/")
        need(u.scheme=="https" and u.hostname=="openaipublic.azureedge.net" and
             parts[-1]==a.profile+".pt" and re.fullmatch("[0-9a-f]{64}",parts[-2]),"unrecognized publisher model reference")
        expected=parts[-2]
    def stamp(s): return (s.st_dev,s.st_ino,s.st_size,s.st_mtime_ns,s.st_ctime_ns)
    before=a.checkpoint.lstat()
    need(stat.S_ISREG(before.st_mode),"checkpoint must be a regular file")
    sizes={"tiny":75572083,"large-v2":3086999982}
    need(0<before.st_size<2**20 if synthetic else before.st_size==sizes[a.profile],"unexpected checkpoint size for this profile")
    with os.fdopen(os.open(a.checkpoint,os.O_RDONLY|os.O_NOFOLLOW),"rb") as f:
        need(stamp(before)==stamp(os.fstat(f.fileno())),"checkpoint changed before reading")
        actual=hashlib.file_digest(f,"sha256").hexdigest()
        need(actual==expected,"checkpoint does not match requested identity")
        f.seek(0)
        data=torch.load(f,map_location="cpu",weights_only=True)
        need(stamp(before)==stamp(os.fstat(f.fileno()))==stamp(a.checkpoint.lstat()),"checkpoint changed while loading")
    need(isinstance(data,dict) and data.get("dims")==dims and isinstance(data.get("model_state_dict"),dict),"checkpoint dimensions/format mismatch")
    model=Whisper(ModelDimensions(**dims)).eval().float()
    model.load_state_dict(data["model_state_dict"],strict=True)
    del data
    if synthetic:
        mask=torch.zeros(dims["n_text_layer"],dims["n_text_head"],dtype=torch.bool)
        for l,h in heads: mask[l,h]=True
        model.alignment_heads=mask.to_sparse().coalesce()
    else:
        model.set_alignment_heads(source._ALIGNMENT_HEADS[a.profile])
    got=tuple(map(tuple,model.alignment_heads.coalesce().indices().T.tolist()))
    need(got==tuple(heads),"alignment heads differ from pinned profile")
    return model,dims,got,{"sha256":actual,"bytes":before.st_size,"origin":"synthetic-test-only" if synthetic else "pinned-publisher-catalogue"}

def schema(d,heads):
    import onnx
    F,I=onnx.TensorProto.FLOAT,onnx.TensorProto.INT64
    enc=(F,(1,d["n_audio_ctx"],d["n_audio_state"]))
    tok=(I,(1,"prefix"))
    return {
        "encoder":({"mel":(F,(1,d["n_mels"],2*d["n_audio_ctx"]))},{"features":enc}),
        "decoder":({"tokens":tok,"features":enc},{"logits":(F,(1,"prefix",d["n_vocab"]))}),
        "alignment":({"tokens":tok,"features":enc},{"qk":(F,(len(heads),"prefix",d["n_audio_ctx"]))})}

def emit(graph_dir,model,d,heads):
    import numpy as np, onnx, torch
    from whisper.model import disable_sdpa
    from target_bundle import graph_io, META_LIMIT
    need(sys.byteorder=="little","unsupported byte order")
    class Alignment(torch.nn.Module):
        def __init__(self,decoder):
            super().__init__(); self.decoder=decoder
        def forward(self,tokens,features):
            pairs={}; hooks=[]
            for l in sorted({idx for idx,_ in heads}):
                hooks.append(self.decoder.blocks[l].cross_attn.register_forward_hook(
                    lambda _m,_a,o,k=l:pairs.__setitem__(k,o[1])))
            try: self.decoder(tokens,features)
            finally:
                for h in hooks: h.remove()
            return torch.stack([pairs[l][0,h] for l,h in heads])
    class Decoder(torch.nn.Module):
        def __init__(self,d):
            super().__init__();self.decoder=d
        def forward(self,tokens,features): return self.decoder(tokens,features)
    schema_=schema(d,heads)
    mel=torch.zeros((1,d["n_mels"],d["n_audio_ctx"]*2))
    features=torch.zeros((1,d["n_audio_ctx"],d["n_audio_state"]))
    tokens=torch.tensor([[1,2,3]],dtype=torch.long)
    name="weights.bin"
    # Keep model tensors alive across all three exports. Reuse only the exact same tensor object,
    # never equal-looking names, dimensions, addresses of temporaries or heuristic content matches.
    seen={}
    with torch.inference_mode(),disable_sdpa(),(graph_dir/name).open("xb") as side:
        for role,module,args in [("encoder",model.encoder,(mel,)),("decoder",Decoder(model.decoder),(tokens,features)),
                                 ("alignment",Alignment(model.decoder),(tokens,features))]:
            module.eval()
            ins,outs=schema_[role];output=next(iter(outs)); path=graph_dir/(role+".onnx")
            # Export only topology. The legacy exporter cannot serialize multi-GB parameter protobufs.
            # No weight tensor is intentionally inserted into the ModelProto, even temporarily.
            axes=None if role=="encoder" else {"tokens":{1:"prefix"},output:{1:"prefix"}}
            torch.onnx.export(module,args,str(path),export_params=False,do_constant_folding=False,
                dynamo=False,opset_version=17,keep_initializers_as_inputs=True,
                input_names=list(ins),output_names=[output],dynamic_axes=axes,external_data=False)
            need(path.stat().st_size<=META_LIMIT,"topology exceeded bounded metadata size")
            g=onnx.load(path,load_external_data=False)
            need(not g.graph.initializer and not g.graph.sparse_initializer,"export unexpectedly embedded parameters")
            # ONNX graph weight inputs refer to the source module's actual named parameters/buffers.
            arrays=dict(module.named_parameters(remove_duplicate=False))
            arrays.update(module.named_buffers(remove_duplicate=False))
            weight_inputs=[v for v in g.graph.input if v.name not in ins]
            need(weight_inputs,"no model parameters found in graph")
            for v in weight_inputs:
                need(v.name in arrays,"unbound source parameter: "+v.name)
                tensor=arrays[v.name]; arr=tensor.detach().cpu().contiguous().numpy()
                expected=onnx.helper.np_dtype_to_tensor_dtype(arr.dtype)
                need(expected==v.type.tensor_type.elem_type and
                     tuple(dim.dim_value for dim in v.type.tensor_type.shape.dim)==arr.shape,
                     "source parameter type/shape differs: "+v.name)
                key=id(tensor)
                if key in seen:
                    original,offset,shape,dtype,size=seen[key]
                    need(original is tensor and (shape,dtype,size)==(arr.shape,expected,arr.nbytes),
                         "inconsistent shared source parameter")
                else:
                    offset=side.tell()
                    # Each write uses a bounded slice of a view, never a parameter-sized bytes blob.
                    view=memoryview(arr).cast("B")
                    for pos in range(0,len(view),1024*1024): side.write(view[pos:pos+1024*1024])
                    seen[key]=(tensor,offset,arr.shape,expected,arr.nbytes)
                t=g.graph.initializer.add(); t.name=v.name; t.data_type=expected
                t.dims.extend(arr.shape); t.data_location=onnx.TensorProto.EXTERNAL
                for k,x in (("location",name),("offset",offset),("length",arr.nbytes)):
                    e=t.external_data.add(); e.key=k;e.value=str(x)
            need(side.tell()>0,"empty parameter file")
            side.flush()  # ONNX checker opens the relative sidecar while the writer is still open.
            for v in weight_inputs: g.graph.input.remove(v)
            # Legacy exporter can leave known, static OUTPUT dimensions symbolically named.
            item=g.graph.output[0]; wanted=outs[output][1]; shape=item.type.tensor_type.shape
            need(len(shape.dim)==len(wanted),"wrong output rank")
            for real,want in zip(shape.dim,wanted):
                if isinstance(want,int):
                    need(not real.HasField("dim_value") or real.dim_value==want,"wrong static output dimension")
                    real.ClearField("dim_param");real.dim_value=want
            need(graph_io(g.graph.input)==ins and graph_io(g.graph.output)==outs,"wrong converted graph ABI: "+role)
            # Already external; SerializeToString serializes metadata only (all tensor data is in side).
            need(g.ByteSize()<=META_LIMIT,"metadata too large after binding")
            path.write_bytes(g.SerializeToString(deterministic=True))
            onnx.checker.check_model(str(path))

def manifest(a,source,base):
    import numpy as np, onnx, torch
    from target_bundle import inspect
    need(torch.__version__.split("+")[0]=="2.11.0" and onnx.__version__=="1.20.1","unsupported exporter versions")
    torch.set_num_threads(1);torch.set_num_interop_threads(1);torch.use_deterministic_algorithms(True)
    model,d,heads,identity=from_checkpoint(a,source)
    gd=base/"graphs";gd.mkdir()
    emit(gd,model,d,heads)
    if a.profile=="large-v2": files=inspect(gd)["files"]
    else: files={p.name:{"bytes":p.stat().st_size,"sha256":sha(p)} for p in sorted(gd.iterdir())}
    result={"schema":1, "profile":a.profile,"production_accepted":False,"checkpoint":identity,
        "source_revision":REV, "dimensions":d, "alignment_heads":[list(h) for h in heads],
        "recipe_sha256":sha(Path(__file__)), "abi_validator_sha256":sha(Path(__file__).with_name("target_bundle.py")),
        "runtime":{"python":platform.python_version(),"machine":platform.machine(),"torch":str(torch.__version__),
                   "torch_commit":torch.version.git_version,"onnx":onnx.__version__,"numpy":np.__version__},
        "files":files}
    (base/"provenance.json").write_text(json.dumps(result,sort_keys=True,indent=2)+"\n",encoding="utf8")
    return result

def run():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("action",choices=("build","verify"));p.add_argument("--profile",required=True,choices=("tiny","large-v2","qa-synthetic"))
    for name in ("source","checkpoint","output"):p.add_argument("--"+name,type=Path,required=True)
    p.add_argument("--fixture-sha256",help="test fixture only; never accepted for an official model")
    a=p.parse_args()
    need(sys.platform=="linux" and not any(n!="lo" for _,n in socket.if_nameindex()),
         "offline conversion requires a Linux network namespace with no external interfaces")
    if a.action=="build":need(not os.path.lexists(a.output),"output already exists")
    with tempfile.TemporaryDirectory(prefix=".fidelity-convert-",dir=a.output.parent) as job:
        tmp=Path(job); pkg=tmp/"source";pkg.mkdir(); result=tmp/"result";result.mkdir()
        source=pristine_source(a.source,pkg)
        doc=manifest(a,source,result)
        if a.action=="build":
            need(not os.path.lexists(a.output),"output appeared during conversion")
            result.rename(a.output)
        else:
            # The supplied manifest is not a root of trust. Rebuild from the pinned source/checkpoint above.
            need(a.output.is_dir() and not a.output.is_symlink() and {x.name for x in a.output.iterdir()}=={"provenance.json","graphs"},"rebuild differs: unexpected output layout")
            old=a.output/"provenance.json"; oldg=a.output/"graphs"
            need(stat.S_ISREG(old.lstat().st_mode) and old.stat().st_size<1024*1024 and json.loads(old.read_text())==doc,"rebuild differs: provenance")
            need(stat.S_ISDIR(oldg.lstat().st_mode) and {x.name for x in oldg.iterdir()}==set(doc["files"]),"rebuild differs: file set")
            for name,spec in doc["files"].items():
                other=oldg/name
                need(stat.S_ISREG(other.lstat().st_mode) and other.stat().st_size==spec["bytes"] and sha(other)==spec["sha256"],"rebuild differs: graph or parameter bytes")
    print(("Converted" if a.action=="build" else "Independently rebuilt and matched"),a.profile,
          "encoder, decoder and selected alignment. No production acceptance.")
if __name__=="__main__":
    try: run()
    except (OSError,ValueError,RuntimeError,subprocess.SubprocessError) as e:
        # No model URLs, auth information or checkpoint fingerprints in output.
        if isinstance(e,ValueError): print(str(e),file=sys.stderr)
        else: print("Conversion stopped:",type(e).__name__,file=sys.stderr)
        sys.exit(1)
